package net.iriscan.sdk.face

import net.iriscan.sdk.face.impl.ParallaxLiveness
import kotlin.math.PI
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

class ParallaxLivenessTest {

    /** A face-like surface: an ellipsoid cap 12 units wide with a Gaussian bump for the nose. */
    private class Point(val x: Double, val y: Double, val z: Double)

    private val face: List<Point> = buildList {
        for (lat in 0..15) {
            val phi = (lat / 15.0 - 0.5) * PI * 0.8
            for (lon in 0..15) {
                val theta = (lon / 15.0 - 0.5) * PI
                val nose = 3.0 * exp(-(theta * theta + phi * phi) * 4.0)
                add(Point(6.0 * cos(phi) * sin(theta), 5.0 * sin(phi), 3.0 * cos(phi) * cos(theta) + nose))
            }
        }
    }

    /** What the check compares against in production: the depth of a generic face at each point. */
    private val faceDepth = DoubleArray(face.size) { face[it].z }

    /** The face as a printed photo: the same points on the plane z = 0. */
    private val flatPhoto = face.map { Point(it.x, it.y, 0.0) }

    /** The photo wrapped round a vertical cylinder of radius 10. */
    private val bentPhoto = face.map { Point(10.0 * sin(it.x / 10.0), it.y, 10.0 * cos(it.x / 10.0) - 10.0) }

    /**
     * Turns [points] by [yawDegrees] about a vertical axis 9 units behind them and projects them
     * with a pinhole camera 35 units away; adds Gaussian noise of [noise] units per coordinate.
     */
    private fun frame(points: List<Point>, yawDegrees: Double, noise: Double, random: Random): DoubleArray {
        val r = yawDegrees * PI / 180.0
        val out = DoubleArray(points.size * 2)
        points.forEachIndexed { i, p ->
            val zRel = p.z + 9.0
            val x = p.x * cos(r) + zRel * sin(r)
            val z = -p.x * sin(r) + zRel * cos(r) - 9.0
            val f = 35.0 / (35.0 + z)
            out[2 * i] = x * f + noise * gaussian(random)
            out[2 * i + 1] = p.y * f + noise * gaussian(random)
        }
        return out
    }

    private fun gaussian(random: Random): Double {
        val u = 1.0 - random.nextDouble()
        return sqrt(-2.0 * ln(u)) * cos(2.0 * PI * random.nextDouble())
    }

    private fun score(points: List<Point>, yawDegrees: Double, seed: Int): Double {
        val random = Random(seed)
        val a = frame(points, 0.0, NOISE, random)
        val b = frame(points, yawDegrees, NOISE, random)
        return ParallaxLiveness.parallaxScore(a, b, faceDepth, SCALE)
    }

    @Test
    fun homographyRecoversAKnownMatrix() {
        val n = 20
        val a = DoubleArray(2 * n)
        for (i in 0 until n) {
            a[2 * i] = (i - 10) * 0.5
            a[2 * i + 1] = ((i * 7) % 11 - 5) * 0.5
        }
        val known = doubleArrayOf(1.1, 0.05, 10.0, -0.03, 0.95, -5.0, 0.001, 0.002, 1.0)
        val b = DoubleArray(2 * n)
        for (i in 0 until n) {
            val x = a[2 * i]
            val y = a[2 * i + 1]
            val w = known[6] * x + known[7] * y + known[8]
            b[2 * i] = (known[0] * x + known[1] * y + known[2]) / w
            b[2 * i + 1] = (known[3] * x + known[4] * y + known[5]) / w
        }
        val h = assertNotNull(ParallaxLiveness.homography(a, b))
        for (i in 0..8) assertEquals(known[i], h[i] / h[8], 1e-6)
    }

    @Test
    fun aTurningHeadCorrelatesWithFaceDepth() {
        for (seed in 1..20) {
            val s = score(face, 20.0, seed)
            assertTrue(s > 0.7, "turning head, seed $seed: score $s")
        }
    }

    @Test
    fun aTiltedFlatPhotoDoesNot() {
        for (seed in 1..20) {
            val s = score(flatPhoto, 25.0, seed)
            assertTrue(s < 0.3, "flat photo, seed $seed: score $s")
        }
    }

    @Test
    fun aTiltedBentPhotoDoesNot() {
        for (seed in 1..20) {
            val s = score(bentPhoto, 25.0, seed)
            assertTrue(s < 0.3, "bent photo, seed $seed: score $s")
        }
    }

    @Test
    fun badInputGivesZeroWithoutThrowing() {
        val six = DoubleArray(12) { it.toDouble() }
        assertEquals(0.0, ParallaxLiveness.parallaxScore(six, six, DoubleArray(6), 2.0))
        assertNull(ParallaxLiveness.homography(DoubleArray(6), DoubleArray(6)))

        val a = frame(face, 0.0, 0.0, Random(1))
        val b = frame(face, 20.0, 0.0, Random(1))
        val withNan = a.copyOf().also { it[5] = Double.NaN }
        assertEquals(0.0, ParallaxLiveness.parallaxScore(withNan, b, faceDepth, SCALE))
        assertNull(ParallaxLiveness.homography(withNan, b))
        assertEquals(0.0, ParallaxLiveness.parallaxScore(a, b, faceDepth.copyOf(10), SCALE))
    }

    private companion object {
        /** Distance between the eyes of the test face, roughly. */
        const val SCALE = 4.0

        /** Landmark noise: 0.5 % of [SCALE]. */
        const val NOISE = 0.02
    }
}
