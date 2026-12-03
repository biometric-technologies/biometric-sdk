package net.iriscan.sdk.face.impl

import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The face encoder and the photo liveness check build their model inputs in FaceTensors.kt since
 * LiteRT 2 has no Support Library. These tests pin what the Support Library operators handed to the
 * models, so that face templates and liveness scores stay the same. The functions take plain arrays,
 * so the tests run on the host JVM; the bilinear resize itself is Android's and is checked on a
 * device by the samples.
 */
class FaceTensorsTest {

    @Test
    fun pixelsBecomeRedGreenBlueValuesAndDropAlpha() {
        val pixels = intArrayOf(0xFF102030.toInt(), 0x80FFFFFF.toInt(), 0x00000001)
        assertContentEquals(floatArrayOf(16f, 32f, 48f, 255f, 255f, 255f, 0f, 0f, 1f), rgbOf(pixels))
    }

    @Test
    fun faceNetInputHasZeroMeanAndUnitDeviation() {
        val values = floatArrayOf(0f, 10f, 20f, 30f, 40f, 50f, 60f, 70f, 80f, 90f, 100f, 255f)
        // Population deviation over all channels of the crop, as the Support Library operator had it
        val mean = values.average()
        val deviation = sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
        val expected = FloatArray(values.size) { ((values[it] - mean) / deviation).toFloat() }
        assertAllClose(expected, faceNetInput(values))
    }

    @Test
    fun faceNetInputOfAFlatCropIsZeroInsteadOfNotANumber() {
        // A crop of one colour has no deviation; it is divided by 1 / sqrt(n) instead of 0
        val output = faceNetInput(FloatArray(12) { 128f })
        assertTrue(output.all { it == 0f }, "values: ${output.toList()}")
    }

    @Test
    fun livenessInputIsScaledToMinusOneToOneInChannelFirstOrder() {
        val height = 2
        val width = 3
        val values = FloatArray(height * width * CHANNELS) { it * 14f }
        val output = livenessInput(values, height, width)
        // The liveness model takes channels first: all red values, then all green, then all blue
        val expected = FloatArray(values.size)
        for (c in 0 until CHANNELS) for (y in 0 until height) for (x in 0 until width) {
            val pixel = values[(y * width + x) * CHANNELS + c]
            expected[c * height * width + y * width + x] = (pixel / 255f - 0.5f) / 0.5f
        }
        assertAllClose(expected, output)
    }

    private fun assertAllClose(expected: FloatArray, actual: FloatArray) {
        assertEquals(expected.size, actual.size, "number of values")
        for (i in expected.indices) {
            assertEquals(expected[i], actual[i], FLOAT_TOLERANCE, "value $i of ${actual.toList()}")
        }
    }

    private companion object {
        const val CHANNELS = 3
        const val FLOAT_TOLERANCE = 1e-5f
    }
}
