package net.iriscan.sdk.face

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.core.image.ImageColorType
import net.iriscan.sdk.face.impl.FaceMeshPoints
import net.iriscan.sdk.face.impl.HeadTurnParallax
import net.iriscan.sdk.face.impl.HeadTurnSession
import net.iriscan.sdk.face.impl.LightCheck
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class HeadTurnSessionTest {

    /** 468 mesh points of the surface z = depth(x, y) turned by [yawDegrees], in pixels. */
    private fun view(depth: (Double, Double) -> Double, yawDegrees: Double): FaceMeshPoints {
        val r = Random(1)
        val px = DoubleArray(468) { r.nextDouble(-60.0, 60.0) }
        val py = DoubleArray(468) { r.nextDouble(-70.0, 70.0) }
        px[33] = -45.0; py[33] = -20.0
        px[263] = 45.0; py[263] = -20.0
        val c = cos(yawDegrees * kotlin.math.PI / 180)
        val s = sin(yawDegrees * kotlin.math.PI / 180)
        val noise = Random(yawDegrees.toInt() + 7)
        val x = DoubleArray(468)
        val y = DoubleArray(468)
        for (i in 0 until 468) {
            val z = depth(px[i], py[i])
            val rz = -s * px[i] + c * z + 500.0
            x[i] = 320.0 + 800.0 * (c * px[i] + s * z) / rz + noise.nextDouble(-0.3, 0.3)
            y[i] = 240.0 + 800.0 * py[i] / rz + noise.nextDouble(-0.3, 0.3)
        }
        return FaceMeshPoints(x, y)
    }

    private val head = { x: Double, y: Double -> -30.0 * exp(-(x * x + y * y) / (2 * 20.0 * 20.0)) + 0.004 * (x * x + y * y) }
    private val flat = { _: Double, _: Double -> 0.0 }

    /** A frame: its own grey image (only its identity matters) and the mesh the face mesh model would give. */
    private class Frame(val mesh: FaceMeshPoints?) {
        val grey = GreyImage(1, 1, FloatArray(1))
        val image = Image(640, 480, ImageColorType.RGB, IntArray(640 * 480) { 0x806050 })
    }

    /** Follows the points to where the mesh of the current frame has them; remembers where it began. */
    private class MeshFollower(val frames: Map<GreyImage, Frame>) : HeadTurnParallax.Follower {
        var began: GreyImage? = null
        var current: FaceMeshPoints? = null
        var n = 0

        override fun begin(first: GreyImage, x: DoubleArray, y: DoubleArray, eyeDistance: Double) {
            began = first
            current = frames.getValue(first).mesh
            n = x.size
        }

        override fun next(frame: GreyImage) {
            frames.getValue(frame).mesh?.let { current = it }
        }

        override fun result(): PointTracker.Result {
            val m = current!!
            val idx = HeadTurnParallax.RIGID_POINTS
            return PointTracker.Result(DoubleArray(n) { m.x[idx[it]] }, DoubleArray(n) { m.y[idx[it]] }, BooleanArray(n) { true })
        }
    }

    private class Run(steps: List<Int>, frames: List<Frame>, light: LightCheck<Frame>? = null) {
        val byGrey = frames.associateBy { it.grey }
        val followers = mutableListOf<MeshFollower>()
        val session = HeadTurnSession(
            LivenessChallenge(steps, holdFrames = 1),
            HeadTurnParallax(threshold = -9.0, follower = { MeshFollower(byGrey).also { followers += it } }),
            mesh = { it.mesh },
            grey = { it.grey },
            light = light,
        )
        var t = 0L

        fun feed(frame: Frame, direction: Int): HeadTurnSession.State {
            t += 33
            return session.onFrame(frame, direction, t)
        }
    }

    @Test
    fun aHeadTurningLeftThenRightPasses() {
        val f = listOf(Frame(view(head, 0.0)), Frame(view(head, 20.0)), Frame(view(head, 0.0)), Frame(view(head, -20.0)))
        val run = Run(listOf(1, 2), f)
        assertTrue(run.feed(f[0], 0) is HeadTurnSession.State.InProgress)
        assertTrue(run.feed(f[1], 1) is HeadTurnSession.State.InProgress)
        assertTrue(run.feed(f[2], 0) is HeadTurnSession.State.InProgress)
        val end = run.feed(f[3], 2)
        assertTrue(end is HeadTurnSession.State.Passed, "$end")
        assertEquals(2, end.turns.size)
        assertTrue(end.turns.all { it.live })
    }

    @Test
    fun aFlatSurfaceFailsOnTheFirstTurn() {
        val f = listOf(Frame(view(flat, 0.0)), Frame(view(flat, 20.0)))
        val run = Run(listOf(1, 2), f)
        run.feed(f[0], 0)
        val end = run.feed(f[1], 1)
        assertTrue(end is HeadTurnSession.State.Failed, "$end")
        assertEquals(HeadTurnSession.Reason.NOT_A_HEAD, end.reason)
        assertEquals(1, end.turns.size)
        // the session stays failed
        assertSame(end, run.feed(f[0], 0))
    }

    @Test
    fun theTurnIsMeasuredFromTheLastStraightFrame() {
        val f = listOf(Frame(view(head, 0.0)), Frame(view(head, 1.0)), Frame(view(head, 20.0)))
        val run = Run(listOf(1), f)
        run.feed(f[0], 0)
        run.feed(f[1], 0)
        assertTrue(run.feed(f[2], 1) is HeadTurnSession.State.Passed)
        assertSame(f[1].grey, run.followers.last().began)
    }

    @Test
    fun withoutAMeshBeforeTheTurnThereIsNoFace() {
        val f = listOf(Frame(null), Frame(view(head, 20.0)))
        val run = Run(listOf(1), f)
        run.feed(f[0], 0)
        val end = run.feed(f[1], 1)
        assertTrue(end is HeadTurnSession.State.Failed)
        assertEquals(HeadTurnSession.Reason.NO_FACE, end.reason)
    }

    @Test
    fun aStraightFrameWithoutAMeshKeepsTheTurnGoing() {
        val f = listOf(Frame(view(head, 0.0)), Frame(null), Frame(view(head, 20.0)))
        val run = Run(listOf(1), f)
        run.feed(f[0], 0)
        run.feed(f[1], 0)
        assertTrue(run.feed(f[2], 1) is HeadTurnSession.State.Passed)
        assertSame(f[0].grey, run.followers.last().began)
    }

    @Test
    fun upAndDownCountForTheChallengeOnly() {
        val f = listOf(Frame(view(head, 0.0)), Frame(view(flat, 5.0)), Frame(view(head, 0.0)), Frame(view(head, 20.0)))
        val run = Run(listOf(3, 1), f)
        run.feed(f[0], 0)
        run.feed(f[1], 3)
        run.feed(f[2], 0)
        val end = run.feed(f[3], 1)
        assertTrue(end is HeadTurnSession.State.Passed, "$end")
        assertEquals(1, end.turns.size)
    }

    @Test
    fun theChallengeDecidesWrongTurnsAndTimeouts() {
        val f = listOf(Frame(view(head, 0.0)), Frame(view(head, -20.0)))
        val wrong = Run(listOf(1), f)
        wrong.feed(f[0], 0)
        val end = wrong.feed(f[1], 2)
        assertTrue(end is HeadTurnSession.State.Failed)
        assertEquals(HeadTurnSession.Reason.WRONG_TURN, end.reason)

        val slow = Run(listOf(1), f)
        slow.session.onFrame(f[0], 0, 0)
        val late = slow.session.onFrame(f[0], 0, 10_000)
        assertTrue(late is HeadTurnSession.State.Failed)
        assertEquals(HeadTurnSession.Reason.TIMEOUT, late.reason)
    }

    /** A torch sequence on a face that does not change: score 0, so [threshold] decides. */
    private fun light(threshold: Double) = LightCheck<Frame>(
        null, TorchChallenge(listOf(true, false, true, false)), threshold, startTimeoutMillis = 4000,
        mesh = { it.mesh }, image = { it.image },
    )

    @Test
    fun theTurnsStartAfterTheLightSequence() {
        val f = listOf(Frame(view(head, 0.0)), Frame(view(head, 20.0)))
        val run = Run(listOf(1), f, light(threshold = -0.5))
        assertTrue(run.session.inLightPhase)
        // a turn during the light sequence does not count for the challenge
        run.feed(f[0], 0)
        assertTrue(run.feed(f[1], 1) is HeadTurnSession.State.InProgress)
        while (run.session.inLightPhase) run.feed(f[0], 0)
        assertEquals(LivenessChallenge.State.WaitingStraight, run.session.challenge.state)
        run.feed(f[0], 0)
        val end = run.feed(f[1], 1)
        assertTrue(end is HeadTurnSession.State.Passed, "$end")
        assertEquals(0.0, end.lightScore)
        assertEquals(0.0, run.session.lightScore())
        assertEquals(1, run.session.measured.size)
    }

    @Test
    fun aFaceThatDoesNotFollowTheLightFails() {
        val f = listOf(Frame(view(head, 0.0)))
        val run = Run(listOf(1), f, light(threshold = 0.5))
        var s: HeadTurnSession.State = run.feed(f[0], 0)
        while (s is HeadTurnSession.State.InProgress) s = run.feed(f[0], 0)
        assertTrue(s is HeadTurnSession.State.Failed, "$s")
        assertEquals(HeadTurnSession.Reason.LIGHT_NOT_FOLLOWED, s.reason)
        assertEquals(0.0, s.lightScore)

        val noFace = Run(listOf(1), listOf(Frame(null)), light(threshold = 0.5))
        noFace.session.onFrame(Frame(null), 0, 0)
        val late = noFace.session.onFrame(Frame(null), 0, 5000)
        assertTrue(late is HeadTurnSession.State.Failed)
        assertEquals(HeadTurnSession.Reason.NO_FACE, late.reason)
    }

    @Test
    fun aChallengeWithoutLeftOrRightIsRejected() {
        assertFailsWith<IllegalArgumentException> { Run(listOf(3, 4), emptyList()) }
    }
}
