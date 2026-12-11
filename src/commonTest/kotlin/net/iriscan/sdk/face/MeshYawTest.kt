package net.iriscan.sdk.face

import net.iriscan.sdk.face.impl.FaceMeshPoints
import net.iriscan.sdk.face.impl.MeshYaw
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The canonical face turned by [yaw], [pitch] and [roll] degrees and projected with a pinhole camera whose focal length
 * is the image width (640 x 480), its centre [depth] canonical units away and [offset] pixels right of the image
 * centre: the projections of biometric-lab's liveness/eval/smoke/mesh_yaw_check.py.
 */
internal fun canonicalView(yaw: Double, pitch: Double = 0.0, roll: Double = 0.0, depth: Double = 50.0, offset: Double = 0.0): FaceMeshPoints {
    val w = 640.0
    val h = 480.0
    val c = MeshYaw.CANONICAL
    val n = c.size / 3
    val mean = DoubleArray(3) { k -> (0 until n).sumOf { c[3 * it + k] } / n }
    // camera coordinates: x right, y down, z forward; the canonical face (y up, nose to +z) turned to face the
    // camera, then yaw about the vertical axis, pitch about x, roll about z
    val y = yaw * PI / 180
    val p = pitch * PI / 180
    val q = roll * PI / 180
    val ry = arrayOf(doubleArrayOf(cos(y), 0.0, sin(y)), doubleArrayOf(0.0, 1.0, 0.0), doubleArrayOf(-sin(y), 0.0, cos(y)))
    val rx = arrayOf(doubleArrayOf(1.0, 0.0, 0.0), doubleArrayOf(0.0, cos(p), -sin(p)), doubleArrayOf(0.0, sin(p), cos(p)))
    val rz = arrayOf(doubleArrayOf(cos(q), -sin(q), 0.0), doubleArrayOf(sin(q), cos(q), 0.0), doubleArrayOf(0.0, 0.0, 1.0))
    val flip = arrayOf(doubleArrayOf(1.0, 0.0, 0.0), doubleArrayOf(0.0, -1.0, 0.0), doubleArrayOf(0.0, 0.0, -1.0))
    fun mul(a: Array<DoubleArray>, b: Array<DoubleArray>) =
        Array(3) { i -> DoubleArray(3) { j -> (0 until 3).sumOf { k -> a[i][k] * b[k][j] } } }
    val r = mul(mul(mul(rz, rx), ry), flip)
    val t = doubleArrayOf(offset * depth / w, 0.0, depth)
    val x = DoubleArray(n)
    val yy = DoubleArray(n)
    for (i in 0 until n) {
        val v = DoubleArray(3) { c[3 * i + it] - mean[it] }
        val pc = DoubleArray(3) { k -> r[k][0] * v[0] + r[k][1] * v[1] + r[k][2] * v[2] + t[k] }
        x[i] = w * pc[0] / pc[2] + w / 2
        yy[i] = w * pc[1] / pc[2] + h / 2
    }
    return FaceMeshPoints(x, yy)
}

class MeshYawTest {

    @Test
    fun theCanonicalFaceIsMediaPipes() {
        assertEquals(468 * 3, MeshYaw.CANONICAL.size)
        // first and last vertex of canonical_face_model.obj (MediaPipe v0.10.18)
        assertEquals(listOf(0.0, -3.406404, 5.979507), MeshYaw.CANONICAL.take(3))
        assertEquals(listOf(4.53, 2.91, 3.339685), MeshYaw.CANONICAL.takeLast(3))
    }

    /**
     * Rows: depth, offset (px), yaw, pitch, roll (degrees) of the projection, then the yaw of `cv2.solvePnP` (the
     * evaluation's quantity) and of the weak-perspective fit with the viewing ray (`wp_ray`), both from
     * mesh_yaw_check.py (OpenCV 5.0.0) on the same projection.
     */
    private val fixture = arrayOf(
        doubleArrayOf(35.0, 0.0, -35.0, 0.0, 0.0, -35.000000, -38.275287),
        doubleArrayOf(35.0, 0.0, -35.0, 15.0, -10.0, -33.644087, -36.552940),
        doubleArrayOf(35.0, 0.0, -35.0, -15.0, 10.0, -33.644087, -37.110187),
        doubleArrayOf(35.0, 0.0, -20.0, 0.0, 0.0, -20.000000, -22.908914),
        doubleArrayOf(35.0, 0.0, -20.0, 15.0, -10.0, -19.290997, -21.796532),
        doubleArrayOf(35.0, 0.0, -20.0, -15.0, 10.0, -19.290997, -22.304842),
        doubleArrayOf(35.0, 0.0, -8.0, 0.0, 0.0, -8.000000, -9.373940),
        doubleArrayOf(35.0, 0.0, -8.0, 15.0, -10.0, -7.725712, -8.907878),
        doubleArrayOf(35.0, 0.0, -8.0, -15.0, 10.0, -7.725712, -9.155339),
        doubleArrayOf(35.0, 0.0, 0.0, 0.0, 0.0, -0.000000, -0.000000),
        doubleArrayOf(35.0, 0.0, 0.0, 15.0, -10.0, -0.000000, -0.017735),
        doubleArrayOf(35.0, 0.0, 0.0, -15.0, 10.0, -0.000000, -0.029041),
        doubleArrayOf(35.0, 0.0, 8.0, 0.0, 0.0, 8.000000, 9.373940),
        doubleArrayOf(35.0, 0.0, 8.0, 15.0, -10.0, 7.725712, 8.872703),
        doubleArrayOf(35.0, 0.0, 8.0, -15.0, 10.0, 7.725712, 9.097931),
        doubleArrayOf(35.0, 0.0, 20.0, 0.0, 0.0, 20.000000, 22.908914),
        doubleArrayOf(35.0, 0.0, 20.0, 15.0, -10.0, 19.290997, 21.762859),
        doubleArrayOf(35.0, 0.0, 20.0, -15.0, 10.0, 19.290997, 22.250883),
        doubleArrayOf(35.0, 0.0, 35.0, 0.0, 0.0, 35.000000, 38.275287),
        doubleArrayOf(35.0, 0.0, 35.0, 15.0, -10.0, 33.644087, 36.522610),
        doubleArrayOf(35.0, 0.0, 35.0, -15.0, 10.0, 33.644087, 37.064076),
        doubleArrayOf(35.0, 80.0, -35.0, 0.0, 0.0, -35.000000, -37.384166),
        doubleArrayOf(35.0, 80.0, -35.0, 15.0, -10.0, -33.644087, -35.312512),
        doubleArrayOf(35.0, 80.0, -35.0, -15.0, 10.0, -33.644087, -35.815491),
        doubleArrayOf(35.0, 80.0, -20.0, 0.0, 0.0, -20.000000, -22.490241),
        doubleArrayOf(35.0, 80.0, -20.0, 15.0, -10.0, -19.290997, -21.104342),
        doubleArrayOf(35.0, 80.0, -20.0, -15.0, 10.0, -19.290997, -21.687708),
        doubleArrayOf(35.0, 80.0, -8.0, 0.0, 0.0, -8.000000, -9.277506),
        doubleArrayOf(35.0, 80.0, -8.0, 15.0, -10.0, -7.725712, -8.577473),
        doubleArrayOf(35.0, 80.0, -8.0, -15.0, 10.0, -7.725712, -8.968034),
        doubleArrayOf(35.0, 80.0, 0.0, 0.0, 0.0, -0.000000, 0.003553),
        doubleArrayOf(35.0, 80.0, 0.0, 15.0, -10.0, 0.000000, 0.180339),
        doubleArrayOf(35.0, 80.0, 0.0, -15.0, 10.0, 0.000000, 0.009450),
        doubleArrayOf(35.0, 80.0, 8.0, 0.0, 0.0, 8.000000, 9.416973),
        doubleArrayOf(35.0, 80.0, 8.0, 15.0, -10.0, 7.725712, 9.053534),
        doubleArrayOf(35.0, 80.0, 8.0, -15.0, 10.0, 7.725712, 9.130558),
        doubleArrayOf(35.0, 80.0, 20.0, 0.0, 0.0, 20.000000, 23.231339),
        doubleArrayOf(35.0, 80.0, 20.0, 15.0, -10.0, 19.290997, 22.116098),
        doubleArrayOf(35.0, 80.0, 20.0, -15.0, 10.0, 19.290997, 22.517038),
        doubleArrayOf(35.0, 80.0, 35.0, 0.0, 0.0, 35.000000, 39.104713),
        doubleArrayOf(35.0, 80.0, 35.0, 15.0, -10.0, 33.644087, 37.262553),
        doubleArrayOf(35.0, 80.0, 35.0, -15.0, 10.0, 33.644087, 37.828637),
        doubleArrayOf(35.0, 160.0, -35.0, 0.0, 0.0, -35.000000, -36.504296),
        doubleArrayOf(35.0, 160.0, -35.0, 15.0, -10.0, -33.644087, -34.052172),
        doubleArrayOf(35.0, 160.0, -35.0, -15.0, 10.0, -33.644087, -34.446091),
        doubleArrayOf(35.0, 160.0, -20.0, 0.0, 0.0, -20.000000, -22.016021),
        doubleArrayOf(35.0, 160.0, -20.0, 15.0, -10.0, -19.290997, -20.371584),
        doubleArrayOf(35.0, 160.0, -20.0, -15.0, 10.0, -19.290997, -20.988590),
        doubleArrayOf(35.0, 160.0, -8.0, 0.0, 0.0, -8.000000, -9.138953),
        doubleArrayOf(35.0, 160.0, -8.0, 15.0, -10.0, -7.725712, -8.222819),
        doubleArrayOf(35.0, 160.0, -8.0, -15.0, 10.0, -7.725712, -8.731007),
        doubleArrayOf(35.0, 160.0, 0.0, 0.0, 0.0, -0.000000, 0.006792),
        doubleArrayOf(35.0, 160.0, 0.0, 15.0, -10.0, 0.000000, 0.369122),
        doubleArrayOf(35.0, 160.0, 0.0, -15.0, 10.0, -0.000000, 0.048408),
        doubleArrayOf(35.0, 160.0, 8.0, 0.0, 0.0, 8.000000, 9.404618),
        doubleArrayOf(35.0, 160.0, 8.0, 15.0, -10.0, 7.725712, 9.182364),
        doubleArrayOf(35.0, 160.0, 8.0, -15.0, 10.0, 7.725712, 9.103711),
        doubleArrayOf(35.0, 160.0, 20.0, 0.0, 0.0, 20.000000, 23.432259),
        doubleArrayOf(35.0, 160.0, 20.0, 15.0, -10.0, 19.290997, 22.365751),
        doubleArrayOf(35.0, 160.0, 20.0, -15.0, 10.0, 19.290997, 22.651896),
        doubleArrayOf(35.0, 160.0, 35.0, 0.0, 0.0, 35.000000, 39.808221),
        doubleArrayOf(35.0, 160.0, 35.0, 15.0, -10.0, 33.644087, 37.898103),
        doubleArrayOf(35.0, 160.0, 35.0, -15.0, 10.0, 33.644087, 38.451425),
        doubleArrayOf(50.0, 0.0, -35.0, 0.0, 0.0, -35.000000, -37.368149),
        doubleArrayOf(50.0, 0.0, -35.0, 15.0, -10.0, -33.644087, -35.737284),
        doubleArrayOf(50.0, 0.0, -35.0, -15.0, 10.0, -33.644087, -36.141684),
        doubleArrayOf(50.0, 0.0, -20.0, 0.0, 0.0, -20.000000, -22.102349),
        doubleArrayOf(50.0, 0.0, -20.0, 15.0, -10.0, -19.290997, -21.098629),
        doubleArrayOf(50.0, 0.0, -20.0, -15.0, 10.0, -19.290997, -21.457686),
        doubleArrayOf(50.0, 0.0, -8.0, 0.0, 0.0, -8.000000, -8.990557),
        doubleArrayOf(50.0, 0.0, -8.0, 15.0, -10.0, -7.725712, -8.575740),
        doubleArrayOf(50.0, 0.0, -8.0, -15.0, 10.0, -7.725712, -8.746944),
        doubleArrayOf(50.0, 0.0, 0.0, 0.0, 0.0, 0.000000, -0.000000),
        doubleArrayOf(50.0, 0.0, 0.0, 15.0, -10.0, 0.000000, -0.008713),
        doubleArrayOf(50.0, 0.0, 0.0, -15.0, 10.0, -0.000000, -0.014205),
        doubleArrayOf(50.0, 0.0, 8.0, 0.0, 0.0, 8.000000, 8.990557),
        doubleArrayOf(50.0, 0.0, 8.0, 15.0, -10.0, 7.725712, 8.558490),
        doubleArrayOf(50.0, 0.0, 8.0, -15.0, 10.0, 7.725712, 8.718872),
        doubleArrayOf(50.0, 0.0, 20.0, 0.0, 0.0, 20.000000, 22.102349),
        doubleArrayOf(50.0, 0.0, 20.0, 15.0, -10.0, 19.290997, 21.082269),
        doubleArrayOf(50.0, 0.0, 20.0, -15.0, 10.0, 19.290997, 21.431340),
        doubleArrayOf(50.0, 0.0, 35.0, 0.0, 0.0, 35.000000, 37.368149),
        doubleArrayOf(50.0, 0.0, 35.0, 15.0, -10.0, 33.644087, 35.722874),
        doubleArrayOf(50.0, 0.0, 35.0, -15.0, 10.0, 33.644087, 36.119231),
        doubleArrayOf(50.0, 80.0, -35.0, 0.0, 0.0, -35.000000, -36.716602),
        doubleArrayOf(50.0, 80.0, -35.0, 15.0, -10.0, -33.644087, -34.700884),
        doubleArrayOf(50.0, 80.0, -35.0, -15.0, 10.0, -33.644087, -35.067282),
        doubleArrayOf(50.0, 80.0, -20.0, 0.0, 0.0, -20.000000, -21.796579),
        doubleArrayOf(50.0, 80.0, -20.0, 15.0, -10.0, -19.290997, -20.521008),
        doubleArrayOf(50.0, 80.0, -20.0, -15.0, 10.0, -19.290997, -20.936326),
        doubleArrayOf(50.0, 80.0, -8.0, 0.0, 0.0, -8.000000, -8.916317),
        doubleArrayOf(50.0, 80.0, -8.0, 15.0, -10.0, -7.725712, -8.289293),
        doubleArrayOf(50.0, 80.0, -8.0, -15.0, 10.0, -7.725712, -8.563447),
        doubleArrayOf(50.0, 80.0, 0.0, 0.0, 0.0, -0.000000, 0.008179),
        doubleArrayOf(50.0, 80.0, 0.0, 15.0, -10.0, 0.000000, 0.167917),
        doubleArrayOf(50.0, 80.0, 0.0, -15.0, 10.0, 0.000000, 0.048571),
        doubleArrayOf(50.0, 80.0, 8.0, 0.0, 0.0, 8.000000, 9.026407),
        doubleArrayOf(50.0, 80.0, 8.0, 15.0, -10.0, 7.725712, 8.710735),
        doubleArrayOf(50.0, 80.0, 8.0, -15.0, 10.0, 7.725712, 8.764809),
        doubleArrayOf(50.0, 80.0, 20.0, 0.0, 0.0, 20.000000, 22.337427),
        doubleArrayOf(50.0, 80.0, 20.0, 15.0, -10.0, 19.290997, 21.345748),
        doubleArrayOf(50.0, 80.0, 20.0, -15.0, 10.0, 19.290997, 21.629772),
        doubleArrayOf(50.0, 80.0, 35.0, 0.0, 0.0, 35.000000, 37.972989),
        doubleArrayOf(50.0, 80.0, 35.0, 15.0, -10.0, 33.644087, 36.262422),
        doubleArrayOf(50.0, 80.0, 35.0, -15.0, 10.0, 33.644087, 36.673994),
        doubleArrayOf(50.0, 160.0, -35.0, 0.0, 0.0, -35.000000, -36.073261),
        doubleArrayOf(50.0, 160.0, -35.0, 15.0, -10.0, -33.644087, -33.626471),
        doubleArrayOf(50.0, 160.0, -35.0, -15.0, 10.0, -33.644087, -33.913569),
        doubleArrayOf(50.0, 160.0, -20.0, 0.0, 0.0, -20.000000, -21.449925),
        doubleArrayOf(50.0, 160.0, -20.0, 15.0, -10.0, -19.290997, -19.906834),
        doubleArrayOf(50.0, 160.0, -20.0, -15.0, 10.0, -19.290997, -20.348355),
        doubleArrayOf(50.0, 160.0, -8.0, 0.0, 0.0, -8.000000, -8.812132),
        doubleArrayOf(50.0, 160.0, -8.0, 15.0, -10.0, -7.725712, -7.984013),
        doubleArrayOf(50.0, 160.0, -8.0, -15.0, 10.0, -7.725712, -8.343315),
        doubleArrayOf(50.0, 160.0, 0.0, 0.0, 0.0, 0.000000, 0.015636),
        doubleArrayOf(50.0, 160.0, 0.0, 15.0, -10.0, -0.000000, 0.337433),
        doubleArrayOf(50.0, 160.0, 0.0, -15.0, 10.0, 0.000000, 0.111062),
        doubleArrayOf(50.0, 160.0, 8.0, 0.0, 0.0, 8.000000, 9.022112),
        doubleArrayOf(50.0, 160.0, 8.0, 15.0, -10.0, 7.725712, 8.824408),
        doubleArrayOf(50.0, 160.0, 8.0, -15.0, 10.0, 7.725712, 8.767252),
        doubleArrayOf(50.0, 160.0, 20.0, 0.0, 0.0, 20.000000, 22.483629),
        doubleArrayOf(50.0, 160.0, 20.0, 15.0, -10.0, 19.290997, 21.532714),
        doubleArrayOf(50.0, 160.0, 20.0, -15.0, 10.0, 19.290997, 21.732261),
        doubleArrayOf(50.0, 160.0, 35.0, 0.0, 0.0, 35.000000, 38.483185),
        doubleArrayOf(50.0, 160.0, 35.0, 15.0, -10.0, 33.644087, 36.723978),
        doubleArrayOf(50.0, 160.0, 35.0, -15.0, 10.0, 33.644087, 37.122428),
        doubleArrayOf(80.0, 0.0, -35.0, 0.0, 0.0, -35.000000, -36.526924),
        doubleArrayOf(80.0, 0.0, -35.0, 15.0, -10.0, -33.644087, -34.988676),
        doubleArrayOf(80.0, 0.0, -35.0, -15.0, 10.0, -33.644087, -35.249560),
        doubleArrayOf(80.0, 0.0, -20.0, 0.0, 0.0, -20.000000, -21.354527),
        doubleArrayOf(80.0, 0.0, -20.0, 15.0, -10.0, -19.290997, -20.454396),
        doubleArrayOf(80.0, 0.0, -20.0, -15.0, 10.0, -19.290997, -20.680352),
        doubleArrayOf(80.0, 0.0, -8.0, 0.0, 0.0, -8.000000, -8.636732),
        doubleArrayOf(80.0, 0.0, -8.0, 15.0, -10.0, -7.725712, -8.271133),
        doubleArrayOf(80.0, 0.0, -8.0, -15.0, 10.0, -7.725712, -8.376867),
        doubleArrayOf(80.0, 0.0, 0.0, 0.0, 0.0, 0.000000, -0.000000),
        doubleArrayOf(80.0, 0.0, 0.0, 15.0, -10.0, 0.000000, -0.003414),
        doubleArrayOf(80.0, 0.0, 0.0, -15.0, 10.0, 0.000000, -0.005544),
        doubleArrayOf(80.0, 0.0, 8.0, 0.0, 0.0, 8.000000, 8.636732),
        doubleArrayOf(80.0, 0.0, 8.0, 15.0, -10.0, 7.725712, 8.264385),
        doubleArrayOf(80.0, 0.0, 8.0, -15.0, 10.0, 7.725712, 8.365914),
        doubleArrayOf(80.0, 0.0, 20.0, 0.0, 0.0, 20.000000, 21.354527),
        doubleArrayOf(80.0, 0.0, 20.0, 15.0, -10.0, 19.290997, 20.448049),
        doubleArrayOf(80.0, 0.0, 20.0, -15.0, 10.0, 19.290997, 20.670085),
        doubleArrayOf(80.0, 0.0, 35.0, 0.0, 0.0, 35.000000, 36.526924),
        doubleArrayOf(80.0, 0.0, 35.0, 15.0, -10.0, 33.644087, 34.983197),
        doubleArrayOf(80.0, 0.0, 35.0, -15.0, 10.0, 33.644087, 35.240828),
        doubleArrayOf(80.0, 80.0, -35.0, 0.0, 0.0, -35.000000, -36.102602),
        doubleArrayOf(80.0, 80.0, -35.0, 15.0, -10.0, -33.644087, -34.145535),
        doubleArrayOf(80.0, 80.0, -35.0, -15.0, 10.0, -33.644087, -34.382809),
        doubleArrayOf(80.0, 80.0, -20.0, 0.0, 0.0, -20.000000, -21.155818),
        doubleArrayOf(80.0, 80.0, -20.0, 15.0, -10.0, -19.290997, -19.985208),
        doubleArrayOf(80.0, 80.0, -20.0, -15.0, 10.0, -19.290997, -20.248588),
        doubleArrayOf(80.0, 80.0, -8.0, 0.0, 0.0, -8.000000, -8.586451),
        doubleArrayOf(80.0, 80.0, -8.0, 15.0, -10.0, -7.725712, -8.027639),
        doubleArrayOf(80.0, 80.0, -8.0, -15.0, 10.0, -7.725712, -8.199348),
        doubleArrayOf(80.0, 80.0, 0.0, 0.0, 0.0, -0.000000, 0.008313),
        doubleArrayOf(80.0, 80.0, 0.0, 15.0, -10.0, 0.000000, 0.150834),
        doubleArrayOf(80.0, 80.0, 0.0, -15.0, 10.0, -0.000000, 0.076291),
        doubleArrayOf(80.0, 80.0, 8.0, 0.0, 0.0, 8.000000, 8.662349),
        doubleArrayOf(80.0, 80.0, 8.0, 15.0, -10.0, 7.725712, 8.387864),
        doubleArrayOf(80.0, 80.0, 8.0, -15.0, 10.0, 7.725712, 8.421445),
        doubleArrayOf(80.0, 80.0, 20.0, 0.0, 0.0, 20.000000, 21.506898),
        doubleArrayOf(80.0, 80.0, 20.0, 15.0, -10.0, 19.290997, 20.626695),
        doubleArrayOf(80.0, 80.0, 20.0, -15.0, 10.0, 19.290997, 20.805611),
        doubleArrayOf(80.0, 80.0, 35.0, 0.0, 0.0, 35.000000, 36.919648),
        doubleArrayOf(80.0, 80.0, 35.0, 15.0, -10.0, 33.644087, 35.333668),
        doubleArrayOf(80.0, 80.0, 35.0, -15.0, 10.0, 33.644087, 35.599392),
        doubleArrayOf(80.0, 160.0, -35.0, 0.0, 0.0, -35.000000, -35.683497),
        doubleArrayOf(80.0, 160.0, -35.0, 15.0, -10.0, -33.644087, -33.246711),
        doubleArrayOf(80.0, 160.0, -35.0, -15.0, 10.0, -33.644087, -33.432716),
        doubleArrayOf(80.0, 160.0, -20.0, 0.0, 0.0, -20.000000, -20.930218),
        doubleArrayOf(80.0, 160.0, -20.0, 15.0, -10.0, -19.290997, -19.483381),
        doubleArrayOf(80.0, 160.0, -20.0, -15.0, 10.0, -19.290997, -19.764759),
        doubleArrayOf(80.0, 160.0, -8.0, 0.0, 0.0, -8.000000, -8.517110),
        doubleArrayOf(80.0, 160.0, -8.0, 15.0, -10.0, -7.725712, -7.770147),
        doubleArrayOf(80.0, 160.0, -8.0, -15.0, 10.0, -7.725712, -7.996713),
        doubleArrayOf(80.0, 160.0, 0.0, 0.0, 0.0, 0.000000, 0.015892),
        doubleArrayOf(80.0, 160.0, 0.0, 15.0, -10.0, 0.000000, 0.300268),
        doubleArrayOf(80.0, 160.0, 0.0, -15.0, 10.0, -0.000000, 0.157589),
        doubleArrayOf(80.0, 160.0, 8.0, 0.0, 0.0, 8.000000, 8.662013),
        doubleArrayOf(80.0, 160.0, 8.0, 15.0, -10.0, 7.725712, 8.485461),
        doubleArrayOf(80.0, 160.0, 8.0, -15.0, 10.0, 7.725712, 8.448210),
        doubleArrayOf(80.0, 160.0, 20.0, 0.0, 0.0, 20.000000, 21.601293),
        doubleArrayOf(80.0, 160.0, 20.0, 15.0, -10.0, 19.290997, 20.754631),
        doubleArrayOf(80.0, 160.0, 20.0, -15.0, 10.0, 19.290997, 20.878299),
        doubleArrayOf(80.0, 160.0, 35.0, 0.0, 0.0, 35.000000, 37.248953),
        doubleArrayOf(80.0, 160.0, 35.0, 15.0, -10.0, 33.644087, 35.632116),
        doubleArrayOf(80.0, 160.0, 35.0, -15.0, 10.0, 33.644087, 35.886927),
    )

    @Test
    fun theYawIsTheWeakPerspectiveFitOfTheLab() {
        for (row in fixture) {
            val m = canonicalView(row[2], row[3], row[4], row[0], row[1])
            val yaw = MeshYaw.degrees(m, 640)
            assertTrue(abs(yaw - row[6]) <= 0.01, "row ${row.toList()}: $yaw")
        }
    }

    @Test
    fun theYawIsCloseToSolvePnPs() {
        for (row in fixture) {
            val m = canonicalView(row[2], row[3], row[4], row[0], row[1])
            val yaw = MeshYaw.degrees(m, 640)
            val tolerance = if (abs(row[5]) <= 8.0) 2.0 else 6.0
            assertTrue(abs(yaw - row[5]) <= tolerance, "row ${row.toList()}: $yaw against solvePnP ${row[5]}")
        }
    }

    @Test
    fun theYawDoesNotDependOnTheFaceSizeOrPosition() {
        val m = canonicalView(10.0, depth = 50.0)
        val mx = m.x.average()
        val my = m.y.average()
        // twice the size about its own centre, and lower in the image: the same yaw
        val scaled = FaceMeshPoints(DoubleArray(468) { 2 * (m.x[it] - mx) + mx }, DoubleArray(468) { 2 * (m.y[it] - my) + my + 7 })
        assertEquals(MeshYaw.degrees(m, 640), MeshYaw.degrees(scaled, 640), 1e-9)
        // the same points in an image twice as wide are left of its centre: the viewing ray adds its angle
        assertTrue(MeshYaw.degrees(m, 1280) < MeshYaw.degrees(m, 640) - 10)
    }
}
