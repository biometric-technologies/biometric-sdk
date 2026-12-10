package net.iriscan.sdk.face

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The liveness threshold was measured in Python with OpenCV (`cv2.findHomography(a, b, 0)` in
 * `planarity` and `bent_residual` of biometric-lab's liveness/eval/semisynthetic.py). These are the values
 * OpenCV 4.11 gives on three point sets defined by a formula, so the test needs no files.
 */
class PlanarityOpenCvTest {

    /** 60 points of a plane, a bump or a bent sheet, seen straight and turned by 25 degrees, with fixed noise. */
    private fun views(kind: String): Array<DoubleArray> {
        val v = Array(4) { DoubleArray(60) }
        val t = 25 * PI / 180
        for (i in 0 until 60) {
            val x = -90.0 + 3 * i
            val y = 80 * sin(0.7 * i)
            val z = when (kind) {
                "bump" -> 50 * exp(-(x * x + y * y) / (2 * 55.0 * 55.0))
                "plane" -> 0.0
                else -> 120 * (cos(x / 120) - 1)
            }
            val bigX = if (kind == "cyl") 120 * sin(x / 120) else x
            v[0][i] = 500 * bigX / (600 - z) + 0.4 * sin(1.3 * i)
            v[1][i] = 500 * y / (600 - z) + 0.4 * cos(1.7 * i)
            val xr = bigX * cos(t) + z * sin(t)
            val zr = -bigX * sin(t) + z * cos(t)
            v[2][i] = 500 * xr / (600 - zr) + 0.4 * sin(2.1 * i + 1)
            v[3][i] = 500 * y / (600 - zr) + 0.4 * cos(0.9 * i + 2)
        }
        return v
    }

    private fun close(expected: Double, actual: Double?, what: String) {
        assertTrue(actual != null && abs(actual / expected - 1) < 1e-4, "$what: OpenCV $expected, here $actual")
    }

    @Test
    fun sameResidualsAsOpenCv() {
        val reference = mapOf(
            "plane" to doubleArrayOf(0.009242549188385938, 0.009184994688745928),
            "bump" to doubleArrayOf(0.06673631148760543, 0.021099656584256183),
            "cyl" to doubleArrayOf(0.04578350962654534, 0.009859429599078668),
        )
        for ((kind, r) in reference) {
            val v = views(kind)
            close(r[0], Planarity.residual(v[0], v[1], v[2], v[3], 60.0), "$kind residual")
            close(r[1], Planarity.bentResidual(v[0], v[1], v[2], v[3], 60.0), "$kind bentResidual")
        }
    }
}
