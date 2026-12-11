package net.iriscan.sdk.face

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * A screen-colour challenge for active liveness. The app fills the screen with [colours], each for
 * [stepMillis], while the front camera films the face. Skin reflects the screen's light, so the
 * face's colour follows the sequence; a video replayed on another screen was filmed earlier and
 * cannot follow a random sequence. A still print reflects the screen too, so this check does not
 * stop prints (the parallax check does).
 *
 * The app shows [colourAt] for the time elapsed since it started the sequence, measures the mean
 * colour of the face skin in each camera frame (for example with [meanRgb]) and passes the frames
 * to [score].
 */
class ColourChallenge(val colours: List<Colour>, val stepMillis: Long = 400) {
    init {
        require(colours.isNotEmpty()) { "A challenge needs at least one colour" }
        require(stepMillis > 0) { "stepMillis must be positive, was $stepMillis" }
    }

    enum class Colour { RED, GREEN, BLUE }

    /** One camera frame: [elapsedMillis] since the sequence started, mean R, G, B (0..255) of the face skin. */
    data class Sample(val elapsedMillis: Long, val r: Double, val g: Double, val b: Double)

    val durationMillis: Long = colours.size * stepMillis

    /** Colour to show at [elapsedMillis] after the sequence started, null before 0 and from [durationMillis] on. */
    fun colourAt(elapsedMillis: Long): Colour? =
        if (elapsedMillis < 0 || elapsedMillis >= durationMillis) null
        else colours[(elapsedMillis / stepMillis).toInt()]

    /**
     * Reflection score in [-1, 1]; higher means the face followed the colours.
     *
     * Each frame's chromaticity (r, g, b) / (r + g + b) has its slow drift removed (a least-squares
     * fit on 1, u, u² with u = time / duration, for auto white balance and exposure). For camera lags
     * of 0 to 330 ms, the frames in the middle 60 % of a step are compared with the colour shown
     * then: the mean over the three channels of the Pearson correlation between the chromaticity and
     * the one-hot shown colour. The best lag wins. 0.0 when there are fewer than 3 steps or fewer
     * than 2 usable frames per step.
     */
    fun score(samples: List<Sample>): Double {
        if (colours.size < 3) return 0.0
        val usable = samples.filter { it.r + it.g + it.b > 0.0 }
        if (usable.size < 2 * colours.size) return 0.0

        val u = DoubleArray(usable.size) { usable[it].elapsedMillis.toDouble() / durationMillis }
        val chroma = Array(3) { channel ->
            val c = DoubleArray(usable.size) { i ->
                val s = usable[i]
                val sum = s.r + s.g + s.b
                when (channel) {
                    0 -> s.r / sum
                    1 -> s.g / sum
                    else -> s.b / sum
                }
            }
            removeQuadraticTrend(u, c)
        }

        var best: Double? = null
        for (lag in LAGS) {
            val kept = ArrayList<Int>()
            val shown = ArrayList<Colour>()
            for (i in usable.indices) {
                val t = usable[i].elapsedMillis - lag
                val colour = colourAt(t) ?: continue
                val offset = t % stepMillis
                if (offset < 0.2 * stepMillis || offset > 0.8 * stepMillis) continue
                kept += i
                shown += colour
            }
            if (kept.size < 2 * colours.size) continue
            var sum = 0.0
            for (channel in 0..2) {
                val x = DoubleArray(kept.size) { chroma[channel][kept[it]] }
                val e = DoubleArray(kept.size) { if (shown[it].ordinal == channel) 1.0 else 0.0 }
                sum += pearson(x, e)
            }
            val lagScore = sum / 3
            if (best == null || lagScore > best) best = lagScore
        }
        return best ?: 0.0
    }

    companion object {
        /** Camera lags tried, in milliseconds: about one frame apart at 30 frames per second. */
        private val LAGS = (0..10).map { it * 33L }

        /**
         * [count] colours of [stepMillis] each, never the same twice in a row; when [count] >= 3 each of the
         * three is used at least once.
         *
         * Few colours make a short sequence that a video recorded under another random sequence can match by
         * chance; the head-turn check therefore shows twelve colours of 300 ms.
         */
        fun random(count: Int = 6, random: Random = Random.Default, stepMillis: Long = 400): ColourChallenge {
            require(count > 0) { "count must be positive, was $count" }
            while (true) {
                val list = ArrayList<Colour>(count)
                repeat(count) {
                    val choices = Colour.entries.filter { it != list.lastOrNull() }
                    list += choices[random.nextInt(choices.size)]
                }
                if (count < 3 || list.toSet().size == 3) return ColourChallenge(list, stepMillis)
            }
        }

        /**
         * Mean R, G, B of an interleaved RGB byte image (0..255 per channel) inside the box
         * [left, right) x [top, bottom), clipped to the image; null if the box is empty.
         */
        fun meanRgb(rgb: ByteArray, width: Int, height: Int, left: Int, top: Int, right: Int, bottom: Int): DoubleArray? {
            require(rgb.size >= width * height * 3) { "rgb holds ${rgb.size} bytes, needs ${width * height * 3}" }
            val l = left.coerceAtLeast(0)
            val t = top.coerceAtLeast(0)
            val r = right.coerceAtMost(width)
            val b = bottom.coerceAtMost(height)
            if (l >= r || t >= b) return null
            val sum = DoubleArray(3)
            for (y in t until b) for (x in l until r) {
                val i = (y * width + x) * 3
                for (k in 0..2) sum[k] += (rgb[i + k].toInt() and 0xFF).toDouble()
            }
            val n = ((r - l) * (b - t)).toDouble()
            return doubleArrayOf(sum[0] / n, sum[1] / n, sum[2] / n)
        }

        /** [y] minus its least-squares fit on 1, [u], u² (normal equations, Gaussian elimination). */
        private fun removeQuadraticTrend(u: DoubleArray, y: DoubleArray): DoubleArray {
            val m = Array(3) { DoubleArray(4) }
            for (i in u.indices) {
                val basis = doubleArrayOf(1.0, u[i], u[i] * u[i])
                for (r in 0..2) {
                    for (c in 0..2) m[r][c] += basis[r] * basis[c]
                    m[r][3] += basis[r] * y[i]
                }
            }
            for (col in 0..2) {
                val pivot = (col..2).maxBy { abs(m[it][col]) }
                if (abs(m[pivot][col]) < 1e-12) return y.copyOf()
                val tmp = m[col]; m[col] = m[pivot]; m[pivot] = tmp
                for (r in 0..2) if (r != col) {
                    val f = m[r][col] / m[col][col]
                    for (c in col..3) m[r][c] -= f * m[col][c]
                }
            }
            val coef = DoubleArray(3) { m[it][3] / m[it][it] }
            return DoubleArray(y.size) { y[it] - coef[0] - coef[1] * u[it] - coef[2] * u[it] * u[it] }
        }

        /** Pearson correlation; 0.0 when either side has no variance. */
        private fun pearson(x: DoubleArray, y: DoubleArray): Double {
            val mx = x.average()
            val my = y.average()
            var sxy = 0.0
            var sxx = 0.0
            var syy = 0.0
            for (i in x.indices) {
                val dx = x[i] - mx
                val dy = y[i] - my
                sxy += dx * dy
                sxx += dx * dx
                syy += dy * dy
            }
            return if (sxx <= 1e-18 || syy <= 1e-18) 0.0 else sxy / sqrt(sxx * syy)
        }
    }
}
