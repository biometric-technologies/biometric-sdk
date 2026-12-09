package net.iriscan.sdk.face

import net.iriscan.sdk.face.impl.ParallaxLiveness
import kotlin.math.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParallaxLivenessTest {

    @Test
    fun testHomographyRecoversKnownMatrix() {
        // Create 20 synthetic points
        val n = 20
        val a = DoubleArray(2 * n)
        for (i in 0 until n) {
            a[2 * i] = (i - 10) * 0.5
            a[2 * i + 1] = ((i * 7) % 11 - 5) * 0.5
        }

        // Known homography matrix H (row-major)
        // h8 = 1
        val hKnown = doubleArrayOf(
            1.1, 0.05, 10.0,
            -0.03, 0.95, -5.0,
            0.001, 0.002, 1.0
        )

        val b = DoubleArray(2 * n)
        for (i in 0 until n) {
            val x = a[2 * i]
            val y = a[2 * i + 1]
            val denom = hKnown[6] * x + hKnown[7] * y + hKnown[8]
            b[2 * i] = (hKnown[0] * x + hKnown[1] * y + hKnown[2]) / denom
            b[2 * i + 1] = (hKnown[3] * x + hKnown[4] * y + hKnown[5]) / denom
        }

        val hRecovered = ParallaxLiveness.homography(a, b)
        assertNotNull(hRecovered)

        for (i in 0..8) {
            assertEquals(hKnown[i], hRecovered[i], 1e-6)
        }
    }

    @Test
    fun testFaceCloudRotatedHighParallaxScore() {
        // 3D point cloud of about 200 points shaped like a face
        val points = mutableListOf<Triple<Double, Double, Double>>()
        // Ellipsoid cap plus Gaussian bump for the nose
        val nLat = 15
        val nLon = 15
        for (lat in 0..nLat) {
            val phi = (lat.toDouble() / nLat - 0.5) * PI * 0.8 // -0.4pi to 0.4pi
            for (lon in 0..nLon) {
                val theta = (lon.toDouble() / nLon - 0.5) * PI // -0.5pi to 0.5pi
                val x = 6.0 * cos(phi) * sin(theta)
                val y = 5.0 * sin(phi)
                // Ellipsoid depth base
                var z = 3.0 * cos(phi) * cos(theta)

                // Gaussian bump for nose near center (theta ~ 0, phi ~ 0)
                val noseDist = theta * theta + phi * phi
                val nose = 3.0 * exp(-noseDist * 4.0)
                z += nose

                points.add(Triple(x, y, z))
            }
        }

        val numPts = points.size
        assertTrue(numPts >= 150)

        // Inter-ocular distance scale in frame a (approx width between eyes around x = -2 and x = 2)
        val scale = 4.0

        // Frame a: camera at origin looking along +Z (or pinhole 35 units away)
        // Pinhole camera projection: X' = X / (1 - Z / 35), Y' = Y / (1 - Z / 35)
        // Wait, camera 35 units away looking at object around z=0. If object is at z, distance from camera is 35 - z.
        // Let's define projection: X_proj = X * (35 / (35 - Z)) (if camera at z = -35 looking towards +z)
        // Let's use the task description: "rotated by 20° about the vertical axis through a pivot 9 units behind it, projected with a pinhole camera 35 units away"
        // Let's set camera at (0, 0, -35), object centered around origin.
        // For a point (X, Y, Z):
        // Projection on z = 0 plane: (X * 35 / (35 + Z), Y * 35 / (35 + Z)) -- wait, if camera at -35 and screen at z = 0, or camera at origin and object at Z?
        // Usually, pinhole camera at distance D: projected coordinate = X / (1 - Z / D) or X * D / (D - Z).
        // Let's implement standard pinhole projection function:
        fun project(pts: List<Triple<Double, Double, Double>>, rotYDeg: Double): Pair<DoubleArray, DoubleArray> {
            val rad = Math.toRadians(rotYDeg)
            val cosR = cos(rad)
            val sinR = sin(rad)
            val pivotZ = -9.0
            val camZ = -35.0

            val aArr = DoubleArray(pts.size * 2)
            val depthArr = DoubleArray(pts.size)

            for (i in pts.indices) {
                val p = pts[i]
                // Translate so pivot is at origin for rotation, or rotate about (0, 0, pivotZ)
                // Pivot 9 units behind origin means pivot is at (0, 0, -9).
                val x0 = p.first
                val y0 = p.second
                val z0 = p.third // depth relative to front/center

                // Rotate about vertical axis (Y-axis) through (0, 0, -9)
                val zRel = z0 - pivotZ
                val xRot = x0 * cosR + zRel * sinR
                val yRot = y0
                val zRot = -x0 * sinR + zRel * cosR + pivotZ

                // Pinhole camera at (0, 0, camZ) = (0, 0, -35), image plane at z = 0
                // ray from camera (0,0,-35) to (xRot, yRot, zRot):
                // t = (0 - (-35)) / (zRot - (-35)) = 35 / (35 + zRot)
                val f = 35.0 / (35.0 + zRot)
                val xProj = xRot * f
                val yProj = yRot * f

                aArr[2 * i] = xProj
                aArr[2 * i + 1] = yProj
                depthArr[i] = z0
            }
            return Pair(aArr, depthArr)
        }

        val (frameA, depthA) = project(points, 0.0)
        val (frameB, _) = project(points, 20.0)

        val score = ParallaxLiveness.parallaxScore(frameA, frameB, depthA, scale)
        assertTrue(score > 0.8, "Expected parallax score > 0.8 for 3D face rotated, got $score")
    }

    @Test
    fun testFlatPhotoLowParallaxScore() {
        // Same points flattened to z = 0 (a photo), rotated 25° and projected the same way
        val points = mutableListOf<Triple<Double, Double, Double>>()
        val nLat = 15
        val nLon = 15
        for (lat in 0..nLat) {
            val phi = (lat.toDouble() / nLat - 0.5) * PI * 0.8
            for (lon in 0..nLon) {
                val theta = (lon.toDouble() / nLon - 0.5) * PI
                val x = 6.0 * cos(phi) * sin(theta)
                val y = 5.0 * sin(phi)
                points.add(Triple(x, y, 0.0)) // z = 0
            }
        }

        val scale = 4.0

        fun project(pts: List<Triple<Double, Double, Double>>, rotYDeg: Double): Pair<DoubleArray, DoubleArray> {
            val rad = Math.toRadians(rotYDeg)
            val cosR = cos(rad)
            val sinR = sin(rad)
            val pivotZ = -9.0

            val aArr = DoubleArray(pts.size * 2)
            val depthArr = DoubleArray(pts.size)

            for (i in pts.indices) {
                val p = pts[i]
                val x0 = p.first
                val y0 = p.second
                val z0 = p.third

                val zRel = z0 - pivotZ
                val xRot = x0 * cosR + zRel * sinR
                val yRot = y0
                val zRot = -x0 * sinR + zRel * cosR + pivotZ

                val f = 35.0 / (35.0 + zRot)
                val xProj = xRot * f
                val yProj = yRot * f

                aArr[2 * i] = xProj
                aArr[2 * i + 1] = yProj
                depthArr[i] = z0
            }
            return Pair(aArr, depthArr)
        }

        val (frameA, depthA) = project(points, 0.0)
        val (frameB, _) = project(points, 25.0)

        val score = ParallaxLiveness.parallaxScore(frameA, frameB, depthA, scale)
        assertTrue(score < 0.3, "Expected parallax score < 0.3 for flat photo, got $score")
    }

    @Test
    fun testCylinderWrappedLowParallaxScore() {
        // Same flat points wrapped on a vertical cylinder of radius 10 and rotated 25°
        val points = mutableListOf<Triple<Double, Double, Double>>()
        val nLat = 15
        val nLon = 15
        for (lat in 0..nLat) {
            val phi = (lat.toDouble() / nLat - 0.5) * PI * 0.8
            for (lon in 0..nLon) {
                val theta = (lon.toDouble() / nLon - 0.5) * PI
                val y = 5.0 * sin(phi)
                // Wrap on cylinder of radius 10: x = 10 * sin(theta_cyl), z = 10 * cos(theta_cyl) - 10
                val thetaCyl = theta * 0.6 // span angle
                val x = 10.0 * sin(thetaCyl)
                val z = 10.0 * cos(thetaCyl) - 10.0
                points.add(Triple(x, y, z))
            }
        }

        val scale = 4.0

        fun project(pts: List<Triple<Double, Double, Double>>, rotYDeg: Double): Pair<DoubleArray, DoubleArray> {
            val rad = Math.toRadians(rotYDeg)
            val cosR = cos(rad)
            val sinR = sin(rad)
            val pivotZ = -9.0

            val aArr = DoubleArray(pts.size * 2)
            val depthArr = DoubleArray(pts.size)

            for (i in pts.indices) {
                val p = pts[i]
                val x0 = p.first
                val y0 = p.second
                val z0 = p.third

                val zRel = z0 - pivotZ
                val xRot = x0 * cosR + zRel * sinR
                val yRot = y0
                val zRot = -x0 * sinR + zRel * cosR + pivotZ

                val f = 35.0 / (35.0 + zRot)
                val xProj = xRot * f
                val yProj = yRot * f

                aArr[2 * i] = xProj
                aArr[2 * i + 1] = yProj
                depthArr[i] = z0
            }
            return Pair(aArr, depthArr)
        }

        val (frameA, depthA) = project(points, 0.0)
        val (frameB, _) = project(points, 25.0)

        val score = ParallaxLiveness.parallaxScore(frameA, frameB, depthA, scale)
        assertTrue(score < 0.3, "Expected parallax score < 0.3 for cylinder photo, got $score")
    }

    @Test
    fun testEdgeCasesAndInvalidInputs() {
        // Fewer than 8 points (e.g. 6 points = 12 coordinates), or NaN in input, gives 0.0 and does not throw
        val smallA = doubleArrayOf(0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 3.0, 3.0, 4.0, 4.0, 5.0, 5.0)
        val smallB = doubleArrayOf(0.1, 0.1, 1.1, 1.1, 2.1, 2.1, 3.1, 3.1, 4.1, 4.1, 5.1, 5.1)
        val depth6 = doubleArrayOf(0.0, 1.0, 0.0, 1.0, 0.0, 1.0)

        val scoreSmall = ParallaxLiveness.parallaxScore(smallA, smallB, depth6, 2.0)
        assertEquals(0.0, scoreSmall)

        val homSmall = ParallaxLiveness.homography(smallA, smallB)
        assertNull(homSmall)

        // NaN input
        val nanA = doubleArrayOf(0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 3.0, 3.0, 4.0, 4.0, 5.0, 5.0, 6.0, 6.0, Double.NaN, 0.0)
        val nanB = doubleArrayOf(0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 3.0, 3.0, 4.0, 4.0, 5.0, 5.0, 6.0, 6.0, 7.0, 7.0)
        val depth8 = doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)

        val scoreNan = ParallaxLiveness.parallaxScore(nanA, nanB, depth8, 2.0)
        assertEquals(0.0, scoreNan)

        val homNan = ParallaxLiveness.homography(nanA, nanB)
        assertNull(homNan)
    }
}
