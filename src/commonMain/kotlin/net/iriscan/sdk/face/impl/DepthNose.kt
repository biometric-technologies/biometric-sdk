package net.iriscan.sdk.face.impl

import net.iriscan.sdk.face.DepthFrame
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Does the depth camera see a nose? The measurement for one frame with a depth map and the face mesh of the colour
 * frame it belongs to.
 *
 * Paper bends without stretching, so a printed photo, however it is bent, folded or rolled, is a developable surface:
 * along some direction across the face its distance from the camera is one smooth curve, and along the rulings it
 * changes only linearly. A face is not: the nose stands out of any such surface through the cheeks, forehead and
 * temples. So the face's depth is fitted, away from the nose, by everything a bent sheet can do: for rulings in every
 * direction (steps of 2 degrees), a quintic across the rulings plus the linear terms along them that tilt and
 * perspective add (as `developable_residual` in biometric-lab's evaluation), and a crease through the nose tip (|a|), so
 * that a print folded along the line of the nose is a sheet too. The nose tip's distance in front of that fit is the
 * measure. Depth more than 12 cm behind the nose tip (the background beside a turned face) is left out.
 *
 * On the synthetic depth maps of `DepthNoseTest` (1 mm noise) a face gives 12.6 to 15.7 mm turned up to 25 degrees, and
 * flat, tilted, bent (6 and 9 cm, any axis), rolled, folded (through the nose or beside it, vertically or
 * horizontally) prints give at most 1 mm. A face turned 35 degrees gives about 0, as the crease then fits the nose's
 * edge: measure on the straight frame. A paper mask with a raised nose, or a 3D mask, is not a sheet and is not stopped
 * by this. Synthetic tests only; the threshold is set from real captures with the phones it runs on.
 */
internal object DepthNose {
    class Measurement(
        /** How far the nose tip is in front of the fitted sheet, in millimetres; about 0 for any print or screen. */
        val noseMm: Double,
        /** The inner eye corners' distance behind the fitted sheet, in millimetres (mean of both), or NaN. */
        val eyeCornersMm: Double,
        /** RMS of the depth left after the sheet fit on the points it was fitted to, in millimetres. */
        val sheetResidualMm: Double,
        /** Mesh points with a depth that the fit used. */
        val points: Int,
    )

    private const val NOSE_TIP = 4

    /** Depth farther than this behind the nose tip (mm) is background, not face. */
    private const val BEHIND_MM = 120.0
    private const val EYE_INNER_RIGHT = 133
    private const val EYE_INNER_LEFT = 362

    /** Fewer fitted points than this give no measurement. */
    const val MIN_POINTS = 60

    /** Depth outside this range (metres) is not a face held in front of a phone. */
    private const val NEAR = 0.1f
    private const val FAR = 1.5f

    /**
     * The rigid points the sheet is fitted to: [HeadTurnParallax.RIGID_POINTS] more than 3.5 cm (canonical face units)
     * from the canonical nose tip, so the nose itself does not pull the fit.
     */
    val SHEET_POINTS: IntArray = HeadTurnParallax.RIGID_POINTS.filter { i ->
        val c = MeshYaw.CANONICAL
        val dx = c[3 * i] - c[3 * NOSE_TIP]
        val dy = c[3 * i + 1] - c[3 * NOSE_TIP + 1]
        val dz = c[3 * i + 2] - c[3 * NOSE_TIP + 2]
        sqrt(dx * dx + dy * dy + dz * dz) > 3.5
    }.toIntArray()

    /**
     * The measurement for the face mesh [mesh] (468 points in pixels of a colour frame [colourWidth] x [colourHeight])
     * and the depth map registered to that frame; null when the nose tip or too few points have a depth.
     */
    fun measure(depth: DepthFrame, mesh: FaceMeshPoints, colourWidth: Int, colourHeight: Int): Measurement? {
        val sx = depth.width.toDouble() / colourWidth
        val sy = depth.height.toDouble() / colourHeight
        val e = HeadTurnParallax.eyeDistance(mesh)
        if (!(e > 0)) return null
        val radius = max(1, (0.04 * e * sx).roundToInt())
        fun sample(i: Int): Double = medianDepthMm(depth, mesh.x[i] * sx, mesh.y[i] * sy, radius)

        val nose = sample(NOSE_TIP)
        if (nose.isNaN()) return null
        // positions relative to the nose tip, so that the crease term runs through it
        val cx = mesh.x[NOSE_TIP]
        val cy = mesh.y[NOSE_TIP]
        val u = ArrayList<Double>()
        val v = ArrayList<Double>()
        val z = ArrayList<Double>()
        for (i in SHEET_POINTS) {
            val d = sample(i)
            if (d.isNaN() || d > nose + BEHIND_MM) continue
            u += (mesh.x[i] - cx) / e
            v += (mesh.y[i] - cy) / e
            z += d
        }
        if (z.size < MIN_POINTS) return null
        val fit = bestSheet(u.toDoubleArray(), v.toDoubleArray(), z.toDoubleArray()) ?: return null
        fun ahead(i: Int, d: Double) = fit.at((mesh.x[i] - cx) / e, (mesh.y[i] - cy) / e) - d
        val corners = listOf(EYE_INNER_RIGHT, EYE_INNER_LEFT).mapNotNull { i ->
            sample(i).takeUnless { it.isNaN() }?.let { -ahead(i, it) }
        }
        return Measurement(
            noseMm = ahead(NOSE_TIP, nose),
            eyeCornersMm = if (corners.isEmpty()) Double.NaN else corners.average(),
            sheetResidualMm = fit.rms,
            points = z.size,
        )
    }

    /** The median depth in millimetres of the valid pixels within [radius] of (x, y), or NaN if there are none. */
    private fun medianDepthMm(depth: DepthFrame, x: Double, y: Double, radius: Int): Double {
        val x0 = x.roundToInt()
        val y0 = y.roundToInt()
        val values = ArrayList<Float>((2 * radius + 1) * (2 * radius + 1))
        for (yy in y0 - radius..y0 + radius) for (xx in x0 - radius..x0 + radius) {
            val d = depth.at(xx, yy)
            if (!d.isNaN() && d in NEAR..FAR) values += d
        }
        if (values.isEmpty()) return Double.NaN
        values.sort()
        val n = values.size
        val m = if (n % 2 == 1) values[n / 2].toDouble() else (values[n / 2 - 1].toDouble() + values[n / 2]) / 2.0
        return m * 1000.0
    }

    /** A fitted sheet: depth as a function of the centred, eye-distance-scaled position. */
    class Sheet(private val angle: Double, private val coef: DoubleArray, val rms: Double) {
        fun at(u: Double, v: Double): Double {
            val terms = DoubleArray(TERMS)
            terms(u * cos(angle) + v * sin(angle), -u * sin(angle) + v * cos(angle), terms)
            var s = 0.0
            for (k in 0 until TERMS) s += coef[k] * terms[k]
            return s
        }
    }

    private const val TERMS = 10

    /** 1, a, a^2 ... a^5 across the rulings, then t, t a, t a^2 along them, and the crease |a|. */
    private fun terms(a: Double, t: Double, out: DoubleArray) {
        var p = 1.0
        for (k in 0..5) {
            out[k] = p
            p *= a
        }
        out[6] = t
        out[7] = t * a
        out[8] = t * a * a
        out[9] = abs(a)
    }

    /** The developable fit with the smallest RMS over ruling angles from -90 to 88 degrees in steps of 2. */
    fun bestSheet(u: DoubleArray, v: DoubleArray, z: DoubleArray): Sheet? {
        var best: Sheet? = null
        for (deg in -90..88 step 2) {
            val angle = deg * PI / 180.0
            val ca = cos(angle)
            val sa = sin(angle)
            val ata = Array(TERMS) { DoubleArray(TERMS) }
            val atb = DoubleArray(TERMS)
            val row = DoubleArray(TERMS)
            for (i in z.indices) {
                terms(u[i] * ca + v[i] * sa, -u[i] * sa + v[i] * ca, row)
                for (j in 0 until TERMS) {
                    atb[j] += row[j] * z[i]
                    for (k in 0 until TERMS) ata[j][k] += row[j] * row[k]
                }
            }
            val coef = solve(ata, atb) ?: continue
            var ss = 0.0
            for (i in z.indices) {
                terms(u[i] * ca + v[i] * sa, -u[i] * sa + v[i] * ca, row)
                var s = 0.0
                for (k in 0 until TERMS) s += coef[k] * row[k]
                ss += (z[i] - s) * (z[i] - s)
            }
            val rms = sqrt(ss / z.size)
            if (best == null || rms < best.rms) best = Sheet(angle, coef, rms)
        }
        return best
    }

    /** Gaussian elimination with partial pivoting; null for a singular system. */
    private fun solve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = b.size
        val m = Array(n) { a[it].copyOf() }
        val x = b.copyOf()
        for (c in 0 until n) {
            var p = c
            for (r in c + 1 until n) if (abs(m[r][c]) > abs(m[p][c])) p = r
            if (abs(m[p][c]) < 1e-12) return null
            val tr = m[c]; m[c] = m[p]; m[p] = tr
            val tx = x[c]; x[c] = x[p]; x[p] = tx
            for (r in c + 1 until n) {
                val f = m[r][c] / m[c][c]
                if (f == 0.0) continue
                for (k in c until n) m[r][k] -= f * m[c][k]
                x[r] -= f * x[c]
            }
        }
        for (c in n - 1 downTo 0) {
            var s = x[c]
            for (k in c + 1 until n) s -= m[c][k] * x[k]
            x[c] = s / m[c][c]
        }
        return x
    }
}
