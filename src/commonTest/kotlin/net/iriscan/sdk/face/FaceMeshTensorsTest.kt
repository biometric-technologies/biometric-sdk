package net.iriscan.sdk.face

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.core.image.ImageColorType
import net.iriscan.sdk.face.impl.FaceMeshRoi
import net.iriscan.sdk.face.impl.FaceMeshTensors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FaceMeshTensorsTest {

    /** 300x300 RGB image whose red channel is x and green channel is y (mod 256), blue 7. */
    private val ramp = Image(300, 300, ImageColorType.RGB, IntArray(300 * 300) { i ->
        ((i % 300) % 256 shl 16) or ((i / 300) % 256 shl 8) or 7
    })

    private fun rgb(input: FloatArray, u: Int, v: Int) = (v * 192 + u) * 3

    @Test
    fun roiIsTheMediaPipeSquareAroundTheBox() {
        val roi = FaceMeshTensors.roi(100.0, 50.0, 80.0, 100.0, 120.0, 80.0, 160.0, 80.0)
        assertEquals(140.0, roi.centerX, 1e-9)
        assertEquals(100.0, roi.centerY, 1e-9)
        assertEquals(150.0, roi.size, 1e-9)
        assertEquals(0.0, roi.rotation, 1e-9)
    }

    @Test
    fun roiRotationFollowsTheEyeLine() {
        val tilted = FaceMeshTensors.roi(0.0, 0.0, 50.0, 50.0, 0.0, 0.0, 10.0, 10.0 * tan(10.0 * PI / 180))
        assertEquals(10.0 * PI / 180, tilted.rotation, 1e-9)
        // an upside-down face: the person's right eye is on the right of the image
        val upsideDown = FaceMeshTensors.roi(0.0, 0.0, 50.0, 50.0, 100.0, 0.0, 0.0, 0.0)
        assertEquals(-PI, upsideDown.rotation, 1e-9)
    }

    @Test
    fun eyesInEitherOrderGiveTheSameCrop() {
        val a = FaceMeshTensors.roiFromEyes(100.0, 50.0, 80.0, 100.0, 120.0, 80.0, 160.0, 84.0)
        val b = FaceMeshTensors.roiFromEyes(100.0, 50.0, 80.0, 100.0, 160.0, 84.0, 120.0, 80.0)
        assertEquals(a.rotation, b.rotation, 1e-12)
        assertTrue(abs(a.rotation) < 0.2, "an upright face is not turned upside down: ${a.rotation}")
    }

    @Test
    fun straightCropCopiesThePixels() {
        val input = FaceMeshTensors.input(ramp, FaceMeshRoi(150.0, 150.0, 192.0, 0.0))
        assertEquals(192 * 192 * 3, input.size)
        for (v in 0 until 192) for (u in 0 until 192) {
            val o = rgb(input, u, v)
            assertEquals((54 + u) / 255f, input[o], 1e-6f)
            assertEquals((54 + v) / 255f, input[o + 1], 1e-6f)
            assertEquals(7 / 255f, input[o + 2], 1e-6f)
        }
    }

    @Test
    fun quarterTurnCrop() {
        // rotated by 90°: crop pixel (u, v) shows the image at (246 - v, 54 + u)
        val input = FaceMeshTensors.input(ramp, FaceMeshRoi(150.0, 150.0, 192.0, PI / 2))
        for ((u, v) in listOf(0 to 0, 10 to 100, 191 to 191, 96 to 37)) {
            val o = rgb(input, u, v)
            assertEquals((246 - v) / 255f, input[o], 1e-5f, "red at ($u, $v)")
            assertEquals((54 + u) / 255f, input[o + 1], 1e-5f, "green at ($u, $v)")
        }
    }

    @Test
    fun outsideTheImageIsBlack() {
        val input = FaceMeshTensors.input(ramp, FaceMeshRoi(0.0, 0.0, 192.0, 0.0))
        // crop pixel (0, 0) is at image (-96, -96), crop pixel (96, 96) at image (0, 0)
        for (k in 0 until 3) assertEquals(0f, input[rgb(input, 0, 0) + k])
        assertEquals(7 / 255f, input[rgb(input, 96, 96) + 2], 1e-6f)
    }

    @Test
    fun decodeMapsCropPixelsToTheImage() {
        val roi = FaceMeshRoi(120.0, 90.0, 200.0, 0.3)
        val output = FloatArray(FaceMeshTensors.OUTPUT_SIZE)
        output[0] = 96f
        output[1] = 96f
        output[3] = 96f + 19.2f
        output[4] = 96f
        val points = assertNotNull(FaceMeshTensors.decode(output, roi))
        assertEquals(120.0, points.x[0], 1e-9)
        assertEquals(90.0, points.y[0], 1e-9)
        // 19.2 crop pixels along the crop's x axis = 20 image pixels along the rotated axis
        assertEquals(120.0 + 20 * cos(0.3), points.x[1], 1e-4)
        assertEquals(90.0 + 20 * sin(0.3), points.y[1], 1e-4)
        assertNull(FaceMeshTensors.decode(FloatArray(10), roi))
    }

    @Test
    fun decodeUndoesTheCrop() {
        // A bright dot at (170, 110); in a rotated crop, the brightest pixel decodes back to the dot.
        val dot = Image(300, 300, ImageColorType.GRAY, IntArray(300 * 300) { i ->
            val dx = (i % 300) - 170.0
            val dy = (i / 300) - 110.0
            if (dx * dx + dy * dy <= 2.0) 255 else 0
        })
        val roi = FaceMeshRoi(150.0, 130.0, 120.0, -0.4)
        val input = FaceMeshTensors.input(dot, roi)
        var best = 0
        for (p in 0 until 192 * 192) if (input[p * 3] > input[best * 3]) best = p
        val output = FloatArray(FaceMeshTensors.OUTPUT_SIZE)
        output[0] = (best % 192).toFloat()
        output[1] = (best / 192).toFloat()
        val points = assertNotNull(FaceMeshTensors.decode(output, roi))
        val err = sqrt((points.x[0] - 170) * (points.x[0] - 170) + (points.y[0] - 110) * (points.y[0] - 110))
        assertTrue(err <= 1.0, "decoded the dot $err px away")
    }

    @Test
    fun faceProbabilityIsTheSigmoidOfTheLogit() {
        assertEquals(0.5, FaceMeshTensors.faceProbability(0f), 1e-12)
        assertTrue(FaceMeshTensors.faceProbability(10f) > 0.9999)
        assertTrue(abs(FaceMeshTensors.faceProbability(-8f)) < 0.001)
    }
}
