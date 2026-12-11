package net.iriscan.sdk.face

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TorchChallengeTest {
    private val pattern = listOf(true, false, true, true, false, false, true, false)
    private val challenge = TorchChallenge(pattern)

    /**
     * 30 frames a second for the length of [of]; the face 40 % brighter with the torch on, [lag] ms late, exposure
     * drifting up, noise.
     */
    private fun frames(
        lit: (Long) -> Boolean?,
        lag: Long = 150,
        seed: Int = 1,
        of: TorchChallenge = challenge,
    ): List<TorchChallenge.Sample> {
        val r = Random(seed)
        return (0 until (of.durationMillis / 33).toInt()).map { k ->
            val t = k * 33L
            val on = lit(t - lag) ?: false
            val base = 90.0 + 20.0 * t / of.durationMillis
            TorchChallenge.Sample(t, base * (if (on) 1.4 else 1.0) + r.nextDouble(-3.0, 3.0))
        }
    }

    @Test
    fun aFaceLitByTheTorchFollowsIt() {
        for (lag in listOf(0L, 150L, 300L)) {
            val s = challenge.score(frames(challenge::torchOnAt, lag))
            assertTrue(s > 0.9, "lag $lag: $s")
        }
    }

    @Test
    fun aReplayThatDoesNotFollowScoresLow() {
        val opposite = challenge.score(frames({ t -> challenge.torchOnAt(t)?.not() }))
        assertTrue(opposite < 0.0, "opposite pattern: $opposite")
        val unlit = challenge.score(frames({ null }))
        assertTrue(abs(unlit) < 0.5, "no torch effect: $unlit")
    }

    /**
     * Why the head-turn check switches the torch in thirteen steps of 500 ms instead of eight: a replay recorded under
     * another random pattern passes less often, at every camera lag the score looks for. Some such replays still pass
     * (an on or off step tells little), so this compares the two lengths on the same seeds rather than asking that
     * none passes.
     */
    @Test
    fun thirteenStepsLetFewerReplaysUnderAnotherPatternPass() {
        fun passes(count: Int, lag: Long): Int = (1..1000).count { seed ->
            val random = Random(seed)
            val shown = TorchChallenge.random(count, random)
            val recordedUnder = TorchChallenge.random(count, random)
            shown.score(frames({ recordedUnder.torchOnAt(it) }, lag, seed + 1000, of = shown)) >= 0.5
        }
        for (lag in listOf(0L, 100L, 200L, 300L)) {
            val eight = passes(8, lag)
            val thirteen = passes(13, lag)
            assertTrue(thirteen < eight, "lag $lag, replays passing 0.5 of 1000: 8 steps $eight, 13 steps $thirteen")
        }
    }

    @Test
    fun tooLittleToScore() {
        assertEquals(0.0, TorchChallenge(listOf(true, false, true)).score(frames(challenge::torchOnAt)))
        assertEquals(0.0, challenge.score(frames(challenge::torchOnAt).take(10)))
    }

    @Test
    fun randomPatternsAreBalancedAndNeverThreeInARow() {
        val r = Random(3)
        repeat(1000) {
            val p = TorchChallenge.random(8, r).pattern
            assertTrue(p.count { it } >= 2 && p.count { !it } >= 2, "$p")
            for (i in 2 until p.size) assertTrue(!(p[i] == p[i - 1] && p[i] == p[i - 2]), "$p")
        }
    }

    @Test
    fun medianLumaIgnoresAGlareSpot() {
        val w = 20
        val h = 20
        val rgb = ByteArray(w * h * 3) { 100 }
        // a glare spot on 20 % of the box
        for (y in 0 until 4) for (x in 0 until w) for (c in 0..2) rgb[(y * w + x) * 3 + c] = 255.toByte()
        assertEquals(100.0, TorchChallenge.medianLuma(rgb, w, h, 0, 0, w, h))
        assertNull(TorchChallenge.medianLuma(rgb, w, h, 5, 5, 5, 10))
    }
}
