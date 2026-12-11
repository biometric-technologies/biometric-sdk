package net.iriscan.sdk.face

import net.iriscan.sdk.face.impl.DepthNose
import net.iriscan.sdk.face.impl.FaceMeshPoints
import net.iriscan.sdk.face.impl.MeshYaw
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [DepthNose] on synthetic depth maps: MediaPipe's canonical face at life size (canonical units taken as cm) in front
 * of a pinhole camera (640 x 480 colour, focal length 600 px, depth map 320 x 240 registered to it), against a
 * life-size photo of the same face printed flat, tilted, bent on cylinders, folded or rolled on a cone, at 40 cm.
 * The face mesh of an attack is where the photo's face points land in the colour image, as a face mesh model finds
 * them; the depth map is the sheet's. Depth noise 1 mm (Gaussian). These are geometry checks of the method, not
 * a measurement on real captures.
 */
class DepthNoseTest {
    private val w = 640
    private val h = 480
    private val f = 600.0
    private val dw = 320
    private val dh = 240

    private val canon = MeshYaw.CANONICAL
    private val n = canon.size / 3
    private val mean = DoubleArray(3) { k -> (0 until n).sumOf { canon[3 * it + k] } / n }

    /** The canonical face point i in millimetres, centred, camera axes (x right, y down, z away from the camera). */
    private fun facePoint(i: Int): DoubleArray = doubleArrayOf(
        10 * (canon[3 * i] - mean[0]), -10 * (canon[3 * i + 1] - mean[1]), -10 * (canon[3 * i + 2] - mean[2]),
    )

    private class Scene(val mesh: FaceMeshPoints, val depth: DepthFrame)

    /** Splats 3D points (mm, camera axes) into a depth map, nearest wins; the rest is a wall at 1.2 m. */
    private fun render(points: List<DoubleArray>, noise: Double, seed: Int): DepthFrame {
        val z = FloatArray(dw * dh) { Float.POSITIVE_INFINITY }
        val sx = dw.toDouble() / w
        for (p in points) {
            val u = (f * p[0] / p[2] + w / 2.0) * sx
            val v = (f * p[1] / p[2] + h / 2.0) * sx
            val x = u.roundToInt()
            val y = v.roundToInt()
            if (x !in 0 until dw || y !in 0 until dh) continue
            val k = y * dw + x
            z[k] = min(z[k], (p[2] / 1000).toFloat())
        }
        val rnd = Random(seed)
        for (k in z.indices) {
            z[k] = if (z[k].isInfinite()) 1.2f else (z[k] + gauss(rnd) * noise / 1000).toFloat()
        }
        return DepthFrame(dw, dh, z, 0)
    }

    private fun gauss(r: Random): Double {
        val a = max(1e-12, r.nextDouble())
        return sqrt(-2 * ln(a)) * cos(2 * PI * r.nextDouble())
    }

    private fun project(p: DoubleArray) = doubleArrayOf(f * p[0] / p[2] + w / 2.0, f * p[1] / p[2] + h / 2.0)

    /** The face turned by [yawDeg] at [distance] mm: its mesh and a depth map made by densifying the mesh. */
    private fun face(yawDeg: Double, distance: Double = 400.0, seed: Int = 1): Scene {
        val a = yawDeg * PI / 180
        fun place(p: DoubleArray) = doubleArrayOf(p[0] * cos(a) + p[2] * sin(a), p[1], -p[0] * sin(a) + p[2] * cos(a) + distance)
        val pts = (0 until n).map { place(facePoint(it)) }
        // a dense surface: every mesh triangle would need the mesh topology, so densify between near neighbours instead
        val dense = ArrayList<DoubleArray>(pts)
        for (i in pts.indices) for (j in i + 1 until pts.size) {
            val dx = pts[i][0] - pts[j][0]
            val dy = pts[i][1] - pts[j][1]
            val dz = pts[i][2] - pts[j][2]
            val d = sqrt(dx * dx + dy * dy + dz * dz)
            if (d > 14) continue
            val steps = (d / 1.0).toInt() + 1
            for (s in 1 until steps) {
                val t = s.toDouble() / steps
                dense += doubleArrayOf(pts[i][0] - dx * t, pts[i][1] - dy * t, pts[i][2] - dz * t)
            }
        }
        val img = pts.map { project(it) }
        return Scene(FaceMeshPoints(DoubleArray(n) { img[it][0] }, DoubleArray(n) { img[it][1] }), render(dense, 1.0, seed))
    }

    /**
     * A life-size frontal photo of the face on a sheet: [sheet] maps a point (x, y) of the flat photo, in mm from its
     * centre, to camera space (mm).
     */
    private fun print(seed: Int = 2, sheet: (Double, Double) -> DoubleArray): Scene {
        val img = (0 until n).map { val p = facePoint(it); project(sheet(p[0], p[1])) }
        val dense = ArrayList<DoubleArray>()
        var y = -150.0
        while (y <= 150.0) {
            var x = -110.0
            while (x <= 110.0) {
                dense += sheet(x, y)
                x += 0.7
            }
            y += 0.7
        }
        return Scene(FaceMeshPoints(DoubleArray(n) { img[it][0] }, DoubleArray(n) { img[it][1] }), render(dense, 1.0, seed))
    }

    private fun flat(tiltDeg: Double = 0.0) = { x: Double, y: Double ->
        val a = tiltDeg * PI / 180
        doubleArrayOf(x * cos(a), y, 400 + x * sin(a))
    }

    /** Bent around an axis through the photo centre at [axisDeg] from vertical, radius [r] mm, convex to the camera. */
    private fun cylinder(r: Double, axisDeg: Double = 0.0) = { x: Double, y: Double ->
        val a = axisDeg * PI / 180
        val across = x * cos(a) - y * sin(a)
        val along = x * sin(a) + y * cos(a)
        val t = across / r
        val ax = r * sin(t)
        val az = r * (1 - cos(t))
        doubleArrayOf(ax * cos(a) + along * sin(a), -ax * sin(a) + along * cos(a), 400 + az)
    }

    /** Folded along the vertical line through the nose, each half turned back by [deg]: the ridge toward the camera. */
    private fun fold(deg: Double) = { x: Double, y: Double ->
        val a = deg * PI / 180
        doubleArrayOf(x * cos(a), y, 400 + abs(x) * sin(a))
    }

    /** Rolled on a cone whose apex is above the photo (a cylinder whose radius grows from [r0] at the top). */
    private fun cone(r0: Double, growth: Double) = { x: Double, y: Double ->
        val r = r0 + growth * (y + 150)
        val t = x / r
        doubleArrayOf(r * sin(t), y, 400 + r * (1 - cos(t)))
    }

    private fun measure(s: Scene) = assertNotNull(DepthNose.measure(s.depth, s.mesh, w, h))

    /** A sheet turned a quarter turn in its plane: a vertical fold or bend becomes a horizontal one. */
    private fun sideways(sheet: (Double, Double) -> DoubleArray) = { x: Double, y: Double ->
        sheet(y, x).let { doubleArrayOf(it[1], it[0], it[2]) }
    }

    /** A sheet moved [dx] mm across under the photo, so that a fold runs beside the nose. */
    private fun shifted(sheet: (Double, Double) -> DoubleArray, dx: Double) = { x: Double, y: Double ->
        sheet(x - dx, y).let { doubleArrayOf(it[0] + dx, it[1], it[2]) }
    }

    @Test
    fun aFaceHasANose() {
        for (yaw in listOf(0.0, 10.0, -15.0, 25.0)) {
            val m = measure(face(yaw))
            assertTrue(m.noseMm > 10.0, "face at $yaw degrees: nose ${m.noseMm} mm")
            assertTrue(m.points >= DepthNose.MIN_POINTS)
        }
    }

    @Test
    fun noPrintHasANose() {
        val sheets = mapOf(
            "flat" to flat(), "tilted 25" to flat(25.0), "bent r60" to cylinder(60.0), "bent r90" to cylinder(90.0),
            "bent r60, axis 30" to cylinder(60.0, 30.0), "bent r90, axis -20" to cylinder(90.0, -20.0),
            "folded 30" to fold(30.0), "folded 45" to fold(45.0), "folded 30, 2 cm beside the nose" to shifted(fold(30.0), 20.0),
            "folded 30 across" to sideways(fold(30.0)), "bent r60 across" to sideways(cylinder(60.0)),
            "cone" to cone(50.0, 0.3),
        )
        for ((name, sheet) in sheets) {
            val m = measure(print(sheet = sheet))
            assertTrue(abs(m.noseMm) < 3.0, "$name: nose ${m.noseMm} mm")
        }
    }

    @Test
    fun theFaceAndTheTightestPrintAreFarApart() {
        val face = measure(face(0.0)).noseMm
        val print = measure(print(sheet = cylinder(60.0))).noseMm
        assertTrue(face - print > 10.0, "face $face mm, bent print $print mm")
        val folded = measure(print(sheet = fold(45.0))).noseMm
        assertTrue(face - folded > 10.0, "face $face mm, folded print $folded mm")
    }

    @Test
    fun noDepthAtTheNoseGivesNoMeasurement() {
        val s = face(0.0)
        val holes = s.depth.metres.copyOf()
        val sx = dw.toDouble() / w
        val nx = (s.mesh.x[4] * sx).roundToInt()
        val ny = (s.mesh.y[4] * sx).roundToInt()
        for (y in ny - 10..ny + 10) for (x in nx - 10..nx + 10) holes[y * dw + x] = 0f
        assertNull(DepthNose.measure(DepthFrame(dw, dh, holes, 0), s.mesh, w, h))
    }

    @Test
    fun anEmptyDepthMapGivesNoMeasurement() {
        val s = face(0.0)
        assertNull(DepthNose.measure(DepthFrame(dw, dh, FloatArray(dw * dh), 0), s.mesh, w, h))
        assertNull(DepthNose.measure(DepthFrame(dw, dh, FloatArray(dw * dh) { Float.NaN }, 0), s.mesh, w, h))
    }

    @Test
    fun depthFrameReadsOnlyValidDepth() {
        val d = DepthFrame(2, 1, floatArrayOf(0.4f, Float.NaN), 0)
        assertEquals(0.4f, d.at(0, 0))
        assertTrue(d.at(1, 0).isNaN())
        assertTrue(d.at(2, 0).isNaN())
    }
}
