package net.iriscan.sdk.face.impl

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.face.CaptureIntegritySignals

/**
 * Watches the frames of one check for the frame [CaptureIntegritySignals]: their timestamps, and whether a frame
 * repeats the one before exactly at [SAMPLES] x [SAMPLES] pixels spread over the image.
 */
internal class FrameIntegrity {
    private val found = LinkedHashSet<String>()
    private var first = NONE
    private var last = NONE
    private var frames = 0
    private var previousSample: IntArray? = null
    private var repeats = 0

    val signals: Set<String> get() = found

    fun onFrame(timestampMillis: Long) {
        if (last != NONE) {
            if (timestampMillis <= last) found += CaptureIntegritySignals.TIMESTAMPS_NOT_INCREASING
            else if (timestampMillis - last > MAX_GAP_MILLIS) found += CaptureIntegritySignals.FRAME_GAP
        } else {
            first = timestampMillis
        }
        last = timestampMillis
        frames++
        if (frames >= MIN_FRAMES_FOR_RATE && last > first && (frames - 1) * 1000.0 / (last - first) < MIN_FRAME_RATE) {
            found += CaptureIntegritySignals.LOW_FRAME_RATE
        }
    }

    /** A frame whose image was decoded anyway; compared with the previous decoded one. */
    fun onImage(image: Image) {
        val sample = sample(image)
        if (previousSample?.contentEquals(sample) == true && ++repeats >= MIN_REPEATS) {
            found += CaptureIntegritySignals.REPEATED_FRAMES
        }
        previousSample = sample
    }

    companion object {
        private const val NONE = Long.MIN_VALUE
        const val MAX_GAP_MILLIS = 1000L
        const val MIN_FRAME_RATE = 8.0
        const val MIN_FRAMES_FOR_RATE = 10
        const val MIN_REPEATS = 3
        const val SAMPLES = 16

        fun sample(image: Image): IntArray = IntArray(SAMPLES * SAMPLES) { k ->
            val x = (k % SAMPLES * 2 + 1) * image.width / (2 * SAMPLES)
            val y = (k / SAMPLES * 2 + 1) * image.height / (2 * SAMPLES)
            image[x, y] and 0xFFFFFF
        }
    }
}
