package net.iriscan.verifier

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeadTurnSummaryTest {
    @Test
    fun readsEveryField() {
        val s = HeadTurnSummary.parse(summaryLine(signals = "low_frame_rate,root"))
        assertEquals("c1", s.challenge)
        assertEquals("0123456789abcdef0123456789abcdef", s.session)
        assertEquals("PASSED", s.state)
        assertEquals(listOf(1, 3, 2), s.steps)
        assertEquals(listOf(-5.5, -6.25), s.parallaxScores)
        assertEquals(0.41, s.lightScore)
        assertEquals(setOf("low_frame_rate", "root"), s.signals)
        assertEquals(FACE_DIGEST, s.faceDigest)
    }

    @Test
    fun readsWhatTheSdkWritesForMissingValues() {
        val s = HeadTurnSummary.parse(summaryLine(challenge = "", parallax = "NaN,0.0001", light = "", face = ""))
        assertEquals("", s.challenge)
        assertTrue(s.parallaxScores[0].isNaN())
        assertEquals(1.0E-4, s.parallaxScores[1])
        assertNull(s.lightScore)
        assertNull(s.faceDigest)
    }

    @Test
    fun rejectsAnythingElse() {
        val bad = listOf(
            "",
            summaryLine().replace("iriscan-head-turn-v1", "iriscan-head-turn-v2"),
            summaryLine() + ";extra=1",
            summaryLine().replace(";steps=", ";stepz="),
            summaryLine().replace("0123456789abcdef0123456789abcdef", "0123"),
            summaryLine(steps = "1,5"),
            summaryLine(steps = ""),
            summaryLine(parallax = "Infinity"),
            summaryLine(parallax = "0x10"),
            summaryLine(parallax = " 1.0"),
            summaryLine(parallax = "1.0E-4"),
            summaryLine(parallax = "0.1234567"),
            summaryLine(face = "ABC"),
            summaryLine(face = FACE_DIGEST.uppercase()),
            summaryLine().substringBefore(";face="),
            summaryLine(light = "NaN"),
            summaryLine(state = "passed"),
            summaryLine(signals = "Root"),
            summaryLine(challenge = "x".repeat(257)),
        )
        for (line in bad) {
            val e = assertFailsWith<VerificationException>(line) { HeadTurnSummary.parse(line) }
            assertEquals(Reason.MALFORMED_SUMMARY, e.reason)
        }
    }
}
