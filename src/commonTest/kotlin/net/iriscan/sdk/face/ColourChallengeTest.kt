package net.iriscan.sdk.face

import net.iriscan.sdk.face.ColourChallenge.Colour
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ColourChallengeTest {

    private fun gaussian(random: Random): Double {
        val u = 1.0 - random.nextDouble()
        return sqrt(-2.0 * ln(u)) * cos(2.0 * PI * random.nextDouble())
    }

    /**
     * Camera frames at [perSecond] (30 by default) of a face lit by [shown] (null: no colour changes): skin colour
     * (150, 110, 90), the shown channel x1.12 after a 200 ms camera lag, a slow drift of up to ±10 %
     * per channel like auto white balance, and noise of 2 per channel.
     */
    private fun frames(
        challenge: ColourChallenge,
        shown: ColourChallenge?,
        random: Random,
        perSecond: Int = 30,
    ): List<ColourChallenge.Sample> {
        val base = doubleArrayOf(150.0, 110.0, 90.0)
        val driftSign = DoubleArray(3) { if (random.nextBoolean()) 1.0 else -1.0 }
        val driftSpeed = 0.5 + random.nextDouble()
        val out = ArrayList<ColourChallenge.Sample>()
        var t = 0.0
        while (t < challenge.durationMillis + 330) {
            val ms = t.toLong()
            val lit = shown?.colourAt(ms - 200)
            val c = DoubleArray(3) { k ->
                val drift = 1 + 0.1 * driftSign[k] * sin(PI * driftSpeed * t / challenge.durationMillis)
                val gain = if (lit != null && lit.ordinal == k) 1.12 else 1.0
                base[k] * drift * gain + 2.0 * gaussian(random)
            }
            out += ColourChallenge.Sample(ms, c[0], c[1], c[2])
            t += 1000.0 / perSecond
        }
        return out
    }

    /** A sequence of the same length that differs from [challenge] at every step. */
    private fun everyStepDifferent(challenge: ColourChallenge, random: Random): ColourChallenge {
        val list = ArrayList<Colour>()
        for (c in challenge.colours) {
            val choices = Colour.entries.filter { it != c && it != list.lastOrNull() }
            list += choices[random.nextInt(choices.size)]
        }
        return ColourChallenge(list, challenge.stepMillis)
    }

    @Test
    fun aLiveFaceFollowsTheColours() {
        for (seed in 1..20) {
            val random = Random(seed)
            val challenge = ColourChallenge.random(6, random)
            val s = challenge.score(frames(challenge, challenge, random))
            assertTrue(s > 0.6, "live face, seed $seed: score $s")
        }
    }

    @Test
    fun aReplayWithoutColourChangesDoesNot() {
        for (seed in 1..20) {
            val random = Random(seed)
            val challenge = ColourChallenge.random(6, random)
            val s = challenge.score(frames(challenge, null, random))
            assertTrue(s < 0.5, "replay without colours, seed $seed: score $s")
        }
    }

    @Test
    fun aReplayWithAnotherSequenceDoesNot() {
        for (seed in 1..20) {
            val random = Random(seed)
            val challenge = ColourChallenge.random(6, random)
            val other = everyStepDifferent(challenge, random)
            val s = challenge.score(frames(challenge, other, random))
            assertTrue(s < 0.5, "replay with another sequence, seed $seed: score $s")
        }
    }

    @Test
    fun twelveColoursOf300MsAreFollowedAt30And15FramesASecond() {
        for (perSecond in listOf(30, 15)) for (seed in 1..20) {
            val random = Random(seed)
            val challenge = ColourChallenge.random(12, random, stepMillis = 300)
            val live = challenge.score(frames(challenge, challenge, random, perSecond))
            assertTrue(live > 0.7, "live face, $perSecond a second, seed $seed: score $live")
            val still = challenge.score(frames(challenge, null, random, perSecond))
            assertTrue(still < 0.5, "replay without colours, $perSecond a second, seed $seed: score $still")
        }
    }

    /**
     * Why the head-turn check shows twelve colours of 300 ms instead of six of 400 ms: a replay recorded under
     * another random sequence passes less often. With 300 ms steps the lag search (up to 330 ms) can also line a
     * recording up one step late, so even a sequence that differs at every step passes now and then; this test
     * compares the two designs on the same seeds rather than asking that no replay passes.
     */
    @Test
    fun twelveColoursOf300MsLetFewerReplaysUnderAnotherSequencePass() {
        fun passes(count: Int, stepMillis: Long): Int = (1..200).count { seed ->
            val random = Random(seed)
            val shown = ColourChallenge.random(count, random, stepMillis)
            val recordedUnder = ColourChallenge.random(count, random, stepMillis)
            shown.score(frames(shown, recordedUnder, random)) >= 0.5
        }
        val six = passes(6, 400)
        val twelve = passes(12, 300)
        assertTrue(twelve < six, "replays passing 0.5 of 200: six colours $six, twelve colours $twelve")
    }

    @Test
    fun randomTakesTheStepLength() {
        val random = Random(7)
        val twelve = ColourChallenge.random(12, random, stepMillis = 300)
        assertEquals(12, twelve.colours.size)
        assertEquals(300L, twelve.stepMillis)
        assertEquals(3600L, twelve.durationMillis)
        assertEquals(400L, ColourChallenge.random(6, random).stepMillis)
    }

    @Test
    fun randomNeverRepeatsAColourAndUsesAllThree() {
        val random = Random(42)
        repeat(1000) {
            val colours = ColourChallenge.random(6, random).colours
            assertEquals(6, colours.size)
            assertEquals(Colour.entries.toSet(), colours.toSet())
            for (i in 1 until colours.size) assertNotEquals(colours[i - 1], colours[i])
        }
        assertEquals(2, ColourChallenge.random(2, random).colours.size)
    }

    @Test
    fun colourAtFollowsTheSteps() {
        val challenge = ColourChallenge(listOf(Colour.RED, Colour.GREEN, Colour.BLUE), stepMillis = 400)
        assertEquals(1200, challenge.durationMillis)
        assertEquals(Colour.RED, challenge.colourAt(0))
        assertEquals(Colour.RED, challenge.colourAt(399))
        assertEquals(Colour.GREEN, challenge.colourAt(400))
        assertEquals(Colour.BLUE, challenge.colourAt(1199))
        assertNull(challenge.colourAt(1200))
        assertNull(challenge.colourAt(-1))
    }

    @Test
    fun meanRgbAveragesTheBox() {
        // 3 x 2 image; the box covers the right two pixels of both rows
        val rgb = byteArrayOf(
            0, 0, 0, 10, 20, 30, 50, 60, 70,
            0, 0, 0, 30, 40, 50, (200).toByte(), (220).toByte(), (240).toByte(),
        )
        val mean = ColourChallenge.meanRgb(rgb, 3, 2, 1, 0, 3, 2)
        assertContentEquals(doubleArrayOf(72.5, 85.0, 97.5), mean)
        assertNull(ColourChallenge.meanRgb(rgb, 3, 2, 2, 0, 2, 2))
        assertNull(ColourChallenge.meanRgb(rgb, 3, 2, 5, 5, 9, 9))
    }

    @Test
    fun badInputGivesZeroWithoutThrowing() {
        val challenge = ColourChallenge(listOf(Colour.RED, Colour.GREEN, Colour.BLUE))
        assertEquals(0.0, challenge.score(emptyList()))
        assertEquals(0.0, challenge.score(List(3) { ColourChallenge.Sample(it * 100L, 1.0, 1.0, 1.0) }))
        assertEquals(0.0, challenge.score(List(60) { ColourChallenge.Sample(it * 33L, 0.0, 0.0, 0.0) }))
        val short = ColourChallenge(listOf(Colour.RED, Colour.GREEN))
        assertEquals(0.0, short.score(List(60) { ColourChallenge.Sample(it * 33L, 100.0, 90.0, 80.0) }))
        assertFailsWith<IllegalArgumentException> { ColourChallenge(emptyList()) }
        assertFailsWith<IllegalArgumentException> { ColourChallenge(listOf(Colour.RED), stepMillis = 0) }
    }
}
