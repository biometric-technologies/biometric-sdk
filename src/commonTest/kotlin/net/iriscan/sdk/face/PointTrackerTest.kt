package net.iriscan.sdk.face

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PointTrackerTest {

    /** A smooth texture with structure in every direction, so every window has two strong gradients. */
    private fun texture(x: Double, y: Double): Double =
        128 + 40 * sin(0.21 * x + 0.13 * y) + 30 * sin(0.07 * x - 0.19 * y) + 20 * sin(0.31 * x + 0.27 * y)

    /** 200x200 frame showing the texture moved by (dx, dy). */
    private fun shifted(dx: Double, dy: Double, size: Int = 200) =
        GreyImage(size, size, FloatArray(size * size) { i -> texture((i % size) - dx, (i / size) - dy).toFloat() })

    private val gridX = DoubleArray(36) { 50.0 + 20 * (it % 6) }
    private val gridY = DoubleArray(36) { 50.0 + 20 * (it / 6) }

    private fun assertTracked(r: PointTracker.Result, ex: DoubleArray, ey: DoubleArray, tolerance: Double) {
        for (i in ex.indices) {
            assertTrue(r.alive[i], "point $i lost")
            val err = sqrt((r.x[i] - ex[i]) * (r.x[i] - ex[i]) + (r.y[i] - ey[i]) * (r.y[i] - ey[i]))
            assertTrue(err < tolerance, "point $i off by $err px")
        }
    }

    @Test
    fun subPixelShift() {
        val r = PointTracker().track(listOf(shifted(0.0, 0.0), shifted(1.3, -0.7)), gridX, gridY)
        assertTracked(r, DoubleArray(36) { gridX[it] + 1.3 }, DoubleArray(36) { gridY[it] - 0.7 }, 0.05)
    }

    @Test
    fun largeShift() {
        val r = PointTracker(levels = 3).track(listOf(shifted(0.0, 0.0), shifted(12.0, -9.0)), gridX, gridY)
        assertTracked(r, DoubleArray(36) { gridX[it] + 12 }, DoubleArray(36) { gridY[it] - 9 }, 0.1)
    }

    @Test
    fun sequenceOfSmallSteps() {
        val frames = (0..10).map { shifted(1.2 * it, 0.4 * it) }
        val r = PointTracker().track(frames, gridX, gridY)
        assertTracked(r, DoubleArray(36) { gridX[it] + 12 }, DoubleArray(36) { gridY[it] + 4 }, 0.2)
    }

    @Test
    fun smallRotation() {
        val a = 2.0 * PI / 180
        val c = 100.0
        // The frame shows the texture turned by a about the centre: pixel p shows texture(R(-a)(p - c) + c).
        val rotated = GreyImage(200, 200, FloatArray(200 * 200) { i ->
            val x = (i % 200) - c
            val y = (i / 200) - c
            texture(cos(a) * x + sin(a) * y + c, -sin(a) * x + cos(a) * y + c).toFloat()
        })
        val r = PointTracker().track(listOf(shifted(0.0, 0.0), rotated), gridX, gridY)
        val ex = DoubleArray(36) { cos(a) * (gridX[it] - c) - sin(a) * (gridY[it] - c) + c }
        val ey = DoubleArray(36) { sin(a) * (gridX[it] - c) + cos(a) * (gridY[it] - c) + c }
        // LK models a shift per window; a 2° turn skews a 21 px window by about 0.35 px from side to side, so
        // the centre lands within a few tenths of a pixel (OpenCV: 0.24 px on this frame).
        assertTracked(r, ex, ey, 0.3)
    }

    @Test
    fun occludedPointIsDropped() {
        val second = shifted(1.0, 1.0)
        // A 30x30 patch of constant grey around (90, 90) in the second frame hides that point.
        for (y in 75 until 105) for (x in 75 until 105) second.pixels[y * 200 + x] = 128f
        val xs = doubleArrayOf(90.0, 130.0, 50.0)
        val ys = doubleArrayOf(90.0, 130.0, 90.0)
        val r = PointTracker().track(listOf(shifted(0.0, 0.0), second), xs, ys)
        assertFalse(r.alive[0], "the hidden point must be dropped")
        assertTrue(r.alive[1] && r.alive[2], "points 40 px away must survive")
    }

    @Test
    fun pointsTheWindowCannotHold() {
        val nearBorder = PointTracker(windowSize = 21)
            .track(listOf(shifted(0.0, 0.0), shifted(0.5, 0.5)), doubleArrayOf(3.0), doubleArrayOf(100.0))
        assertFalse(nearBorder.alive[0])
        val flat = GreyImage(200, 200, FloatArray(200 * 200) { 128f })
        val r = PointTracker().track(listOf(flat, flat), gridX, gridY)
        assertTrue(r.alive.none { it })
    }

    @Test
    fun greyFromRgb() {
        val g = GreyImage.fromRgb(byteArrayOf(255.toByte(), 0, 0, 0, 0, 255.toByte()), 2, 1)
        assertEquals(0.299 * 255, g.pixels[0].toDouble(), 1e-3)
        assertEquals(0.114 * 255, g.pixels[1].toDouble(), 1e-3)
    }
}
