package net.iriscan.sdk.face

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.core.image.ImageColorType
import net.iriscan.sdk.face.impl.FaceMeshPoints
import net.iriscan.sdk.face.impl.HeadTurnParallax
import net.iriscan.sdk.face.impl.HeadTurnSession
import net.iriscan.sdk.face.impl.LightCheck
import net.iriscan.sdk.face.impl.MeshYaw
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class HeadTurnSessionTest {

    /**
     * 468 mesh points of the surface z = depth(x, y) turned by [yawDegrees], in pixels. They are not a face, so
     * [MeshYaw] would read no yaw from them: the session gets [yawDegrees] from [viewYaws] instead.
     */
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
        return FaceMeshPoints(x, y).also { viewYaws[it] = yawDegrees }
    }

    private val head = { x: Double, y: Double -> -30.0 * exp(-(x * x + y * y) / (2 * 20.0 * 20.0)) + 0.004 * (x * x + y * y) }
    private val flat = { _: Double, _: Double -> 0.0 }

    /**
     * A frame: its own grey image (only its identity and width matter) and the mesh the face mesh model would give.
     */
    private class Frame(val mesh: FaceMeshPoints?, width: Int = 1) {
        val grey = GreyImage(width, 1, FloatArray(width))
        val image by lazy { Image(640, 480, ImageColorType.RGB, IntArray(640 * 480) { 0x806050 }) }
    }

    /** Follows the points to where the mesh of the current frame has them; remembers where it began. */
    private class MeshFollower(val frames: Map<GreyImage, Frame>) : HeadTurnParallax.Follower {
        var began: GreyImage? = null
        val seen = mutableListOf<GreyImage>()
        var current: FaceMeshPoints? = null
        var n = 0

        override fun begin(first: GreyImage, x: DoubleArray, y: DoubleArray, eyeDistance: Double) {
            began = first
            current = frames.getValue(first).mesh
            n = x.size
        }

        override fun next(frame: GreyImage) {
            seen += frame
            frames.getValue(frame).mesh?.let { current = it }
        }

        override fun result(): PointTracker.Result {
            val m = current!!
            val idx = HeadTurnParallax.RIGID_POINTS
            return PointTracker.Result(DoubleArray(n) { m.x[idx[it]] }, DoubleArray(n) { m.y[idx[it]] }, BooleanArray(n) { true })
        }
    }

    private class Run(
        steps: List<Int>,
        frames: List<Frame>,
        light: LightCheck<Frame>? = null,
        holdFrames: Int = 1,
        yaw: (FaceMeshPoints, Int) -> Double = { m, _ -> viewYaws.getValue(m) },
        /** 0 for the tests whose turns jump in one frame; the session's default is 150. */
        minTurnMillis: Long = 0,
    ) {
        val byGrey = frames.associateBy { it.grey }
        val followers = mutableListOf<MeshFollower>()
        val session = HeadTurnSession(
            LivenessChallenge(steps, holdFrames = holdFrames),
            HeadTurnParallax(threshold = -9.0, follower = { MeshFollower(byGrey).also { followers += it } }),
            mesh = { it.mesh },
            grey = { it.grey },
            light = light,
            minTurnMillis = minTurnMillis,
            yaw = yaw,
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

    /** The direction a platform detector gives for a left turn of [yaw] degrees: straight below 20. */
    private fun platformDirection(yaw: Double) = if (yaw < 20.0) 0 else 1

    /**
     * The canonical face turning smoothly from straight to 24 degrees, by 0.5 and by 4 degrees a frame, with the
     * directions a platform detector gives and two frames to hold (the defaults). On these projections [MeshYaw] reads
     * 7.87 at 7 degrees, 8.43 at 7.5, 4.51 at 4 and 8.99 at 8, so the last frame within 8 degrees is the one at 7 and
     * the one at 4. The turn starts there and every later frame up to the second one at or beyond 20 goes to the
     * follower, the frames the challenge still counts as straight included. At 33 ms a frame the turn by 4 degrees
     * takes 5 frame intervals, 165 ms, so it is measured, not asked for again.
     */
    @Test
    fun aSmoothTurnIsMeasuredFromTheLastFrameWithin8Degrees() {
        for ((step, start) in listOf(0.5 to 7.0, 4.0 to 4.0)) {
            val yaws = generateSequence(0.0) { it + step }.takeWhile { it <= 24.0 }.toList()
            val f = yaws.map { Frame(canonicalView(it), width = 640) }
            val run = Run(listOf(1), f, holdFrames = 2, yaw = MeshYaw::degrees, minTurnMillis = 150)
            var s: HeadTurnSession.State = HeadTurnSession.State.InProgress(run.session.challenge.state)
            var last = -1
            for (k in f.indices) {
                if (s !is HeadTurnSession.State.InProgress) break
                s = run.feed(f[k], platformDirection(yaws[k]))
                last = k
            }
            assertTrue(s is HeadTurnSession.State.Passed, "step $step: $s")
            assertEquals(1, s.turns.size)
            assertEquals(0, run.session.repeats)
            val first = yaws.indexOf(start)
            val end = yaws.indexOfFirst { it >= 20.0 } + 1
            assertEquals(end, last, "step $step")
            val follower = run.followers.last()
            assertSame(f[first].grey, follower.began, "step $step")
            assertEquals(f.subList(first + 1, end + 1).map { it.grey }, follower.seen, "step $step")
        }
    }

    /**
     * A head that is already turned 12 degrees when the step starts (the challenge counts it as straight) and turns to
     * 20.5: by [MeshYaw] 13.43 to 22.63, less than 12 degrees, so the step is asked for again instead of decided.
     */
    @Test
    fun aTurnOfLessThan12DegreesIsAskedForAgain() {
        val yaws = listOf(12.0, 12.0, 20.0, 20.5)
        val small = yaws.map { Frame(canonicalView(it), width = 640) }
        val straight = listOf(0.0, 0.0, 20.0, 20.5)
        val good = straight.map { Frame(canonicalView(it), width = 640) }
        val run = Run(listOf(1), small + good, holdFrames = 2, yaw = MeshYaw::degrees)
        var s: HeadTurnSession.State? = null
        for (k in small.indices) s = run.feed(small[k], platformDirection(yaws[k]))
        assertTrue(s is HeadTurnSession.State.InProgress, "$s")
        assertEquals(LivenessChallenge.State.WaitingStraight, run.session.challenge.state)
        assertEquals(1, run.session.repeats)
        assertTrue(run.session.measured.isEmpty())
        // the same step again, from straight this time
        for (k in good.indices) s = run.feed(good[k], platformDirection(straight[k]))
        assertTrue(s is HeadTurnSession.State.Passed, "$s")
        assertEquals(1, s.turns.size)
        assertNull(run.session.challenge.currentDirection)
    }

    @Test
    fun tooManySmallTurnsEndTheCheck() {
        val yaws = listOf(12.0, 12.0, 20.0, 20.5)
        val small = yaws.map { Frame(canonicalView(it), width = 640) }
        val run = Run(listOf(1, 2), small, holdFrames = 2, yaw = MeshYaw::degrees)
        var s: HeadTurnSession.State? = null
        repeat(3) { for (k in small.indices) s = run.feed(small[k], platformDirection(yaws[k])) }
        assertTrue(s is HeadTurnSession.State.Failed, "$s")
        assertEquals(HeadTurnSession.Reason.TIMEOUT, s.reason)
        assertEquals(3, run.session.repeats)
        assertTrue(run.session.measured.isEmpty())
    }

    /**
     * The canonical face turning from straight to 24 degrees over three frames of 33 ms: 99 ms from the frame the turn
     * starts at (straight, the step's first frame) to the one that completes the step, so the step is asked for again
     * with [HeadTurnRepeat.TOO_FAST] and a new time limit. The same step turned by 4 degrees a frame (from the frame at
     * 4 degrees, the last within 8 by [MeshYaw], to the second at 20 or beyond: 165 ms) is then measured, and the
     * reason is cleared.
     */
    @Test
    fun aTurnFasterThan150MillisIsAskedForAgain() {
        val fastYaws = listOf(0.0, 0.0, 12.0, 20.0, 24.0)
        val fast = fastYaws.map { Frame(canonicalView(it), width = 640) }
        val slowYaws = listOf(0.0, 0.0, 4.0, 8.0, 12.0, 16.0, 20.0, 24.0)
        val slow = slowYaws.map { Frame(canonicalView(it), width = 640) }
        val run = Run(listOf(1), fast + slow, holdFrames = 2, yaw = MeshYaw::degrees, minTurnMillis = 150)
        var s: HeadTurnSession.State? = null
        for (k in fast.indices) s = run.feed(fast[k], platformDirection(fastYaws[k]))
        assertTrue(s is HeadTurnSession.State.InProgress, "$s")
        assertEquals(LivenessChallenge.State.WaitingStraight, run.session.challenge.state)
        assertEquals(1, run.session.repeats)
        assertEquals(HeadTurnRepeat.TOO_FAST, run.session.repeatReason)
        assertTrue(run.session.measured.isEmpty())
        for (k in slow.indices) s = run.feed(slow[k], platformDirection(slowYaws[k]))
        assertTrue(s is HeadTurnSession.State.Passed, "$s")
        assertEquals(1, s.turns.size)
        assertEquals(1, run.session.repeats)
        assertNull(run.session.repeatReason)
    }

    /** The time runs from the frame the turn starts at to the frame that completes the step: 149 ms is too fast. */
    @Test
    fun theTurnTimeRunsFromItsStartFrameToTheEndOfTheStep() {
        for ((took, repeated) in listOf(149L to true, 150L to false)) {
            val yaws = listOf(0.0, 0.0, 20.0, 24.0)
            val f = yaws.map { Frame(canonicalView(it), width = 640) }
            val run = Run(listOf(1), f, holdFrames = 2, yaw = MeshYaw::degrees, minTurnMillis = 150)
            // the challenge asks for the turn on the second straight frame, at 10 ms: the turn starts there
            val times = listOf(0L, 10L, 10L + took - 33, 10L + took)
            var s: HeadTurnSession.State? = null
            for (k in f.indices) s = run.session.onFrame(f[k], platformDirection(yaws[k]), times[k])
            assertEquals(if (repeated) 1 else 0, run.session.repeats, "took $took")
            assertEquals(if (repeated) HeadTurnRepeat.TOO_FAST else null, run.session.repeatReason, "took $took")
            assertEquals(!repeated, s is HeadTurnSession.State.Passed, "took $took: $s")
        }
    }

    /** A turn that is too small and one that is too fast count against the same [HeadTurnSession.maxRepeats]. */
    @Test
    fun tooSmallAndTooFastTurnsShareTheRepeats() {
        val smallYaws = listOf(12.0, 12.0, 20.0, 20.5)
        val small = smallYaws.map { Frame(canonicalView(it), width = 640) }
        val fastYaws = listOf(0.0, 0.0, 12.0, 20.0, 24.0)
        val fast = fastYaws.map { Frame(canonicalView(it), width = 640) }
        val run = Run(listOf(1, 2), small + fast, holdFrames = 2, yaw = MeshYaw::degrees, minTurnMillis = 150)
        var s: HeadTurnSession.State? = null
        // small and fast at once: the span is checked first
        for (k in small.indices) s = run.feed(small[k], platformDirection(smallYaws[k]))
        assertEquals(HeadTurnRepeat.TOO_SMALL, run.session.repeatReason)
        for (k in fast.indices) s = run.feed(fast[k], platformDirection(fastYaws[k]))
        assertTrue(s is HeadTurnSession.State.InProgress, "$s")
        assertEquals(HeadTurnRepeat.TOO_FAST, run.session.repeatReason)
        assertEquals(2, run.session.repeats)
        for (k in fast.indices) s = run.feed(fast[k], platformDirection(fastYaws[k]))
        assertTrue(s is HeadTurnSession.State.Failed, "$s")
        assertEquals(HeadTurnSession.Reason.TIMEOUT, s.reason)
        assertEquals(3, run.session.repeats)
        assertTrue(run.session.measured.isEmpty())
    }

    @Test
    fun theSessionAsksAgainForTurnsUnder150MillisByDefault() {
        val session = HeadTurnSession<Frame>(
            LivenessChallenge(listOf(1)), HeadTurnParallax(threshold = -9.0), mesh = { it.mesh }, grey = { it.grey },
        )
        assertEquals(150L, session.minTurnMillis)
        assertNull(session.repeatReason)
        assertFailsWith<IllegalArgumentException> { Run(listOf(1), emptyList(), minTurnMillis = -1) }
    }

    companion object {
        /** The yaw each [view] was made with. */
        private val viewYaws = HashMap<FaceMeshPoints, Double>()
    }
}
