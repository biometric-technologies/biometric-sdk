package net.iriscan.sdk.face

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.core.image.ImageColorType
import net.iriscan.sdk.face.impl.FrameIntegrity
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FrameIntegrityTest {
    /** A frame of sensor noise: no two differ at every sampled pixel. */
    private fun noisy(seed: Int): Image {
        val r = Random(seed)
        return Image(64, 48, ImageColorType.RGB, IntArray(64 * 48) { r.nextInt(0xFFFFFF) })
    }

    @Test
    fun aCameraAtThirtyFramesASecondShowsNothing() {
        val f = FrameIntegrity()
        for (k in 0 until 60) {
            f.onFrame(1000L + k * 33)
            f.onImage(noisy(k))
        }
        assertEquals(emptySet(), f.signals)
    }

    @Test
    fun timestampsThatDoNotIncreaseOrJump() {
        val back = FrameIntegrity()
        back.onFrame(100)
        back.onFrame(100)
        assertEquals(setOf(CaptureIntegritySignals.TIMESTAMPS_NOT_INCREASING), back.signals)
        val gap = FrameIntegrity()
        gap.onFrame(100)
        gap.onFrame(1200)
        assertEquals(setOf(CaptureIntegritySignals.FRAME_GAP), gap.signals)
    }

    @Test
    fun repeatedFramesFromTheThirdRepeat() {
        val f = FrameIntegrity()
        val same = noisy(1)
        f.onImage(same)
        f.onImage(same)
        f.onImage(same)
        assertTrue(f.signals.isEmpty(), "two repeats are tolerated: ${f.signals}")
        f.onImage(same)
        assertEquals(setOf(CaptureIntegritySignals.REPEATED_FRAMES), f.signals)
    }

    @Test
    fun aSlowSourceIsReportedAsLowFrameRate() {
        val f = FrameIntegrity()
        for (k in 0 until 12) f.onFrame(k * 200L)
        assertEquals(setOf(CaptureIntegritySignals.LOW_FRAME_RATE), f.signals)
    }
}
