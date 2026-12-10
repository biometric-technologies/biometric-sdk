package net.iriscan.sdk.face

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.core.image.ImageColorType
import net.iriscan.sdk.core.image.createColor
import net.iriscan.sdk.face.impl.FaceMeshPoints
import net.iriscan.sdk.face.impl.LightCheck
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LightCheckTest {

    /** A camera frame: a uniform 40 x 40 image of the given colour, and the mesh the model would give (or none). */
    private class Frame(val image: Image, val mesh: FaceMeshPoints?)

    private val face = FaceMeshPoints(
        DoubleArray(468) { 5.0 + 30.0 * (it % 10) / 9 },
        DoubleArray(468) { 5.0 + 30.0 * (it / 10 % 10) / 9 },
    )

    private fun frame(r: Double, g: Double, b: Double, mesh: FaceMeshPoints? = face): Frame {
        val c = createColor(r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255))
        return Frame(Image(40, 40, ImageColorType.RGB, IntArray(1600) { c }), mesh)
    }

    private fun check(colour: ColourChallenge? = null, torch: TorchChallenge? = null, threshold: Double = 0.5) =
        LightCheck<Frame>(colour, torch, threshold, startTimeoutMillis = 4000, mesh = { it.mesh }, image = { it.image })

    /**
     * Feeds frames at 30 a second until the check ends: skin (150, 110, 90) lit by [lit] 200 ms late, the lit
     * channel x1.12 on the screen or the whole face x1.4 under the torch, a slow exposure drift and noise.
     */
    private fun run(c: LightCheck<Frame>, lit: (Long) -> Any?, seed: Int = 1, start: Long = 1000): LightCheck.State {
        val random = Random(seed)
        var t = start
        while (c.state == LightCheck.State.Waiting || c.state == LightCheck.State.Running) {
            val shown = lit(t - start - 200)
            val drift = 1 + 0.05 * (t - start) / 3000.0
            val gain = DoubleArray(3) { k ->
                when (shown) {
                    is ColourChallenge.Colour -> if (shown.ordinal == k) 1.12 else 1.0
                    true -> 1.4
                    else -> 1.0
                }
            }
            val f = frame(
                150 * drift * gain[0] + random.nextDouble(-2.0, 2.0),
                110 * drift * gain[1] + random.nextDouble(-2.0, 2.0),
                90 * drift * gain[2] + random.nextDouble(-2.0, 2.0),
            )
            c.onFrame(f, 0, t)
            t += 33
        }
        return c.state
    }

    @Test
    fun aFaceThatFollowsTheScreenPasses() {
        for (seed in 1..5) {
            val colours = ColourChallenge.random(6, Random(seed))
            val c = check(colour = colours)
            val end = run(c, { colours.colourAt(it) }, seed)
            assertTrue(end is LightCheck.State.Passed && end.score > 0.6, "seed $seed: $end")
        }
    }

    @Test
    fun aReplayThatDoesNotFollowTheScreenFails() {
        val r = ColourChallenge.Colour.RED
        val g = ColourChallenge.Colour.GREEN
        val b = ColourChallenge.Colour.BLUE
        val colours = ColourChallenge(listOf(r, g, b, r, b, g))
        // differs at every step
        val other = ColourChallenge(listOf(g, b, r, g, r, b))
        val unlit = run(check(colour = colours), { null })
        assertTrue(unlit is LightCheck.State.Failed && unlit.score != null, "$unlit")
        val wrong = run(check(colour = colours), { other.colourAt(it) })
        assertTrue(wrong is LightCheck.State.Failed, "$wrong")
    }

    @Test
    fun aFaceThatFollowsTheTorchPassesAndTheOppositeFails() {
        val torch = TorchChallenge(listOf(true, false, true, true, false, false, true, false))
        val lit = run(check(torch = torch), { torch.torchOnAt(it) })
        assertTrue(lit is LightCheck.State.Passed && lit.score > 0.9, "$lit")
        val opposite = run(check(torch = torch), { torch.torchOnAt(it)?.not() })
        assertTrue(opposite is LightCheck.State.Failed, "$opposite")
    }

    @Test
    fun theSequenceStartsOnTheFirstStraightFrameWithAMesh() {
        val torch = TorchChallenge(listOf(true, false, true, false))
        val c = check(torch = torch)
        assertFalse(c.torchOn)
        c.onFrame(frame(100.0, 100.0, 100.0, mesh = null), 0, 0)
        c.onFrame(frame(100.0, 100.0, 100.0), 1, 33)
        assertEquals(LightCheck.State.Waiting, c.state)
        c.onFrame(frame(100.0, 100.0, 100.0), 0, 66)
        assertEquals(LightCheck.State.Running, c.state)
        assertTrue(c.torchOn)
        c.onFrame(frame(100.0, 100.0, 100.0), 0, 66 + 600)
        assertFalse(c.torchOn)
        c.onFrame(frame(100.0, 100.0, 100.0), 0, 66 + torch.durationMillis + LightCheck.TAIL_MILLIS)
        assertTrue(c.state is LightCheck.State.Failed)
        assertFalse(c.torchOn)
    }

    @Test
    fun noFaceInTimeFailsWithoutAScore() {
        val c = check(colour = ColourChallenge.random(6, Random(1)))
        c.onFrame(frame(100.0, 100.0, 100.0, mesh = null), 0, 0)
        assertNull(c.screenColour)
        assertEquals(LightCheck.State.Failed(null), c.onFrame(frame(100.0, 100.0, 100.0, mesh = null), 0, 4001))
    }

    @Test
    fun boxMeansAreThoseOfTheChallenges() {
        val r = Random(5)
        val w = 7
        val h = 5
        val px = List(w * h) { intArrayOf(r.nextInt(256), r.nextInt(256), r.nextInt(256)) }
        val img = Image(w, h, ImageColorType.RGB, IntArray(w * h) { createColor(px[it][0], px[it][1], px[it][2]) })
        val bytes = ByteArray(w * h * 3) { px[it / 3][it % 3].toByte() }
        val box = intArrayOf(1, 1, 6, 4)
        assertContentEquals(ColourChallenge.meanRgb(bytes, w, h, 1, 1, 6, 4), LightCheck.meanRgb(img, box))
        assertEquals(TorchChallenge.medianLuma(bytes, w, h, 1, 1, 6, 4), LightCheck.medianLuma(img, box))
        assertNull(LightCheck.meanRgb(img, intArrayOf(7, 0, 9, 5)))
    }

    @Test
    fun theSkinBoxIsTheMiddleOfTheMesh() {
        // the mesh spans 5..35 in x and y
        assertContentEquals(intArrayOf(11, 11, 30, 30), LightCheck.skinBox(face))
    }

    @Test
    fun exactlyOneLight() {
        assertFailsWith<IllegalArgumentException> { check() }
        assertFailsWith<IllegalArgumentException> { check(ColourChallenge.random(), TorchChallenge.random()) }
    }
}
