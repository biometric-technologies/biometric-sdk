package net.iriscan.sdk.face

import kotlin.random.Random

/**
 * A head-turn challenge for active liveness: the user is asked to turn the head in a sequence of
 * directions, and each camera frame's direction (from [FaceLivenessPositionDetection.detectPosition]:
 * 0 straight, 1 left, 2 right, 3 top, 4 bottom) is fed to [onFrame].
 *
 * Before every step the face must be straight for [holdFrames] consecutive frames; then
 * [holdFrames] frames in the asked direction complete the step. Straight frames during a turn are
 * allowed and do not reset the count; a turn in another direction fails the challenge. Each phase
 * (straight, then turn) must finish within [stepTimeoutMillis]. The challenge passes when the last
 * turn is completed.
 *
 * Not thread-safe: feed frames from one thread.
 */
class LivenessChallenge(
    /** Directions to ask for, in order, each 1..4. */
    val steps: List<Int>,
    val stepTimeoutMillis: Long = 4000,
    val holdFrames: Int = 2,
) {
    init {
        require(steps.isNotEmpty()) { "A challenge needs at least one step" }
        require(steps.all { it in 1..4 }) { "Steps must be directions 1..4, were $steps" }
        require(holdFrames > 0) { "holdFrames must be positive, was $holdFrames" }
        require(stepTimeoutMillis > 0) { "stepTimeoutMillis must be positive, was $stepTimeoutMillis" }
    }

    sealed class State {
        /** Waiting for a straight face before the next step. */
        data object WaitingStraight : State()

        /** Asking for [direction] as step number [step] (from 1). */
        data class AskTurn(val step: Int, val direction: Int) : State()

        data object Passed : State()

        data class Failed(val reason: Reason) : State()
    }

    enum class Reason { TIMEOUT, WRONG_TURN }

    var state: State = State.WaitingStraight
        private set

    /** The direction the user should turn to next, or null once the challenge has ended. */
    val currentDirection: Int?
        get() = when (state) {
            State.WaitingStraight, is State.AskTurn -> steps[stepIndex]
            State.Passed, is State.Failed -> null
        }

    private var stepIndex = 0
    private var holdCount = 0
    private var phaseStart = NOT_STARTED

    /** Feeds the direction of one frame taken at [timestampMillis]; returns the new state. */
    fun onFrame(direction: Int, timestampMillis: Long): State {
        val current = state
        if (current is State.Passed || current is State.Failed) return current
        require(direction in 0..4) { "Direction must be 0..4, was $direction" }

        if (phaseStart == NOT_STARTED) phaseStart = timestampMillis
        if (timestampMillis - phaseStart > stepTimeoutMillis) {
            state = State.Failed(Reason.TIMEOUT)
            return state
        }

        when (current) {
            State.WaitingStraight -> {
                holdCount = if (direction == 0) holdCount + 1 else 0
                if (holdCount >= holdFrames) startPhase(State.AskTurn(stepIndex + 1, steps[stepIndex]), timestampMillis)
            }
            is State.AskTurn -> when (direction) {
                current.direction -> {
                    holdCount++
                    if (holdCount >= holdFrames) {
                        stepIndex++
                        if (stepIndex == steps.size) {
                            stepIndex = steps.size - 1
                            state = State.Passed
                        } else {
                            startPhase(State.WaitingStraight, timestampMillis)
                        }
                    }
                }
                0 -> Unit
                else -> state = State.Failed(Reason.WRONG_TURN)
            }
            else -> Unit
        }
        return state
    }

    private fun startPhase(next: State, timestampMillis: Long) {
        state = next
        holdCount = 0
        phaseStart = timestampMillis
    }

    companion object {
        private const val NOT_STARTED = Long.MIN_VALUE

        /** A random sequence of [count] directions from 1..4, never the same direction twice in a row. */
        fun random(count: Int = 3, random: Random = Random.Default): LivenessChallenge {
            require(count > 0) { "count must be positive, was $count" }
            val steps = mutableListOf<Int>()
            repeat(count) {
                val choices = (1..4).filter { it != steps.lastOrNull() }
                steps += choices[random.nextInt(choices.size)]
            }
            return LivenessChallenge(steps)
        }
    }
}
