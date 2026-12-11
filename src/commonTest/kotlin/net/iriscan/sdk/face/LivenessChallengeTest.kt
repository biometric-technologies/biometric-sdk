package net.iriscan.sdk.face

import kotlin.random.Random
import kotlin.test.*

class LivenessChallengeTest {

    @Test
    fun testValidationRules() {
        assertFailsWith<IllegalArgumentException> {
            LivenessChallenge(emptyList())
        }
        assertFailsWith<IllegalArgumentException> {
            LivenessChallenge(listOf(0))
        }
        assertFailsWith<IllegalArgumentException> {
            LivenessChallenge(listOf(5))
        }
    }

    @Test
    fun testCorrectRunPasses() {
        // Steps: 1, 2
        val challenge = LivenessChallenge(listOf(1, 2), stepTimeoutMillis = 4000, holdFrames = 2)
        assertEquals(LivenessChallenge.State.WaitingStraight, challenge.state)
        assertEquals(1, challenge.currentDirection)

        // Feed straight (0) for 2 frames
        assertEquals(LivenessChallenge.State.WaitingStraight, challenge.onFrame(0, 100))
        val stateAfterStraight1 = challenge.onFrame(0, 200)
        assertTrue(stateAfterStraight1 is LivenessChallenge.State.AskTurn)
        assertEquals(1, (stateAfterStraight1 as LivenessChallenge.State.AskTurn).step)
        assertEquals(1, stateAfterStraight1.direction)
        assertEquals(1, challenge.currentDirection)

        // Feed direction 1 for 2 frames
        assertEquals(stateAfterStraight1, challenge.onFrame(1, 300))
        val stateAfterStep1 = challenge.onFrame(1, 400)
        // Completed step 1, now waiting straight for step 2
        assertEquals(LivenessChallenge.State.WaitingStraight, stateAfterStep1)
        assertEquals(2, challenge.currentDirection)

        // Feed straight (0) for 2 frames between steps
        challenge.onFrame(0, 500)
        val stateAfterStraight2 = challenge.onFrame(0, 600)
        assertTrue(stateAfterStraight2 is LivenessChallenge.State.AskTurn)
        assertEquals(2, (stateAfterStraight2 as LivenessChallenge.State.AskTurn).step)
        assertEquals(2, stateAfterStraight2.direction)

        // Feed direction 2 for 2 frames
        challenge.onFrame(2, 700)
        val finalState = challenge.onFrame(2, 800)
        assertEquals(LivenessChallenge.State.Passed, finalState)
        assertEquals(LivenessChallenge.State.Passed, challenge.state)
        assertNull(challenge.currentDirection)
    }

    @Test
    fun testWrongTurnFails() {
        val challenge = LivenessChallenge(listOf(1), holdFrames = 2)
        // Straight 2 frames
        challenge.onFrame(0, 100)
        challenge.onFrame(0, 200)
        assertTrue(challenge.state is LivenessChallenge.State.AskTurn)

        // Send wrong direction (2 instead of 1)
        val failState = challenge.onFrame(2, 300)
        assertEquals(LivenessChallenge.State.Failed(LivenessChallenge.Reason.WRONG_TURN), failState)
    }

    @Test
    fun testSlowStepTimesOut() {
        val challenge = LivenessChallenge(listOf(1), stepTimeoutMillis = 1000, holdFrames = 2)
        // Frame at time 0
        challenge.onFrame(0, 0)
        // Frame at time 1001 (> 1000) -> timeout
        val failState = challenge.onFrame(0, 1001)
        assertEquals(LivenessChallenge.State.Failed(LivenessChallenge.Reason.TIMEOUT), failState)
    }

    @Test
    fun testHoldFramesRespected() {
        val challenge = LivenessChallenge(listOf(1), holdFrames = 2)
        // Single frame of straight (0) is not enough
        assertEquals(LivenessChallenge.State.WaitingStraight, challenge.onFrame(0, 100))
        assertTrue(challenge.state is LivenessChallenge.State.WaitingStraight)

        // Second frame completes waiting straight
        challenge.onFrame(0, 200)
        assertTrue(challenge.state is LivenessChallenge.State.AskTurn)

        // Single frame of direction 1 is not enough
        challenge.onFrame(1, 300)
        assertTrue(challenge.state is LivenessChallenge.State.AskTurn)

        // Second frame of direction 1 completes step 1 (since 1 step challenge, passes)
        val state = challenge.onFrame(1, 400)
        assertEquals(LivenessChallenge.State.Passed, state)
    }

    @Test
    fun testRandomNeverRepeatsTwiceInRowAndUsesAllFour() {
        val seededRandom = Random(42)
        val directions = mutableSetOf<Int>()
        repeat(1000) {
            val challenge = LivenessChallenge.random(count = 5, random = seededRandom)
            assertEquals(5, challenge.steps.size)
            for (i in 0 until challenge.steps.size) {
                val dir = challenge.steps[i]
                assertTrue(dir in 1..4)
                directions.add(dir)
                if (i > 0) {
                    assertNotEquals(challenge.steps[i - 1], dir)
                }
            }
        }
        assertEquals(setOf(1, 2, 3, 4), directions)
    }

    @Test
    fun testFinalStatesStayFinal() {
        val challenge = LivenessChallenge(listOf(1), holdFrames = 1)
        challenge.onFrame(0, 100)
        challenge.onFrame(1, 200)
        assertEquals(LivenessChallenge.State.Passed, challenge.state)

        // Further frames do not change Passed state
        assertEquals(LivenessChallenge.State.Passed, challenge.onFrame(1, 300))
        assertEquals(LivenessChallenge.State.Passed, challenge.onFrame(0, 400))
        assertEquals(LivenessChallenge.State.Passed, challenge.state)

        val challengeFailed = LivenessChallenge(listOf(1), stepTimeoutMillis = 100, holdFrames = 1)
        challengeFailed.onFrame(0, 0)
        challengeFailed.onFrame(0, 150) // timeout
        assertTrue(challengeFailed.state is LivenessChallenge.State.Failed)

        // Further frames do not change Failed state
        assertEquals(challengeFailed.state, challengeFailed.onFrame(0, 200))
        assertEquals(challengeFailed.state, challengeFailed.onFrame(1, 250))
    }

    @Test
    fun testFramesAtZeroAllowedWhileTurning() {
        val challenge = LivenessChallenge(listOf(1), holdFrames = 2)
        challenge.onFrame(0, 100)
        challenge.onFrame(0, 200)
        assertTrue(challenge.state is LivenessChallenge.State.AskTurn)

        // One correct frame (1)
        challenge.onFrame(1, 300)
        // Zero frame while turning (allowed, doesn't reset or fail)
        challenge.onFrame(0, 400)
        // Second correct frame (1) should complete the step
        val state = challenge.onFrame(1, 500)
        assertEquals(LivenessChallenge.State.Passed, state)
    }

    @Test
    fun aTurnWhileWaitingStraightRestartsTheStraightCount() {
        val challenge = LivenessChallenge(listOf(1), holdFrames = 2)
        challenge.onFrame(0, 100)
        challenge.onFrame(2, 200)
        assertEquals(LivenessChallenge.State.WaitingStraight, challenge.onFrame(0, 300))
        assertTrue(challenge.onFrame(0, 400) is LivenessChallenge.State.AskTurn)
    }

    @Test
    fun aCompletedStepCanBeAskedForAgain() {
        val challenge = LivenessChallenge(listOf(1, 2), stepTimeoutMillis = 4000, holdFrames = 1)
        assertFailsWith<IllegalStateException> { challenge.repeatStep(0) }
        challenge.onFrame(0, 100)
        assertEquals(LivenessChallenge.State.WaitingStraight, challenge.onFrame(1, 200))
        challenge.repeatStep(3000)
        assertEquals(LivenessChallenge.State.WaitingStraight, challenge.state)
        assertEquals(1, challenge.currentDirection)
        // the time limit starts again at the repeat, not at the end of the step
        assertEquals(LivenessChallenge.State.AskTurn(1, 1), challenge.onFrame(0, 6900))
        assertEquals(LivenessChallenge.State.WaitingStraight, challenge.onFrame(1, 7000))
        assertEquals(2, challenge.currentDirection)
        // the last step: passed, then asked for again once
        challenge.onFrame(0, 7100)
        assertEquals(LivenessChallenge.State.Passed, challenge.onFrame(2, 7200))
        challenge.repeatStep(7200)
        assertEquals(LivenessChallenge.State.WaitingStraight, challenge.state)
        assertEquals(2, challenge.currentDirection)
        assertFailsWith<IllegalStateException> { challenge.repeatStep(7200) }
    }
}
