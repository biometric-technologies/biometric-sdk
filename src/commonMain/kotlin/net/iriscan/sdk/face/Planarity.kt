package net.iriscan.sdk.face

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

object Planarity {
    /**
     * Least-squares homography that maps (ax[i], ay[i]) to (bx[i], by[i]), as 9 numbers in row-major order
     * with the last one equal to 1. Null when there are fewer than 4 points, the arrays differ in size,
     * or the points are degenerate (all on one line, or the system is singular).
     *
     * Like OpenCV's `findHomography` with method 0: a normalised linear fit, then (with more than 4 points) up
     * to 10 Levenberg-Marquardt steps that minimise the distances in the second image. The liveness threshold
     * was measured with OpenCV, and the linear fit alone leaves residuals a few percent larger.
     */
    fun homography(ax: DoubleArray, ay: DoubleArray, bx: DoubleArray, by: DoubleArray): DoubleArray? {
        val n = ax.size
        if (n < 4 || ay.size != n || bx.size != n || by.size != n) return null

        // 1. Normalise point set A (Hartley)
        var sumAx = 0.0
        var sumAy = 0.0
        for (i in 0 until n) {
            sumAx += ax[i]
            sumAy += ay[i]
        }
        val meanAx = sumAx / n
        val meanAy = sumAy / n

        var sumDistA = 0.0
        val normAx = DoubleArray(n)
        val normAy = DoubleArray(n)
        for (i in 0 until n) {
            normAx[i] = ax[i] - meanAx
            normAy[i] = ay[i] - meanAy
            sumDistA += sqrt(normAx[i] * normAx[i] + normAy[i] * normAy[i])
        }
        val meanDistA = sumDistA / n
        if (meanDistA < 1e-12) return null
        val scaleA = sqrt(2.0) / meanDistA

        for (i in 0 until n) {
            normAx[i] *= scaleA
            normAy[i] *= scaleA
        }

        // Ta = [ scaleA  0      -scaleA * meanAx ]
        //      [ 0       scaleA -scaleA * meanAy ]
        //      [ 0       0      1                ]
        val ta00 = scaleA
        val ta01 = 0.0
        val ta02 = -scaleA * meanAx
        val ta10 = 0.0
        val ta11 = scaleA
        val ta12 = -scaleA * meanAy
        val ta20 = 0.0
        val ta21 = 0.0
        val ta22 = 1.0

        // 2. Normalise point set B (Hartley)
        var sumBx = 0.0
        var sumBy = 0.0
        for (i in 0 until n) {
            sumBx += bx[i]
            sumBy += by[i]
        }
        val meanBx = sumBx / n
        val meanBy = sumBy / n

        var sumDistB = 0.0
        val normBx = DoubleArray(n)
        val normBy = DoubleArray(n)
        for (i in 0 until n) {
            normBx[i] = bx[i] - meanBx
            normBy[i] = by[i] - meanBy
            sumDistB += sqrt(normBx[i] * normBx[i] + normBy[i] * normBy[i])
        }
        val meanDistB = sumDistB / n
        if (meanDistB < 1e-12) return null
        val scaleB = sqrt(2.0) / meanDistB

        for (i in 0 until n) {
            normBx[i] *= scaleB
            normBy[i] *= scaleB
        }

        // Tb = [ scaleB  0      -scaleB * meanBx ]
        //      [ 0       scaleB -scaleB * meanBy ]
        //      [ 0       0      1                ]
        val tb00 = scaleB
        val tb01 = 0.0
        val tb02 = -scaleB * meanBx
        val tb10 = 0.0
        val tb11 = scaleB
        val tb12 = -scaleB * meanBy
        val tb20 = 0.0
        val tb21 = 0.0
        val tb22 = 1.0

        // 3. Build 8x8 normal equations (J^T J h = J^T r)
        val A = Array(8) { DoubleArray(8) }
        val b = DoubleArray(8)

        for (i in 0 until n) {
            val x = normAx[i]
            val y = normAy[i]
            val xp = normBx[i]
            val yp = normBy[i]

            // Row 1: h11 x + h12 y + h13 - h31 x xp - h32 y xp = xp
            val row1 = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -x * xp, -y * xp)
            val rhs1 = xp

            // Row 2: h21 x + h22 y + h23 - h31 x yp - h32 y yp = yp
            val row2 = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -x * yp, -y * yp)
            val rhs2 = yp

            for (r in 0 until 8) {
                b[r] += row1[r] * rhs1 + row2[r] * rhs2
                for (c in 0 until 8) {
                    A[r][c] += row1[r] * row1[c] + row2[r] * row2[c]
                }
            }
        }

        // Solve 8x8 linear system with Gaussian elimination with partial pivoting
        val hParams = solveLinearSystem(A, b) ?: return null

        // Hn in row-major order:
        // [ h11, h12, h13 ]
        // [ h21, h22, h23 ]
        // [ h31, h32, 1.0 ]
        val hn = doubleArrayOf(
            hParams[0], hParams[1], hParams[2],
            hParams[3], hParams[4], hParams[5],
            hParams[6], hParams[7], 1.0
        )

        // 4. Denormalize: H = inverse(Tb) * Hn * Ta
        // Inverse of Tb (since Tb is simple scale and translate):
        // Tb^-1 = [ 1/scaleB  0         meanBx ]
        //         [ 0         1/scaleB  meanBy ]
        //         [ 0         0         1      ]
        val invScaleB = 1.0 / scaleB
        val tbInv = doubleArrayOf(
            invScaleB, 0.0, meanBx,
            0.0, invScaleB, meanBy,
            0.0, 0.0, 1.0
        )

        // Multiply TbInv * Hn
        val tmp = doubleArrayOf(
            tbInv[0] * hn[0] + tbInv[1] * hn[3] + tbInv[2] * hn[6],
            tbInv[0] * hn[1] + tbInv[1] * hn[4] + tbInv[2] * hn[7],
            tbInv[0] * hn[2] + tbInv[1] * hn[5] + tbInv[2] * hn[8],

            tbInv[3] * hn[0] + tbInv[4] * hn[3] + tbInv[5] * hn[6],
            tbInv[3] * hn[1] + tbInv[4] * hn[4] + tbInv[5] * hn[7],
            tbInv[3] * hn[2] + tbInv[4] * hn[5] + tbInv[5] * hn[8],

            tbInv[6] * hn[0] + tbInv[7] * hn[3] + tbInv[8] * hn[6],
            tbInv[6] * hn[1] + tbInv[7] * hn[4] + tbInv[8] * hn[7],
            tbInv[6] * hn[2] + tbInv[7] * hn[5] + tbInv[8] * hn[8]
        )

        // Multiply (TbInv * Hn) * Ta
        val h = doubleArrayOf(
            tmp[0] * ta00 + tmp[1] * ta10 + tmp[2] * ta20,
            tmp[0] * ta01 + tmp[1] * ta11 + tmp[2] * ta21,
            tmp[0] * ta02 + tmp[1] * ta12 + tmp[2] * ta22,

            tmp[3] * ta00 + tmp[4] * ta10 + tmp[5] * ta20,
            tmp[3] * ta01 + tmp[4] * ta11 + tmp[5] * ta21,
            tmp[3] * ta02 + tmp[4] * ta12 + tmp[5] * ta22,

            tmp[6] * ta00 + tmp[7] * ta10 + tmp[8] * ta20,
            tmp[6] * ta01 + tmp[7] * ta11 + tmp[8] * ta21,
            tmp[6] * ta02 + tmp[7] * ta12 + tmp[8] * ta22
        )

        val h8 = h[8]
        if (abs(h8) < 1e-12) return null

        val result = DoubleArray(9)
        for (i in 0 until 9) {
            result[i] = h[i] / h8
        }
        return if (n > 4) refine(result, ax, ay, bx, by) else result
    }

    /** Levenberg-Marquardt on the 8 free entries of [h] (the last stays 1), minimising the squared distances. */
    private fun refine(h: DoubleArray, ax: DoubleArray, ay: DoubleArray, bx: DoubleArray, by: DoubleArray): DoubleArray {
        fun cost(p: DoubleArray): Double {
            var c = 0.0
            for (i in ax.indices) {
                val w = p[6] * ax[i] + p[7] * ay[i] + 1.0
                if (abs(w) < 1e-12) return Double.POSITIVE_INFINITY
                val dx = (p[0] * ax[i] + p[1] * ay[i] + p[2]) / w - bx[i]
                val dy = (p[3] * ax[i] + p[4] * ay[i] + p[5]) / w - by[i]
                c += dx * dx + dy * dy
            }
            return c
        }
        var p = h.copyOf()
        var c = cost(p)
        var lambda = 1e-3
        val jtj = Array(8) { DoubleArray(8) }
        val jtr = DoubleArray(8)
        val jx = DoubleArray(8)
        val jy = DoubleArray(8)
        repeat(10) {
            for (r in 0 until 8) {
                jtr[r] = 0.0
                jtj[r].fill(0.0)
            }
            for (i in ax.indices) {
                val w = p[6] * ax[i] + p[7] * ay[i] + 1.0
                val iw = 1.0 / w
                val xi = (p[0] * ax[i] + p[1] * ay[i] + p[2]) * iw
                val yi = (p[3] * ax[i] + p[4] * ay[i] + p[5]) * iw
                jx[0] = ax[i] * iw; jx[1] = ay[i] * iw; jx[2] = iw; jx[3] = 0.0; jx[4] = 0.0; jx[5] = 0.0
                jx[6] = -ax[i] * iw * xi; jx[7] = -ay[i] * iw * xi
                jy[0] = 0.0; jy[1] = 0.0; jy[2] = 0.0; jy[3] = ax[i] * iw; jy[4] = ay[i] * iw; jy[5] = iw
                jy[6] = -ax[i] * iw * yi; jy[7] = -ay[i] * iw * yi
                val ex = xi - bx[i]
                val ey = yi - by[i]
                for (r in 0 until 8) {
                    jtr[r] += jx[r] * ex + jy[r] * ey
                    for (q in 0 until 8) jtj[r][q] += jx[r] * jx[q] + jy[r] * jy[q]
                }
            }
            while (true) {
                val a = Array(8) { r -> DoubleArray(8) { q -> jtj[r][q] * (if (r == q) 1.0 + lambda else 1.0) } }
                val step = solveLinearSystem(a, DoubleArray(8) { -jtr[it] }) ?: return p
                val next = DoubleArray(9) { if (it < 8) p[it] + step[it] else 1.0 }
                val nc = cost(next)
                if (nc < c) {
                    p = next
                    c = nc
                    lambda = maxOf(lambda / 10, 1e-12)
                    break
                }
                lambda *= 10
                if (lambda > 1e12) return p
            }
        }
        return p
    }

    /**
     * Root mean square of the distances between (bx, by) and the points (ax, ay) mapped by the fitted
     * homography, divided by [scale] (the caller passes the distance between the eyes in pixels).
     * Null when [homography] is null or scale <= 0.
     */
    fun residual(ax: DoubleArray, ay: DoubleArray, bx: DoubleArray, by: DoubleArray, scale: Double): Double? {
        if (scale <= 0.0) return null
        val h = homography(ax, ay, bx, by) ?: return null
        val n = ax.size
        if (n == 0) return 0.0

        var sumSqDist = 0.0
        for (i in 0 until n) {
            val x = ax[i]
            val y = ay[i]
            val u = h[0] * x + h[1] * y + h[2]
            val v = h[3] * x + h[4] * y + h[5]
            val w = h[6] * x + h[7] * y + h[8]
            if (abs(w) < 1e-12) return null
            val px = u / w
            val py = v / w
            val dx = px - bx[i]
            val dy = py - by[i]
            sumSqDist += dx * dx + dy * dy
        }
        val rms = sqrt(sumSqDist / n)
        return rms / scale
    }

    /** ln(meshResidual) + ln(flowResidual); NaN when either is <= 0. Higher = less like a flat surface. */
    fun combinedScore(meshResidual: Double, flowResidual: Double): Double {
        if (meshResidual <= 0.0 || flowResidual <= 0.0) return Double.NaN
        return ln(meshResidual) + ln(flowResidual)
    }

    /**
     * Like [residual], but first removes a smooth warp from what the homography leaves: the residual of each
     * point is fitted by least squares with 1, x, y, x², y² and xy of the point's position (centred, in units of
     * [scale]), and the RMS of what remains is returned, divided by [scale].
     *
     * A print bent around an axis is a cylinder, not a plane: the homography leaves a residual that changes
     * slowly across the photo and could pass for depth. The smooth warp takes that away, while the local shape
     * of a face (the nose standing out from the cheeks) stays. The liveness score uses this on the face mesh
     * points; on points followed by their pixels the plain [residual] is kept, because a photo on a screen shows
     * up there as a surface too.
     *
     * Null when [homography] is null, scale <= 0, or there are fewer than 7 points.
     */
    fun bentResidual(ax: DoubleArray, ay: DoubleArray, bx: DoubleArray, by: DoubleArray, scale: Double): Double? {
        if (scale <= 0.0) return null
        val n = ax.size
        if (n < 7) return null
        val h = homography(ax, ay, bx, by) ?: return null
        val rx = DoubleArray(n)
        val ry = DoubleArray(n)
        var cx = 0.0
        var cy = 0.0
        for (i in 0 until n) {
            val w = h[6] * ax[i] + h[7] * ay[i] + h[8]
            if (abs(w) < 1e-12) return null
            rx[i] = bx[i] - (h[0] * ax[i] + h[1] * ay[i] + h[2]) / w
            ry[i] = by[i] - (h[3] * ax[i] + h[4] * ay[i] + h[5]) / w
            cx += ax[i]
            cy += ay[i]
        }
        cx /= n
        cy /= n
        val terms = 6
        val ata = Array(terms) { DoubleArray(terms) }
        val atx = DoubleArray(terms)
        val aty = DoubleArray(terms)
        val row = DoubleArray(terms)
        for (i in 0 until n) {
            smoothTerms((ax[i] - cx) / scale, (ay[i] - cy) / scale, row)
            for (r in 0 until terms) {
                atx[r] += row[r] * rx[i]
                aty[r] += row[r] * ry[i]
                for (c in 0 until terms) ata[r][c] += row[r] * row[c]
            }
        }
        val kx = solveLinearSystem(ata, atx) ?: return null
        val ky = solveLinearSystem(ata, aty) ?: return null
        var sum = 0.0
        for (i in 0 until n) {
            smoothTerms((ax[i] - cx) / scale, (ay[i] - cy) / scale, row)
            var fx = 0.0
            var fy = 0.0
            for (r in 0 until terms) {
                fx += kx[r] * row[r]
                fy += ky[r] * row[r]
            }
            val dx = rx[i] - fx
            val dy = ry[i] - fy
            sum += dx * dx + dy * dy
        }
        return sqrt(sum / n) / scale
    }

    private fun smoothTerms(x: Double, y: Double, out: DoubleArray) {
        out[0] = 1.0
        out[1] = x
        out[2] = y
        out[3] = x * x
        out[4] = y * y
        out[5] = x * y
    }

    private fun solveLinearSystem(A: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = b.size
        // Augmented matrix
        val M = Array(n) { r -> DoubleArray(n + 1) }
        for (r in 0 until n) {
            for (c in 0 until n) {
                M[r][c] = A[r][c]
            }
            M[r][n] = b[r]
        }

        for (col in 0 until n) {
            // Find pivot
            var pivotRow = col
            var maxVal = abs(M[col][col])
            for (r in col + 1 until n) {
                val v = abs(M[r][col])
                if (v > maxVal) {
                    maxVal = v
                    pivotRow = r
                }
            }

            if (maxVal < 1e-12) return null

            if (pivotRow != col) {
                val temp = M[col]
                M[col] = M[pivotRow]
                M[pivotRow] = temp
            }

            // Elimination
            for (r in col + 1 until n) {
                val factor = M[r][col] / M[col][col]
                M[r][col] = 0.0
                for (c in col + 1..n) {
                    M[r][c] -= factor * M[col][c]
                }
            }
        }

        // Back substitution
        val x = DoubleArray(n)
        for (r in n - 1 downTo 0) {
            var sum = M[r][n]
            for (c in r + 1 until n) {
                sum -= M[r][c] * x[c]
            }
            val diag = M[r][r]
            if (abs(diag) < 1e-12) return null
            x[r] = sum / diag
        }
        return x
    }
}
