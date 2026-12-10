package net.iriscan.sdk.face

import net.iriscan.sdk.face.impl.FaceMeshPoints
import net.iriscan.sdk.face.impl.HeadTurnParallax
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HeadTurnParallaxTest {
    private val frames = List(2) { GreyImage(1, 1, FloatArray(1)) }

    /** 468 points of a surface z = depth(x, y) seen straight and turned by [yawDegrees], in pixels. */
    private fun views(
        depth: (Double, Double) -> Double,
        yawDegrees: Double,
        noise: Double = 0.0,
        seed: Int = 1,
    ): Pair<FaceMeshPoints, FaceMeshPoints> {
        val r = Random(seed)
        val px = DoubleArray(468) { r.nextDouble(-60.0, 60.0) }
        val py = DoubleArray(468) { r.nextDouble(-70.0, 70.0) }
        // the eye corners the face size is measured by, 90 apart
        px[33] = -45.0; py[33] = -20.0
        px[263] = 45.0; py[263] = -20.0
        fun project(yaw: Double): FaceMeshPoints {
            val c = cos(yaw)
            val s = sin(yaw)
            val x = DoubleArray(468)
            val y = DoubleArray(468)
            for (i in 0 until 468) {
                val z = depth(px[i], py[i])
                val rx = c * px[i] + s * z
                val rz = -s * px[i] + c * z + 500.0
                x[i] = 320.0 + 800.0 * rx / rz + noise * r.nextDouble(-1.0, 1.0)
                y[i] = 240.0 + 800.0 * py[i] / rz + noise * r.nextDouble(-1.0, 1.0)
            }
            return FaceMeshPoints(x, y)
        }
        return project(0.0) to project(yawDegrees * kotlin.math.PI / 180)
    }

    private val head = { x: Double, y: Double -> -30.0 * exp(-(x * x + y * y) / (2 * 20.0 * 20.0)) + 0.004 * (x * x + y * y) }
    private val flat = { _: Double, _: Double -> 0.0 }

    /** A follower that finds every point exactly where it went, or keeps only the first [keep] points. */
    private fun exact(end: FaceMeshPoints, keep: Int = 252) = {
        object : HeadTurnParallax.Follower {
            var n = 0
            override fun begin(first: GreyImage, x: DoubleArray, y: DoubleArray, eyeDistance: Double) {
                n = x.size
            }

            override fun next(frame: GreyImage) {}

            override fun result(): PointTracker.Result {
                val idx = HeadTurnParallax.RIGID_POINTS
                return PointTracker.Result(
                    DoubleArray(n) { end.x[idx[it]] }, DoubleArray(n) { end.y[idx[it]] }, BooleanArray(n) { it < keep },
                )
            }
        }
    }

    @Test
    fun rigidPointsAreTheEvaluationsSet() {
        val p = HeadTurnParallax.RIGID_POINTS
        assertEquals(252, p.size)
        assertEquals(p.toList(), p.toList().distinct().sorted())
        assertTrue(p.all { it in 0 until 468 })
        // eye corners and the nose tip: eyes move with blinks, the nose tip is the point that stands out most
        assertFalse(33 in p || 263 in p || 133 in p || 362 in p)
        assertTrue(1 in p && 4 in p)
    }

    @Test
    fun aHeadPassesAndAFlatSurfaceDoesNot() {
        val (a, b) = views(head, 20.0, noise = 0.3)
        val live = HeadTurnParallax(threshold = -9.0, follower = exact(b)).measure(frames, a, b)
        val (c, d) = views(flat, 20.0, noise = 0.3)
        val photo = HeadTurnParallax(threshold = -9.0, follower = exact(d)).measure(frames, c, d)
        assertTrue(live.score > photo.score + 2, "head ${live.score}, flat ${photo.score}")
        assertTrue(live.live, "head ${live.score}")
        assertFalse(photo.live, "flat ${photo.score}")
        assertEquals(252, live.followedPoints)
    }

    @Test
    fun withoutEnoughFollowedPointsThereIsNoScore() {
        val (a, b) = views(head, 20.0)
        val m = HeadTurnParallax(threshold = -100.0, follower = exact(b, keep = 39)).measure(frames, a, b)
        assertTrue(m.score.isNaN())
        assertEquals(null, m.flowResidual)
        assertEquals(39, m.followedPoints)
        assertFalse(m.live)
    }

    @Test
    fun theFaceSizeIsTheDistanceBetweenTheOuterEyeCorners() {
        val (a, _) = views(flat, 0.0)
        assertEquals(800.0 * 90 / 500, HeadTurnParallax.eyeDistance(a), 1e-9)
    }

    @Test
    fun framesFedOneByOneGiveTheSameAsAllAtOnce() {
        val (a, b) = views(head, 20.0, noise = 0.3)
        val p = HeadTurnParallax(threshold = -9.0, follower = exact(b))
        val turn = p.start(frames[0], a)
        turn.add(frames[1])
        assertEquals(2, turn.frames)
        assertEquals(p.measure(frames, a, b).score, turn.finish(b).score)
        val second = p.start(frames[0], a)
        second.add(frames[1])
        val noFace = second.finish(null)
        assertTrue(noFace.score.isNaN())
        assertFalse(noFace.live)
    }

    @Test
    fun aMeshWithoutAllPointsOrASingleFrameIsRejected() {
        val (a, b) = views(head, 20.0)
        val p = HeadTurnParallax(threshold = 0.0, follower = exact(b))
        assertFailsWith<IllegalArgumentException> { p.measure(frames.take(1), a, b) }
        assertFailsWith<IllegalArgumentException> { p.measure(frames, FaceMeshPoints(DoubleArray(10), DoubleArray(10)), b) }
    }
}
