package net.iriscan.sdk.face

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * A torch challenge for active liveness on the back camera: the app switches the torch on and off in a random
 * [pattern], each step for [stepMillis], while the camera films the face. A face at arm's length is lit by the
 * torch, so its brightness follows the pattern; a video replayed on a screen was filmed earlier and cannot follow
 * a random pattern, and a screen mostly shows its own light. The back-camera counterpart of [ColourChallenge],
 * which needs the front screen to light the face.
 *
 * Limits: a print reflects the torch like skin, so this does not stop prints (the head-turn parallax check does).
 * A glossy screen reflects the torch as a bright spot; [medianLuma] uses the median of the face box, which a spot
 * smaller than half the box does not move. Not measured on real captures yet: the threshold on [score] is open.
 *
 * The app turns the torch on when [torchOnAt] is true for the time elapsed since it started the pattern, measures
 * the face's brightness in each camera frame (for example with [medianLuma]) and passes the frames to [score].
 */
class TorchChallenge(val pattern: List<Boolean>, val stepMillis: Long = 500) {
    init {
        require(pattern.isNotEmpty()) { "A challenge needs at least one step" }
        require(stepMillis > 0) { "stepMillis must be positive, was $stepMillis" }
    }

    /** One camera frame: [elapsedMillis] since the pattern started and the face's brightness (0..255). */
    data class Sample(val elapsedMillis: Long, val luma: Double)

    val durationMillis: Long = pattern.size * stepMillis

    /** Whether the torch should be on at [elapsedMillis]; null before 0 and from [durationMillis] on. */
    fun torchOnAt(elapsedMillis: Long): Boolean? =
        if (elapsedMillis < 0 || elapsedMillis >= durationMillis) null
        else pattern[(elapsedMillis / stepMillis).toInt()]

    /**
     * Score in [-1, 1]; higher means the face's brightness followed the torch.
     *
     * The log brightness of each frame has its slow drift removed (a least-squares fit on 1, u, u² with
     * u = time / duration, for auto exposure). For camera and torch lags of 0 to 330 ms, the frames in the middle
     * 60 % of a step are compared with the torch state then (Pearson correlation with 1 for on, 0 for off). The
     * best lag wins. 0.0 when the pattern has fewer than 2 on and 2 off steps, or there are fewer than 2 usable
     * frames per step.
     */
    fun score(samples: List<Sample>): Double {
        if (pattern.count { it } < 2 || pattern.count { !it } < 2) return 0.0
        val usable = samples.filter { it.luma > 0.0 }
        if (usable.size < 2 * pattern.size) return 0.0
        val u = DoubleArray(usable.size) { usable[it].elapsedMillis.toDouble() / durationMillis }
        val y = removeQuadraticTrend(u, DoubleArray(usable.size) { ln(usable[it].luma) })
        var best: Double? = null
        for (lag in LAGS) {
            val x = ArrayList<Double>()
            val on = ArrayList<Double>()
            for (i in usable.indices) {
                val t = usable[i].elapsedMillis - lag
                val state = torchOnAt(t) ?: continue
                val offset = t % stepMillis
                if (offset < 0.2 * stepMillis || offset > 0.8 * stepMillis) continue
                x += y[i]
                on += if (state) 1.0 else 0.0
            }
            if (x.size < 2 * pattern.size) continue
            val r = pearson(x.toDoubleArray(), on.toDoubleArray())
            if (best == null || r > best) best = r
        }
        return best ?: 0.0
    }

    companion object {
        /**
         * Lags tried, in milliseconds, about one frame apart at 30 frames per second. Kept well below a step: a lag
         * search that spans a whole step would let a pattern shifted by one step pass.
         */
        private val LAGS = (0..10).map { it * 33L }

        /** [count] steps with at least 2 on and 2 off, never three the same in a row. */
        fun random(count: Int = 8, random: Random = Random.Default): TorchChallenge {
            require(count >= 4) { "count must be at least 4, was $count" }
            while (true) {
                val p = ArrayList<Boolean>(count)
                repeat(count) {
                    val forced = p.size >= 2 && p[p.size - 1] == p[p.size - 2]
                    p += if (forced) !p.last() else random.nextBoolean()
                }
                if (p.count { it } >= 2 && p.count { !it } >= 2) return TorchChallenge(p)
            }
        }

        /**
         * Median grey level (0.299 R + 0.587 G + 0.114 B) of an interleaved RGB byte image inside the box
         * [left, right) x [top, bottom), clipped to the image; null if the box is empty.
         */
        fun medianLuma(rgb: ByteArray, width: Int, height: Int, left: Int, top: Int, right: Int, bottom: Int): Double? {
            require(rgb.size >= width * height * 3) { "rgb holds ${rgb.size} bytes, needs ${width * height * 3}" }
            val l = left.coerceAtLeast(0)
            val t = top.coerceAtLeast(0)
            val r = right.coerceAtMost(width)
            val b = bottom.coerceAtMost(height)
            if (l >= r || t >= b) return null
            val histogram = IntArray(256)
            for (yy in t until b) for (xx in l until r) {
                val i = (yy * width + xx) * 3
                val v = 0.299 * (rgb[i].toInt() and 0xFF) + 0.587 * (rgb[i + 1].toInt() and 0xFF) +
                    0.114 * (rgb[i + 2].toInt() and 0xFF)
                histogram[v.toInt().coerceIn(0, 255)]++
            }
            val half = (r - l) * (b - t) / 2
            var seen = 0
            for (v in 0..255) {
                seen += histogram[v]
                if (seen > half) return v.toDouble()
            }
            return 255.0
        }

        /** [y] minus its least-squares fit on 1, [u], u². */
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
