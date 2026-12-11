package net.iriscan.verifier

import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PolicyAndChallengeTest {
    private val policy = LivenessPolicy(parallaxThreshold = -8.0969)

    private fun verdict(
        line: String,
        policy: LivenessPolicy = this.policy,
        challenges: ChallengeStore = FixedChallenges("c1"),
        face: ByteArray? = FACE,
    ) = HeadTurnVerifier(challenges, policy).verifyUnattested(line, face)

    @Test
    fun acceptsAPassedCheckWithAFreshChallenge() {
        val v = verdict(summaryLine())
        assertTrue(v.accepted, v.toString())
    }

    @Test
    fun aChallengeIsAcceptedOnce() {
        val challenges = FixedChallenges("c1")
        assertTrue(verdict(summaryLine(), challenges = challenges).accepted)
        assertEquals(listOf(Reason.UNKNOWN_CHALLENGE), verdict(summaryLine(), challenges = challenges).reasons)
        assertEquals(listOf(Reason.UNKNOWN_CHALLENGE), verdict(summaryLine(challenge = "")).reasons)
    }

    @Test
    fun reChecksTheScoresAgainstTheServerThreshold() {
        assertEquals(listOf(Reason.PARALLAX_BELOW_THRESHOLD), verdict(summaryLine(parallax = "-5.5,-9.0")).reasons)
        assertEquals(listOf(Reason.PARALLAX_BELOW_THRESHOLD), verdict(summaryLine(parallax = "NaN,-5.0")).reasons)
        assertTrue(verdict(summaryLine(parallax = "-5.5,-9.0"), LivenessPolicy(-10.0)).accepted)
    }

    @Test
    fun everyLeftOrRightTurnNeedsAScore() {
        assertEquals(listOf(Reason.NO_TURN_MEASURED), verdict(summaryLine(parallax = "-5.5")).reasons)
        assertEquals(listOf(Reason.NO_TURN_MEASURED), verdict(summaryLine(steps = "3,4", parallax = "")).reasons)
    }

    @Test
    fun listsEveryFailure() {
        val v = verdict(summaryLine(state = "NOT_A_HEAD", parallax = "-20.0,-5.0", signals = "hook,low_frame_rate"))
        assertEquals(listOf(Reason.NOT_PASSED, Reason.PARALLAX_BELOW_THRESHOLD, Reason.INTEGRITY_SIGNAL), v.reasons)
        assertFalse(v.accepted)
    }

    @Test
    fun lightIsCheckedWhenRequired() {
        val strict = LivenessPolicy(-8.0969, lightThreshold = 0.5)
        assertEquals(listOf(Reason.LIGHT_NOT_FOLLOWED), verdict(summaryLine(light = "0.41"), strict).reasons)
        assertEquals(listOf(Reason.LIGHT_NOT_FOLLOWED), verdict(summaryLine(light = ""), strict).reasons)
        assertTrue(verdict(summaryLine(light = "0.6"), strict).accepted)
    }

    @Test
    fun lowFrameRateIsReportedOnly() {
        assertTrue(verdict(summaryLine(signals = "low_frame_rate")).accepted)
        assertEquals(listOf(Reason.INTEGRITY_SIGNAL), verdict(summaryLine(signals = "repeated_frames")).reasons)
    }

    @Test
    fun theFaceImageMustBeTheFaceOfTheCheck() {
        assertEquals(listOf(Reason.FACE_NOT_FROM_CHECK), verdict(summaryLine(), face = null).reasons)
        assertEquals(listOf(Reason.FACE_NOT_FROM_CHECK), verdict(summaryLine(), face = "another face".toByteArray()).reasons)
        assertEquals(listOf(Reason.FACE_NOT_FROM_CHECK), verdict(summaryLine(face = ""), face = FACE).reasons)
        val onDevice = LivenessPolicy(-8.0969, requireFaceImage = false)
        assertTrue(verdict(summaryLine(), onDevice, face = null).accepted)
        assertEquals(listOf(Reason.FACE_NOT_FROM_CHECK), verdict(summaryLine(), onDevice, face = ByteArray(3)).reasons)
    }

    @Test
    fun malformedLinesHaveNoSummary() {
        val v = verdict("hello")
        assertEquals(listOf(Reason.MALFORMED_SUMMARY), v.reasons)
        assertEquals(null, v.summary)
    }

    @Test
    fun inMemoryChallengesExpireAndAreSingleUse() {
        val clock = TestClock()
        val store = InMemoryChallengeStore(Duration.ofMinutes(5), clock = clock)
        val a = store.issue()
        val b = store.issue()
        assertTrue(a != b && a.length == 43 && ';' !in a)
        assertTrue(store.consume(a))
        assertFalse(store.consume(a))
        clock.now = clock.now.plus(Duration.ofMinutes(6))
        assertFalse(store.consume(b))
        assertFalse(store.consume("never-issued"))
    }
}
