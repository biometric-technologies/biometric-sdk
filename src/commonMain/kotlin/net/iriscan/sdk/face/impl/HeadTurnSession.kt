package net.iriscan.sdk.face.impl

import net.iriscan.sdk.face.GreyImage
import net.iriscan.sdk.face.LivenessChallenge

/**
 * One active liveness check on a camera stream: the head-direction challenge ([LivenessChallenge]) and, on each
 * left or right turn it asks for, the parallax measurement ([HeadTurnParallax]) from the last straight frame to
 * the frame that completes the turn.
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
 * Not thread-safe: feed frames from one thread.
 */
internal class HeadTurnSession<F>(
    val challenge: LivenessChallenge,
    private val parallax: HeadTurnParallax,
    private val mesh: (F) -> FaceMeshPoints?,
    private val grey: (F) -> GreyImage,
) {
    init {
        require(challenge.steps.any { it == LEFT || it == RIGHT }) {
            "The challenge needs at least one left or right turn for the parallax check, was ${challenge.steps}"
        }
    }

    sealed class State {
        data class InProgress(val challenge: LivenessChallenge.State) : State()

        data class Passed(val turns: List<HeadTurnParallax.Measurement>) : State()

        data class Failed(val reason: Reason, val turns: List<HeadTurnParallax.Measurement>) : State()
    }

    enum class Reason {
        /** A step was not done in time. */
        TIMEOUT,

        /** The head turned the wrong way. */
        WRONG_TURN,

        /** A turn moved like a flat surface (or the mesh lost the face on it). */
        NOT_A_HEAD,

        /** There was no face mesh on the straight frame before a turn. */
        NO_FACE,
    }

    var state: State = State.InProgress(challenge.state)
        private set

    private val turns = mutableListOf<HeadTurnParallax.Measurement>()
    private var turn: HeadTurnParallax.Turn? = null
    private var turning = false

    fun onFrame(frame: F, direction: Int, timestampMillis: Long): State {
        if (state !is State.InProgress) return state
        val before = challenge.state
        val after = challenge.onFrame(direction, timestampMillis)
        val asked = (before as? LivenessChallenge.State.AskTurn)?.direction
        val askedNow = (after as? LivenessChallenge.State.AskTurn)?.direction

        // the straight frame a turn is measured from: the one that starts the step, then every straight frame
        // until the head starts to turn
        val startsStep = after is LivenessChallenge.State.AskTurn && before !is LivenessChallenge.State.AskTurn
        val stillStraight = before is LivenessChallenge.State.AskTurn && after == before && !turning && direction == 0
        if ((startsStep || stillStraight) && (askedNow == LEFT || askedNow == RIGHT)) {
            val m = mesh(frame)
            if (m != null || startsStep) {
                turning = false
                turn = m?.let { parallax.start(grey(frame), it) }
                return update(after)
            }
            // no mesh on this straight frame: the turn goes on from the previous one
        }

        if (before is LivenessChallenge.State.AskTurn && (asked == LEFT || asked == RIGHT)) {
            if (direction == asked) turning = true
            val stepDone = after != before && (after is LivenessChallenge.State.WaitingStraight ||
                after is LivenessChallenge.State.Passed)
            val t = turn
            if (t == null) {
                if (stepDone) return fail(Reason.NO_FACE)
            } else {
                t.add(grey(frame))
                if (stepDone) {
                    val measured = t.finish(mesh(frame))
                    turns += measured
                    turn = null
                    turning = false
                    if (!measured.live) return fail(Reason.NOT_A_HEAD)
                }
            }
        }
        return update(after)
    }

    private fun update(c: LivenessChallenge.State): State {
        state = when (c) {
            is LivenessChallenge.State.Passed -> State.Passed(turns.toList())
            is LivenessChallenge.State.Failed -> State.Failed(
                if (c.reason == LivenessChallenge.Reason.TIMEOUT) Reason.TIMEOUT else Reason.WRONG_TURN,
                turns.toList(),
            )
            else -> State.InProgress(c)
        }
        return state
    }

    private fun fail(reason: Reason): State {
        turn = null
        state = State.Failed(reason, turns.toList())
        return state
    }

    private companion object {
        const val LEFT = 1
        const val RIGHT = 2
    }
}
