package net.iriscan.sdk.face

import net.iriscan.sdk.face.impl.DenseFlowFollower
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DenseFlowTest {

    private fun texture(x: Double, y: Double): Double =
        128 + 40 * sin(0.21 * x + 0.13 * y) + 30 * sin(0.07 * x - 0.19 * y) + 20 * sin(0.31 * x + 0.27 * y)

    /** The texture at (x - dx(x, y), y - dy(x, y)), rounded to whole grey levels. */
    private fun image(w: Int, h: Int, dx: (Double, Double) -> Double = { _, _ -> 0.0 }, dy: (Double, Double) -> Double = { _, _ -> 0.0 }) =
        GreyImage(w, h, FloatArray(w * h) { k ->
            val x = (k % w).toDouble()
            val y = (k / w).toDouble()
            round(texture(x - dx(x, y), y - dy(x, y))).coerceIn(0.0, 255.0).toFloat()
        })

    @Test
    fun sameFlowAsOpenCv() {
        // Reference: OpenCV 4.11 DISOpticalFlow PRESET_MEDIUM on the same two 96 x 72 images (they are defined by the
        // formula, so the test needs no files). The true motion is in the comments; DIS is close to it, and this
        // port must be close to DIS.
        val dx = { _: Double, y: Double -> 2.5 + 0.02 * (y - 36) }
        val dy = { x: Double, _: Double -> -1.5 + 0.015 * (x - 48) }
        val f = DenseFlow().calc(image(96, 72), image(96, 72, dx, dy))
        val reference = listOf(
            intArrayOf(20, 16) to floatArrayOf(2.0436f, -1.8409f), // true 2.100, -1.920
            intArrayOf(48, 36) to floatArrayOf(2.4483f, -1.4491f), // true 2.500, -1.500
            intArrayOf(76, 56) to floatArrayOf(2.8951f, -1.0540f), // true 2.900, -1.080
            intArrayOf(30, 50) to floatArrayOf(2.6918f, -1.7073f), // true 2.780, -1.770
            intArrayOf(70, 20) to floatArrayOf(2.0900f, -1.1272f), // true 2.180, -1.170
            intArrayOf(10, 60) to floatArrayOf(2.8736f, -1.9653f), // true 2.980, -2.070
            intArrayOf(85, 10) to floatArrayOf(1.9121f, -0.9312f), // true 1.980, -0.945
            intArrayOf(48, 8) to floatArrayOf(1.9451f, -1.4578f), // true 1.940, -1.500
            intArrayOf(60, 45) to floatArrayOf(2.6650f, -1.2786f), // true 2.680, -1.320
        )
        for ((p, uv) in reference) {
            val k = p[1] * 96 + p[0]
            assertEquals(uv[0], f.u[k], 0.002f, "u at ${p.toList()}")
            assertEquals(uv[1], f.v[k], 0.002f, "v at ${p.toList()}")
        }
    }

    @Test
    fun uniformShift() {
        val f = DenseFlow().calc(image(160, 120), image(160, 120, { _, _ -> 3.4 }, { _, _ -> -2.2 }))
        for (y in 20 until 100 step 10) for (x in 20 until 140 step 10) {
            val d = f.at(x.toDouble(), y.toDouble())
            assertTrue(abs(d[0] - 3.4) < 0.1 && abs(d[1] + 2.2) < 0.1, "($x, $y): ${d.toList()}")
        }
    }

    @Test
    fun followAddsTheStepsUp() {
        val frames = (0..3).map { k -> image(160, 120, { _, _ -> 1.5 * k }, { _, _ -> 0.5 * k }) }
        val xs = doubleArrayOf(40.0, 80.0, 120.0)
        val ys = doubleArrayOf(40.0, 60.0, 80.0)
        val r = DenseFlow().follow(frames, xs, ys)
        for (i in xs.indices) {
            assertTrue(r.alive[i])
            assertEquals(xs[i] + 4.5, r.x[i], 0.2)
            assertEquals(ys[i] + 1.5, r.y[i], 0.2)
        }
    }

    @Test
    fun theStreamingFollowerOfTheLivenessCheckIsTheSame() {
        val frames = (0..2).map { k -> image(160, 120, { _, _ -> 2.0 * k }, { _, _ -> -1.0 * k }) }
        val xs = doubleArrayOf(50.0, 90.0)
        val ys = doubleArrayOf(50.0, 70.0)
        val batch = DenseFlow().follow(frames, xs, ys)
        val f = DenseFlowFollower()
        f.begin(frames[0], xs, ys, 60.0)
        f.next(frames[1])
        f.next(frames[2])
        val stream = f.result()
        for (i in xs.indices) {
            assertEquals(batch.x[i], stream.x[i], 1e-9)
            assertEquals(batch.y[i], stream.y[i], 1e-9)
        }
    }

    @Test
    fun everySecondFrameAndTheLastOne() {
        val frames = (0..3).map { k -> image(160, 120, { _, _ -> 1.5 * k }, { _, _ -> 0.5 * k }) }
        val xs = doubleArrayOf(60.0, 100.0)
        val ys = doubleArrayOf(50.0, 70.0)
        // frames 0, 2, then the last one (3), as the evaluation's grays[::2] + [grays[-1]]
        val expected = DenseFlow().follow(listOf(frames[0], frames[2], frames[3]), xs, ys)
        val f = DenseFlowFollower(every = 2)
        f.begin(frames[0], xs, ys, 60.0)
        for (k in 1..3) f.next(frames[k])
        val r = f.result()
        for (i in xs.indices) {
            assertEquals(expected.x[i], r.x[i], 1e-9)
            assertEquals(expected.y[i], r.y[i], 1e-9)
        }
        // an odd number of frames ends on a used one: 0, 2, 4
        val five = frames + image(160, 120, { _, _ -> 6.0 }, { _, _ -> 2.0 })
        val g = DenseFlowFollower(every = 2)
        g.begin(five[0], xs, ys, 60.0)
        for (k in 1..4) g.next(five[k])
        val e5 = DenseFlow().follow(listOf(five[0], five[2], five[4]), xs, ys)
        assertEquals(e5.x[0], g.result().x[0], 1e-9)
    }

    @Test
    fun tooSmallOrDifferentSizes() {
        assertFailsWith<IllegalArgumentException> { DenseFlow().calc(image(10, 10), image(10, 10)) }
        assertFailsWith<IllegalArgumentException> { DenseFlow().calc(image(96, 72), image(72, 96)) }
    }
}
