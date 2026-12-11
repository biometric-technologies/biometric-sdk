package net.iriscan.sdk.face.impl

import net.iriscan.sdk.face.GreyImage
import net.iriscan.sdk.face.HeadTurnRepeat
import net.iriscan.sdk.face.LivenessChallenge
import kotlin.math.abs

/**
 * One active liveness check on a camera stream: the head-direction challenge ([LivenessChallenge]) and, on each
 * left or right turn it asks for, the parallax measurement ([HeadTurnParallax]) from the last frame within
 * [straightDegrees] of straight to the frame that completes the turn.
 *
 * The challenge stops a replayed video that does not turn the right way at the right time; the parallax stops a
 * photo, a print or a screen held in front of the camera and turned. Up and down turns count for the challenge
 * only: the parallax score was measured on left and right turns, so it is not applied to the others.
 *
 * Frames are fed with [onFrame] together with their head direction (0 straight, 1 left, 2 right, 3 up, 4 down,
 * as from the position detection). The face mesh is computed on the straight frames while the challenge waits
 * for a turn, and on the frame that completes it; the frames in between go to the point follower one by one,
 * so only the last one is kept. [F] is the frame type of the platform, [mesh] and [grey] read it.
 *
 * Which frames a turn spans. The direction counts as straight up to the position detection's turn angle (20 degrees by
 * default), but the measurement was chosen on turns from a frame within 8 degrees of straight to one 12 to 35 degrees
 * from it. So the turn starts at the step's first frame and again at every later frame that is within
 * [straightDegrees] of straight by [yaw] (from the face mesh, the same quantity on every platform), until the head
 * turns; the frames between that start and the end of the turn all go to the follower, the ones the challenge still
 * counts as straight included. A turn that spans less than [minTurnDegrees] by [yaw], or that took less than
 * [minTurnMillis] from that start to the frame that completes the step by the camera timestamps, is not decided: the
 * challenge asks for the same step again with a new time limit ([repeats], [repeatReason]), at most [maxRepeats]
 * times in one check for both reasons together, then the check ends as [Reason.TIMEOUT].
 *
 * With [light], the check starts with the light sequence ([LightCheck]) while the person looks straight, and
 * the head-direction challenge starts on the frame after it passed. The light stops a replayed video even when
 * the attacker switches clips to follow the direction prompts; the parallax does not.
 *
 * Not thread-safe: feed frames from one thread.
 */
internal class HeadTurnSession<F>(
    val challenge: LivenessChallenge,
    private val parallax: HeadTurnParallax,
    private val mesh: (F) -> FaceMeshPoints?,
    private val grey: (F) -> GreyImage,
    val light: LightCheck<F>? = null,
    /** A turn starts at the last frame at most this many degrees from straight by [yaw] (the evaluation's 8). */
    val straightDegrees: Double = 8.0,
    /** A turn that spans fewer degrees by [yaw] is asked for again instead of measured (the evaluation's 12). */
    val minTurnDegrees: Double = 12.0,
    /**
     * A turn that took less time, from the frame it starts at to the frame that completes the step, by the camera
     * timestamps, is asked for again instead of measured: the follower takes every second frame, so a faster turn
     * gives it too few steps. At 30 fps a turn of 4 frame intervals (133 ms) is asked for again, one of 5 (167 ms) is
     * measured.
     */
    val minTurnMillis: Long = 150,
    /** How many turns one check asks for again before it ends as [Reason.TIMEOUT]. */
    val maxRepeats: Int = 2,
    /** The head's yaw in degrees from a frame's face mesh and the image width; [MeshYaw] by default. */
    private val yaw: (FaceMeshPoints, Int) -> Double = MeshYaw::degrees,
) {
    init {
        require(challenge.steps.any { it == LEFT || it == RIGHT }) {
            "The challenge needs at least one left or right turn for the parallax check, was ${challenge.steps}"
        }
        require(maxRepeats >= 0) { "maxRepeats must not be negative, was $maxRepeats" }
        require(minTurnMillis >= 0) { "minTurnMillis must not be negative, was $minTurnMillis" }
    }

    sealed class State {
        data class InProgress(val challenge: LivenessChallenge.State) : State()

        /** [lightScore]: the light sequence's score, null without one. */
        data class Passed(val turns: List<HeadTurnParallax.Measurement>, val lightScore: Double? = null) : State()

        data class Failed(
            val reason: Reason,
            val turns: List<HeadTurnParallax.Measurement>,
            val lightScore: Double? = null,
        ) : State()
    }

    enum class Reason {
        /** A step was not done in time, or more than [maxRepeats] turns were too small or too fast to measure. */
        TIMEOUT,

        /** The head turned the wrong way. */
        WRONG_TURN,

        /** A turn moved like a flat surface (or the mesh lost the face on it). */
        NOT_A_HEAD,

        /** There was no face mesh on the straight frame before a turn, or before the light sequence in time. */
        NO_FACE,

        /** The face did not follow the light sequence. */
        LIGHT_NOT_FOLLOWED,
    }

    /** Whether the light sequence is still to be passed (always false without [light]). */
    val inLightPhase: Boolean
        get() = light != null && light.state !is LightCheck.State.Passed && state is State.InProgress

    var state: State = State.InProgress(challenge.state)
        private set

    private val turns = mutableListOf<HeadTurnParallax.Measurement>()

    /** The left and right turns measured so far. */
    val measured: List<HeadTurnParallax.Measurement> get() = turns.toList()
    private var turn: HeadTurnParallax.Turn? = null
    private var turning = false

    /** The [yaw] of the frame the current turn starts at. */
    private var startYaw = 0.0

    /** The camera timestamp of the frame the current turn starts at. */
    private var startMillis = 0L

    /** How many turns were asked for again: they spanned less than [minTurnDegrees] or took under [minTurnMillis]. */
    var repeats = 0
        private set

    /** Why the step now asked for is asked for again, until it is measured; null when it is asked the first time. */
    var repeatReason: HeadTurnRepeat? = null
        private set

    fun onFrame(frame: F, direction: Int, timestampMillis: Long): State {
        if (state !is State.InProgress) return state
        if (light != null && light.state !is LightCheck.State.Passed) {
            val l = light.onFrame(frame, direction, timestampMillis)
            if (l is LightCheck.State.Failed) {
                return fail(if (l.score == null) Reason.NO_FACE else Reason.LIGHT_NOT_FOLLOWED)
            }
            // the head-direction challenge starts on the frame after the light sequence passed
            return state
        }
        val before = challenge.state
        val after = challenge.onFrame(direction, timestampMillis)
        val asked = (before as? LivenessChallenge.State.AskTurn)?.direction
        val askedNow = (after as? LivenessChallenge.State.AskTurn)?.direction

        // the frame a turn is measured from: the one that starts the step, then every frame within straightDegrees
        // of straight until the head starts to turn; frames turned further go to the follower as part of the turn
        val startsStep = after is LivenessChallenge.State.AskTurn && before !is LivenessChallenge.State.AskTurn
        val stillStraight = before is LivenessChallenge.State.AskTurn && after == before && !turning && direction == 0
        var image: GreyImage? = null
        if ((startsStep || stillStraight) && (askedNow == LEFT || askedNow == RIGHT)) {
            val m = mesh(frame)
            if (m != null) {
                val g = grey(frame)
                val y = yaw(m, g.width)
                if (startsStep || turn == null || abs(y) <= straightDegrees) {
                    turning = false
                    turn = parallax.start(g, m)
                    startYaw = y
                    startMillis = timestampMillis
                    return update(after)
                }
                image = g
            } else if (startsStep) {
                turning = false
                turn = null
                return update(after)
            }
            // no mesh on this straight frame, or one turned further than straightDegrees: the turn goes on
        }

        if (before is LivenessChallenge.State.AskTurn && (asked == LEFT || asked == RIGHT)) {
            if (direction == asked) turning = true
            val stepDone = after != before && (after is LivenessChallenge.State.WaitingStraight ||
                after is LivenessChallenge.State.Passed)
            val t = turn
            if (t == null) {
                if (stepDone) return fail(Reason.NO_FACE)
            } else {
                val g = image ?: grey(frame)
                t.add(g)
                if (stepDone) {
                    val end = mesh(frame)
                    turn = null
                    turning = false
                    val span = end?.let { abs(yaw(it, g.width) - startYaw) }
                    val took = timestampMillis - startMillis
                    val small = span != null && span < minTurnDegrees
                    if (small) return repeatStep(HeadTurnRepeat.TOO_SMALL, timestampMillis)
                    if (took < minTurnMillis) return repeatStep(HeadTurnRepeat.TOO_FAST, timestampMillis)
                    val measured = t.finish(end)
                    turns += measured
                    repeatReason = null
                    if (!measured.live) return fail(Reason.NOT_A_HEAD)
                }
            }
        }
        return update(after)
    }

    private fun update(c: LivenessChallenge.State): State {
        state = when (c) {
            is LivenessChallenge.State.Passed -> State.Passed(turns.toList(), lightScore())
            is LivenessChallenge.State.Failed -> State.Failed(
                if (c.reason == LivenessChallenge.Reason.TIMEOUT) Reason.TIMEOUT else Reason.WRONG_TURN,
                turns.toList(),
                lightScore(),
            )
            else -> State.InProgress(c)
        }
        return state
    }

    /** The turn just completed could not be measured ([reason]): the same step again, or the end of the check. */
    private fun repeatStep(reason: HeadTurnRepeat, timestampMillis: Long): State {
        if (++repeats > maxRepeats) return fail(Reason.TIMEOUT)
        repeatReason = reason
        challenge.repeatStep(timestampMillis)
        return update(challenge.state)
    }

    private fun fail(reason: Reason): State {
        turn = null
        state = State.Failed(reason, turns.toList(), lightScore())
        return state
    }

    /** The light sequence's score once it has been measured; null before and without one. */
    fun lightScore(): Double? = when (val l = light?.state) {
        is LightCheck.State.Passed -> l.score
        is LightCheck.State.Failed -> l.score
        else -> null
    }

    private companion object {
        const val LEFT = 1
        const val RIGHT = 2
    }
}
