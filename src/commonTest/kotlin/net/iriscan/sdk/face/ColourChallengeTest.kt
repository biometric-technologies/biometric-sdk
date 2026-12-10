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
     * Camera frames at 30 per second of a face lit by [shown] (null: no colour changes): skin colour
     * (150, 110, 90), the shown channel x1.12 after a 200 ms camera lag, a slow drift of up to ±10 %
     * per channel like auto white balance, and noise of 2 per channel.
     */
    private fun frames(challenge: ColourChallenge, shown: ColourChallenge?, random: Random): List<ColourChallenge.Sample> {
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
            t += 1000.0 / 30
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
        return ColourChallenge(list)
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
