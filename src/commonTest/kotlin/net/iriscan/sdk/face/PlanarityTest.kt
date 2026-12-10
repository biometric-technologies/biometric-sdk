package net.iriscan.sdk.face

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlanarityTest {

    // Box-Muller transform for Gaussian noise
    private class NormalRandom(private val random: Random) {
        fun nextGaussian(mean: Double, stdDev: Double): Double {
            var u1: Double
            var u2: Double
            do {
                u1 = random.nextDouble()
                u2 = random.nextDouble()
            } while (u1 <= 1e-7)
            val z0 = sqrt(-2.0 * ln(u1)) * cos(2.0 * PI_VAL * u2)
            return mean + z0 * stdDev
        }
    }

    companion object {
        private const val PI_VAL = 3.141592653589793
    }

    @Test
    fun testExactRecovery() {
        val random = Random(42)
        val ax = DoubleArray(30)
        val ay = DoubleArray(30)
        for (i in 0 until 30) {
            ax[i] = random.nextDouble() * 400.0
            ay[i] = random.nextDouble() * 400.0
        }

        // True homography matrix H (row-major)
        // [[1.1, 0.1, 5], [-0.05, 0.95, -3], [1e-4, -2e-4, 1]]
        val hTrue = doubleArrayOf(
            1.1, 0.1, 5.0,
            -0.05, 0.95, -3.0,
            1e-4, -2e-4, 1.0
        )

        val bx = DoubleArray(30)
        val by = DoubleArray(30)
        for (i in 0 until 30) {
            val x = ax[i]
            val y = ay[i]
            val u = hTrue[0] * x + hTrue[1] * y + hTrue[2]
            val v = hTrue[3] * x + hTrue[4] * y + hTrue[5]
            val w = hTrue[6] * x + hTrue[7] * y + hTrue[8]
            bx[i] = u / w
            by[i] = v / w
        }

        val hFit = Planarity.homography(ax, ay, bx, by)
        assertNotNull(hFit)

        for (i in 0 until 30) {
            val x = ax[i]
            val y = ay[i]
            val uTrue = hTrue[0] * x + hTrue[1] * y + hTrue[2]
            val vTrue = hTrue[3] * x + hTrue[4] * y + hTrue[5]
            val wTrue = hTrue[6] * x + hTrue[7] * y + hTrue[8]
            val tx = uTrue / wTrue
            val ty = vTrue / wTrue

            val uFit = hFit[0] * x + hFit[1] * y + hFit[2]
            val vFit = hFit[3] * x + hFit[4] * y + hFit[5]
            val wFit = hFit[6] * x + hFit[7] * y + hFit[8]
            val fx = uFit / wFit
            val fy = vFit / wFit

            val dist = sqrt((fx - tx) * (fx - tx) + (fy - ty) * (fy - ty))
            assertTrue(dist < 1e-6, "Distance $dist exceeds 1e-6 at index $i")
        }
    }

    @Test
    fun testPlaneWithNoise() {
        val hTrue = doubleArrayOf(
            1.1, 0.1, 5.0,
            -0.05, 0.95, -3.0,
            1e-4, -2e-4, 1.0
        )

        for (seed in 1..20) {
            val random = Random(seed)
            val normal = NormalRandom(random)
            val ax = DoubleArray(30)
            val ay = DoubleArray(30)
            for (i in 0 until 30) {
                ax[i] = random.nextDouble() * 400.0
                ay[i] = random.nextDouble() * 400.0
            }

            val bx = DoubleArray(30)
            val by = DoubleArray(30)
            for (i in 0 until 30) {
                val x = ax[i]
                val y = ay[i]
                val u = hTrue[0] * x + hTrue[1] * y + hTrue[2]
                val v = hTrue[3] * x + hTrue[4] * y + hTrue[5]
                val w = hTrue[6] * x + hTrue[7] * y + hTrue[8]
                bx[i] = (u / w) + normal.nextGaussian(0.0, 0.5)
                by[i] = (v / w) + normal.nextGaussian(0.0, 0.5)
            }

            val res = Planarity.residual(ax, ay, bx, by, 60.0)
            assertNotNull(res)
            assertTrue(res < 0.02, "Residual $res for seed $seed is not below 0.02")
        }
    }

    @Test
    fun testNonPlanarObject() {
        val f = 500.0
        val distZ = 600.0
        val theta = 25.0 * PI_VAL / 180.0
        val cosT = cos(theta)
        val sinT = sin(theta)

        for (seed in 1..20) {
            val random = Random(seed)
            val normal = NormalRandom(random)

            val ax = DoubleArray(200)
            val ay = DoubleArray(200)
            val bx = DoubleArray(200)
            val by = DoubleArray(200)

            for (i in 0 until 200) {
                val x3d = random.nextDouble() * 200.0 - 100.0
                val y3d = random.nextDouble() * 200.0 - 100.0
                val z3d = 60.0 * exp(-(x3d * x3d + y3d * y3d) / (2.0 * 60.0 * 60.0))

                // View 1 (straight)
                val denom1 = distZ - z3d
                val imgX1 = f * x3d / denom1
                val imgY1 = f * y3d / denom1

                // View 2 (rotated by theta about vertical axis)
                // X' = X cosT + Z sinT
                // Y' = Y
                // Z' = -X sinT + Z cosT
                val xRot = x3d * cosT + z3d * sinT
                val yRot = y3d
                val zRot = -x3d * sinT + z3d * cosT

                val denom2 = distZ - zRot
                val imgX2 = f * xRot / denom2
                val imgY2 = f * yRot / denom2

                ax[i] = imgX1 + normal.nextGaussian(0.0, 0.5)
                ay[i] = imgY1 + normal.nextGaussian(0.0, 0.5)
                bx[i] = imgX2 + normal.nextGaussian(0.0, 0.5)
                by[i] = imgY2 + normal.nextGaussian(0.0, 0.5)
            }

            val res = Planarity.residual(ax, ay, bx, by, 60.0)
            assertNotNull(res)
            assertTrue(res > 0.05, "Residual $res for seed $seed is not above 0.05")
        }
    }

    @Test
    fun testEdgeCasesAndNulls() {
        val ax3 = doubleArrayOf(0.0, 1.0, 2.0)
        val ay3 = doubleArrayOf(0.0, 1.0, 2.0)
        val bx3 = doubleArrayOf(0.0, 1.0, 2.0)
        val by3 = doubleArrayOf(0.0, 1.0, 2.0)
        assertNull(Planarity.homography(ax3, ay3, bx3, by3))

        val axDiff = doubleArrayOf(0.0, 1.0, 2.0, 3.0, 4.0)
        val ayDiff = doubleArrayOf(0.0, 1.0, 2.0, 3.0, 4.0)
        val bxDiff = doubleArrayOf(0.0, 1.0, 2.0, 3.0)
        val byDiff = doubleArrayOf(0.0, 1.0, 2.0, 3.0)
        assertNull(Planarity.homography(axDiff, ayDiff, bxDiff, byDiff))

        // 10 points on one line
        val axLine = DoubleArray(10) { it.toDouble() }
        val ayLine = DoubleArray(10) { it.toDouble() }
        val bxLine = DoubleArray(10) { it.toDouble() }
        val byLine = DoubleArray(10) { it.toDouble() }
        assertNull(Planarity.homography(axLine, ayLine, bxLine, byLine))

        val ax4 = doubleArrayOf(0.0, 1.0, 0.0, 1.0)
        val ay4 = doubleArrayOf(0.0, 0.0, 1.0, 1.0)
        val bx4 = doubleArrayOf(0.0, 1.0, 0.0, 1.0)
        val by4 = doubleArrayOf(0.0, 0.0, 1.0, 1.0)
        assertNull(Planarity.residual(ax4, ay4, bx4, by4, 0.0))
        assertNull(Planarity.residual(ax4, ay4, bx4, by4, -1.0))
    }

    @Test
    fun testCombinedScore() {
        val e = 0.5
        val score = Planarity.combinedScore(e, e)
        assertEquals(ln(e) + ln(e), score, 1e-6)
        assertEquals(2.0, Planarity.combinedScore(kotlin.math.E, kotlin.math.E), 1e-6)

        assertTrue(Planarity.combinedScore(0.0, 0.5).isNaN())
        assertTrue(Planarity.combinedScore(0.5, -0.1).isNaN())
    }

    /**
     * 200 points with x, y uniform in [-100, 100] on the surface given by [surface] (x, y -> X, Y, Z in px), seen by
     * a pinhole camera (focal length 500, distance 600) straight and turned by 25° about the vertical axis, with
     * Gaussian noise of 0.5 px on both views. Returns ax, ay, bx, by.
     */
    private fun twoViews(seed: Int, surface: (Double, Double) -> DoubleArray): Array<DoubleArray> {
        val random = Random(seed)
        val normal = NormalRandom(random)
        val t = 25.0 * PI_VAL / 180.0
        val v = Array(4) { DoubleArray(200) }
        for (i in 0 until 200) {
            val p = surface(random.nextDouble() * 200.0 - 100.0, random.nextDouble() * 200.0 - 100.0)
            v[0][i] = 500.0 * p[0] / (600.0 - p[2]) + normal.nextGaussian(0.0, 0.5)
            v[1][i] = 500.0 * p[1] / (600.0 - p[2]) + normal.nextGaussian(0.0, 0.5)
            val xr = p[0] * cos(t) + p[2] * sin(t)
            val zr = -p[0] * sin(t) + p[2] * cos(t)
            v[2][i] = 500.0 * xr / (600.0 - zr) + normal.nextGaussian(0.0, 0.5)
            v[3][i] = 500.0 * p[1] / (600.0 - zr) + normal.nextGaussian(0.0, 0.5)
        }
        return v
    }

    @Test
    fun bentResidualIgnoresABentSurfaceButNotABump() {
        for (seed in 1..20) {
            // a plane stays at the noise level
            val plane = twoViews(seed) { x, y -> doubleArrayOf(x, y, 0.0) }
            val pr = Planarity.bentResidual(plane[0], plane[1], plane[2], plane[3], 60.0)
            assertNotNull(pr)
            assertTrue(pr < 0.02, "plane: $pr for seed $seed")
            // a sheet bent around the vertical axis (radius 120 px): the homography alone leaves a residual,
            // the smooth warp removes it
            val cylinder = twoViews(seed) { x, y -> doubleArrayOf(120.0 * sin(x / 120.0), y, 120.0 * (cos(x / 120.0) - 1)) }
            val plain = Planarity.residual(cylinder[0], cylinder[1], cylinder[2], cylinder[3], 60.0)
            val bent = Planarity.bentResidual(cylinder[0], cylinder[1], cylinder[2], cylinder[3], 60.0)
            assertNotNull(plain)
            assertNotNull(bent)
            assertTrue(plain > 0.045, "cylinder, plain: $plain for seed $seed")
            assertTrue(bent < 0.022, "cylinder, bent: $bent for seed $seed")
            // a local bump (like a nose) keeps most of its residual
            val bump = twoViews(seed) { x, y -> doubleArrayOf(x, y, 60.0 * exp(-(x * x + y * y) / (2.0 * 60.0 * 60.0))) }
            val br = Planarity.bentResidual(bump[0], bump[1], bump[2], bump[3], 60.0)
            assertNotNull(br)
            assertTrue(br > 0.025, "bump: $br for seed $seed")
        }
    }

    @Test
    fun bentResidualNeedsSevenPointsAndAScale() {
        val ax = doubleArrayOf(0.0, 10.0, 0.0, 10.0, 5.0, 2.0)
        val ay = doubleArrayOf(0.0, 0.0, 10.0, 10.0, 5.0, 7.0)
        assertNull(Planarity.bentResidual(ax, ay, ax, ay, 60.0))
        val ax7 = ax + 8.0
        val ay7 = ay + 3.0
        assertNull(Planarity.bentResidual(ax7, ay7, ax7, ay7, 0.0))
        assertNotNull(Planarity.bentResidual(ax7, ay7, ax7, ay7, 60.0))
    }
}
