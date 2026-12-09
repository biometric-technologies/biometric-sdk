package net.iriscan.sdk.face

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

class ColourChallenge(val colours: List<Colour>, val stepMillis: Long = 400) {
    init {
        require(colours.isNotEmpty()) { "colours must not be empty" }
        require(stepMillis > 0L) { "stepMillis must be > 0" }
    }

    enum class Colour { RED, GREEN, BLUE }

    val durationMillis: Long = colours.size * stepMillis

    /** Colour to show at [elapsedMillis] after the sequence started, null after the end. */
    fun colourAt(elapsedMillis: Long): Colour? {
        if (elapsedMillis < 0L || elapsedMillis >= durationMillis) {
            return null
        }
        val index = (elapsedMillis / stepMillis).toInt()
        if (index < 0 || index >= colours.size) {
            return null
        }
        return colours[index]
    }

    /** One camera frame: [elapsedMillis] since the sequence started, mean R, G, B (0..255) of the face skin. */
    data class Sample(val elapsedMillis: Long, val r: Double, val g: Double, val b: Double)

    /** Reflection score in [-1, 1]; higher = the face followed the colours. */
    fun score(samples: List<Sample>): Double {
        if (colours.size < 3) return 0.0

        val lags = listOf(0L, 33L, 66L, 100L, 133L, 166L, 200L, 233L, 266L, 300L, 330L)
        var bestScore = -2.0

        for (lag in lags) {
            val kept = mutableListOf<Pair<Sample, Colour>>()
            for (sample in samples) {
                val t = sample.elapsedMillis - lag
                if (t >= 0L && t < durationMillis) {
                    val stepIndex = (t / stepMillis).toInt()
                    val stepOffset = t % stepMillis
                    val lowerBound = 0.2 * stepMillis
                    val upperBound = 0.8 * stepMillis
                    if (stepOffset >= lowerBound && stepOffset <= upperBound) {
                        val c = colourAt(t)
                        if (c != null) {
                            kept.add(sample to c)
                        }
                    }
                }
            }

            // Check if fewer than 2 samples are kept per step on average
            val samplesPerStep = if (colours.isNotEmpty()) kept.size.toDouble() / colours.size.toDouble() else 0.0
            if (samplesPerStep < 2.0) {
                continue
            }

            // 1. Chromaticity for kept samples
            val chromas = mutableListOf<Triple<Double, Double, Double>>()
            val expectedList = mutableListOf<Triple<Double, Double, Double>>() // one-hot vectors for R, G, B
            val uList = mutableListOf<Double>()

            var validCount = 0
            for ((sample, col) in kept) {
                val sum = sample.r + sample.g + sample.b
                if (sum <= 0.0) continue
                val cr = sample.r / sum
                val cg = sample.g / sum
                val cb = sample.b / sum
                chromas.add(Triple(cr, cg, cb))

                val er = if (col == Colour.RED) 1.0 else 0.0
                val eg = if (col == Colour.GREEN) 1.0 else 0.0
                val eb = if (col == Colour.BLUE) 1.0 else 0.0
                expectedList.add(Triple(er, eg, eb))

                val u = sample.elapsedMillis.toDouble() / durationMillis.toDouble()
                uList.add(u)
                validCount++
            }

            if (validCount < 2) continue

            // 2. Remove slow drift: least-squares fit on 1, u, u² over all valid kept samples, and subtract
            // Basis functions: phi_0(u) = 1, phi_1(u) = u, phi_2(u) = u^2
            // Normal equations: A^T A x = A^T y, where A is N x 3 matrix.
            var sum00 = 0.0
            var sum01 = 0.0
            var sum02 = 0.0
            var sum11 = 0.0
            var sum12 = 0.0
            var sum22 = 0.0

            val uArr = uList.toDoubleArray()
            val n = uArr.size
            for (i in 0 until n) {
                val u = uArr[i]
                val u2 = u * u
                val u3 = u2 * u
                val u4 = u2 * u2
                sum00 += 1.0
                sum01 += u
                sum02 += u2
                sum11 += u2
                sum12 += u3
                sum22 += u4
            }

            val rVals = chromas.map { it.first }.toDoubleArray()
            val gVals = chromas.map { it.second }.toDoubleArray()
            val bVals = chromas.map { it.third }.toDoubleArray()

            fun solveCoeffs(yVals: DoubleArray): DoubleArray {
                var rhs0 = 0.0
                var rhs1 = 0.0
                var rhs2 = 0.0
                for (i in 0 until n) {
                    val u = uArr[i]
                    val u2 = u * u
                    val y = yVals[i]
                    rhs0 += y
                    rhs1 += y * u
                    rhs2 += y * u2
                }

                // Solve 3x3 system via Gaussian elimination with partial pivoting
                val mat = arrayOf(
                    doubleArrayOf(sum00, sum01, sum02, rhs0),
                    doubleArrayOf(sum01, sum11, sum12, rhs1),
                    doubleArrayOf(sum02, sum12, sum22, rhs2)
                )

                for (col in 0..2) {
                    var maxRow = col
                    var maxVal = abs(mat[col][col])
                    for (row in col + 1..2) {
                        if (abs(mat[row][col]) > maxVal) {
                            maxVal = abs(mat[row][col])
                            maxRow = row
                        }
                    }
                    if (maxRow != col) {
                        val temp = mat[col]
                        mat[col] = mat[row]
                        mat[row] = temp
                    }
                    val pivot = mat[col][col]
                    if (abs(pivot) < 1e-12) continue
                    for (c in col..3) {
                        mat[col][c] /= pivot
                    }
                    for (row in 0..2) {
                        if (row != col) {
                            val factor = mat[row][col]
                            for (c in col..3) {
                                mat[row][c] -= factor * mat[col][c]
                            }
                        }
                    }
                }
                return doubleArrayOf(mat[0][3], mat[1][3], mat[2][3])
            }

            val rCoeffs = solveCoeffs(rVals)
            val gCoeffs = solveCoeffs(gVals)
            val bCoeffs = solveCoeffs(bVals)

            val rDetrended = DoubleArray(n) { i ->
                val u = uArr[i]
                rVals[i] - (rCoeffs[0] + rCoeffs[1] * u + rCoeffs[2] * u * u)
            }
            val gDetrended = DoubleArray(n) { i ->
                val u = uArr[i]
                gVals[i] - (gCoeffs[0] + gCoeffs[1] * u + gCoeffs[2] * u * u)
            }
            val bDetrended = DoubleArray(n) { i ->
                val u = uArr[i]
                bVals[i] - (bCoeffs[0] + bCoeffs[1] * u + bCoeffs[2] * u * u)
            }

            val eR = expectedList.map { it.first }.toDoubleArray()
            val eG = expectedList.map { it.second }.toDoubleArray()
            val eB = expectedList.map { it.third }.toDoubleArray()

            fun pearson(x: DoubleArray, y: DoubleArray): Double {
                var sumX = 0.0
                var sumY = 0.0
                val size = x.size
                if (size == 0) return 0.0
                for (i in 0 until size) {
                    sumX += x[i]
                    sumY += y[i]
                }
                val meanX = sumX / size
                val meanY = sumY / size

                var num = 0.0
                var denX = 0.0
                var denY = 0.0
                for (i in 0 until size) {
                    val dx = x[i] - meanX
                    val dy = y[i] - meanY
                    num += dx * dy
                    denX += dx * dx
                    denY += dy * dy
                }
                if (denX <= 1e-14 || denY <= 1e-14) return 0.0
                return num / (sqrt(denX) * sqrt(denY))
            }

            val corR = pearson(rDetrended, eR)
            val corG = pearson(gDetrended, eG)
            val corB = pearson(bDetrended, eB)

            val lagScore = (corR + corG + corB) / 3.0
            if (lagScore > bestScore) {
                bestScore = lagScore
            }
        }

        return if (bestScore == -2.0) 0.0 else bestScore
    }

    companion object {
        /** [count] colours, never the same twice in a row, each of the three used at least once when count >= 3. */
        fun random(count: Int = 6, random: Random = Random.Default): ColourChallenge {
            require(count > 0) { "count must be > 0" }
            val list = mutableListOf<Colour>()
            val allColours = Colour.entries
            if (count >= 3) {
                // Ensure each of the three used at least once, and never the same twice in a row
                // Let's build a valid sequence.
                while (true) {
                    list.clear()
                    var last: Colour? = null
                    for (i in 0 until count) {
                        val candidates = allColours.filter { it != last }
                        val next = candidates.random(random)
                        list.add(next)
                        last = next
                    }
                    // Check if RED, GREEN, BLUE are all present
                    if (list.contains(Colour.RED) && list.contains(Colour.GREEN) && list.contains(Colour.BLUE)) {
                        break
                    }
                }
            } else {
                var last: Colour? = null
                for (i in 0 until count) {
                    val candidates = allColours.filter { it != last }
                    val next = candidates.random(random)
                    list.add(next)
                    last = next
                }
            }
            return ColourChallenge(list)
        }

        /** Mean R, G, B of an interleaved RGB byte image (0..255 per channel) inside the box; null if the box is empty. */
        fun meanRgb(rgb: ByteArray, width: Int, height: Int, left: Int, top: Int, right: Int, bottom: Int): DoubleArray? {
            val l = left.coerceAtLeast(0)
            val t = top.coerceAtLeast(0)
            val r = right.coerceAtMost(width)
            val b = bottom.coerceAtMost(height)

            if (l >= r || t >= b) {
                return null
            }

            var sumR = 0.0
            var sumG = 0.0
            var sumB = 0.0
            var count = 0L

            for (y in t until b) {
                val rowOffset = y * width * 3
                for (x in l until r) {
                    val idx = rowOffset + x * 3
                    if (idx + 2 >= rgb.size) continue
                    val red = (rgb[idx].toInt() and 0xFF).toDouble()
                    val green = (rgb[idx + 1].toInt() and 0xFF).toDouble()
                    val blue = (rgb[idx + 2].toInt() and 0xFF).toDouble()
                    sumR += red
                    sumG += green
                    sumB += blue
                    count++
                }
            }

            if (count == 0L) {
                return null
            }

            return doubleArrayOf(sumR / count, sumG / count, sumB / count)
        }
    }
}
