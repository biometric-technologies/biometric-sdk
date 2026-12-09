package net.iriscan.sdk.face.impl

import kotlin.math.*

internal object ParallaxLiveness {

    fun homography(a: DoubleArray, b: DoubleArray): DoubleArray? {
        if (a.size != b.size || a.size < 8 || a.size % 2 != 0) return null
        for (v in a) {
            if (v.isNaN()) return null
        }
        for (v in b) {
            if (v.isNaN()) return null
        }
        val n = a.size / 2

        // Translate each set to zero mean and scale so the mean distance from the origin is sqrt(2)
        var meanAX = 0.0
        var meanAY = 0.0
        for (i in 0 until n) {
            meanAX += a[2 * i]
            meanAY += a[2 * i + 1]
        }
        meanAX /= n
        meanAY /= n

        var meanBX = 0.0
        var meanBY = 0.0
        for (i in 0 until n) {
            meanBX += b[2 * i]
            meanBY += b[2 * i + 1]
        }
        meanBX /= n
        meanBY /= n

        var sumDistA = 0.0
        val centeredAX = DoubleArray(n)
        val centeredAY = DoubleArray(n)
        for (i in 0 until n) {
            val cx = a[2 * i] - meanAX
            val cy = a[2 * i + 1] - meanAY
            centeredAX[i] = cx
            centeredAY[i] = cy
            sumDistA += sqrt(cx * cx + cy * cy)
        }
        val meanDistA = sumDistA / n
        if (meanDistA == 0.0) return null
        val scaleA = sqrt(2.0) / meanDistA

        var sumDistB = 0.0
        val centeredBX = DoubleArray(n)
        val centeredBY = DoubleArray(n)
        for (i in 0 until n) {
            val cx = b[2 * i] - meanBX
            val cy = b[2 * i + 1] - meanBY
            centeredBX[i] = cx
            centeredBY[i] = cy
            sumDistB += sqrt(cx * cx + cy * cy)
        }
        val meanDistB = sumDistB / n
        if (meanDistB == 0.0) return null
        val scaleB = sqrt(2.0) / meanDistB

        // Build 2n x 9 matrix ATA (9 x 9 normal matrix)
        // For each point i, two rows in A:
        // row 1: [-x, -y, -1, 0, 0, 0, x*x', y*x', x'] (where x,y are normalized coords of a, x' is normalized x of b)
        // Actually standard DLT rows for point (x, y) mapping to (x', y'):
        // -x  -y  -1   0   0   0   x*x'  y*x'  x'
        //  0   0   0  -x  -y  -1   x*y'  y*y'  y'
        // Let's check signs/constants:
        // H * [x, y, 1]^T ~ [x', y', 1]^T
        // h0*x + h1*y + h2 - x'*(h6*x + h7*y + h8) = 0
        // h3*x + h4*y + h5 - y'*(h6*x + h7*y + h8) = 0
        // So coefficients for [h0, h1, h2, h3, h4, h5, h6, h7, h8]:
        // row 1: [ -x, -y, -1,  0,  0,  0,  x*x',  y*x',  x' ]
        // row 2: [  0,  0,  0, -x, -y, -1,  x*y',  y*y',  y' ]
        // Let's accumulate ATA (9 x 9 symmetric matrix)
        val ata = Array(9) { DoubleArray(9) }
        for (i in 0 until n) {
            val x = centeredAX[i] * scaleA
            val y = centeredAY[i] * scaleA
            val xp = centeredBX[i] * scaleB
            val yp = centeredBY[i] * scaleB

            val r1 = doubleArrayOf(-x, -y, -1.0, 0.0, 0.0, 0.0, x * xp, y * xp, xp)
            val r2 = doubleArrayOf(0.0, 0.0, 0.0, -x, -y, -1.0, x * yp, y * yp, yp)

            for (r in 0..8) {
                val v1 = r1[r]
                val v2 = r2[r]
                for (c in r..8) {
                    ata[r][c] += v1 * r1[c] + v2 * r2[c]
                }
            }
        }
        for (r in 0..8) {
            for (c in 0 until r) {
                ata[r][c] = ata[c][r]
            }
        }

        // Take eigenvector of ATA with smallest eigenvalue (cyclic Jacobi eigenvalue method)
        val hNorm = symmetricEigenvectorSmallest(ata) ?: return null

        // Undo normalization: H = T_B^{-1} * H_norm * T_A
        // T_A = [ scaleA  0      -scaleA * meanAX ]
        //       [ 0       scaleA -scaleA * meanAY ]
        //       [ 0       0      1                ]
        // T_B^{-1} = [ 1/scaleB  0         meanBX ]
        //            [ 0         1/scaleB  meanBY ]
        //            [ 0         0         1      ]
        // Let's compute 3x3 matrix multiplication: H = inv(T_B) * H_norm * T_A
        val hMat = Array(3) { DoubleArray(3) }
        var idx = 0
        for (r in 0..2) {
            for (c in 0..2) {
                hMat[r][c] = hNorm[idx++]
            }
        }

        // T_A matrix:
        // [ scaleA, 0, -scaleA * meanAX ]
        // [ 0, scaleA, -scaleA * meanAY ]
        // [ 0, 0, 1 ]
        val ta = arrayOf(
            doubleArrayOf(scaleA, 0.0, -scaleA * meanAX),
            doubleArrayOf(0.0, scaleA, -scaleA * meanAY),
            doubleArrayOf(0.0, 0.0, 1.0)
        )

        // inv(T_B) matrix:
        // [ 1/scaleB, 0, meanBX ]
        // [ 0, 1/scaleB, meanBY ]
        // [ 0, 0, 1 ]
        val invTb = arrayOf(
            doubleArrayOf(1.0 / scaleB, 0.0, meanBX),
            doubleArrayOf(0.0, 1.0 / scaleB, meanBY),
            doubleArrayOf(0.0, 0.0, 1.0)
        )

        // H_norm * T_A
        val temp = Array(3) { DoubleArray(3) }
        for (r in 0..2) {
            for (c in 0..2) {
                var sum = 0.0
                for (k in 0..2) {
                    sum += hMat[r][k] * ta[k][c]
                }
                temp[r][c] = sum
            }
        }

        // inv(T_B) * temp
        val H = DoubleArray(9)
        idx = 0
        for (r in 0..2) {
            for (c in 0..2) {
                var sum = 0.0
                for (k in 0..2) {
                    sum += invTb[r][k] * temp[k][c]
                }
                H[idx++] = sum
            }
        }

        // Check if H is singular or has NaN/Infinite values
        for (v in H) {
            if (v.isNaN() || v.isInfinite()) return null
        }
        val h8 = H[8]
        if (h8 == 0.0 || h8.isNaN()) return null

        // Scale so that H[8] = 1 (or check determinacy)
        // Actually, if h8 != 0, dividing by h8 is standard.
        for (i in 0..8) {
            H[i] /= h8
        }

        // Verify determinant or invertibility / non-singularity
        val det = H[0] * (H[4] * H[8] - H[5] * H[7]) -
                H[1] * (H[3] * H[8] - H[5] * H[6]) +
                H[2] * (H[3] * H[7] - H[4] * H[6])
        if (abs(det) < 1e-12 || det.isNaN()) return null

        return H
    }

    private fun symmetricEigenvectorSmallest(a: Array<DoubleArray>): DoubleArray? {
        val n = 9
        // Copy matrix
        val matrix = Array(n) { r -> DoubleArray(n) { c -> a[r][c] } }
        // V accumulates eigenvectors (initially identity)
        val v = Array(n) { r -> DoubleArray(n) { c -> if (r == c) 1.0 else 0.0 } }

        val maxSweeps = 100
        for (sweep in 0 until maxSweeps) {
            // Check off-diagonal norm
            var off = 0.0
            for (r in 0 until n) {
                for (c in r + 1 until n) {
                    off += matrix[r][c] * matrix[r][c]
                }
            }
            if (off < 1e-18) break

            for (p in 0 until n) {
                for (q in p + 1 until n) {
                    val g = 100.0 * abs(matrix[p][q])
                    if (sweep > 4 && abs(matrix[p][p]) + g == abs(matrix[p][p]) &&
                        abs(matrix[q][q]) + g == abs(matrix[q][q])) {
                        matrix[p][q] = 0.0
                    } else if (abs(matrix[p][q]) > 1e-14) {
                        val h = matrix[q][q] - matrix[p][p]
                        val t = if (abs(h) + abs(matrix[p][q]) == abs(h)) {
                            matrix[p][q] / h
                        } else {
                            val theta = 0.5 * h / matrix[p][q]
                            var st = 1.0 / (abs(theta) + sqrt(1.0 + theta * theta))
                            if (theta < 0.0) st = -st
                            st
                        }
                        val c = 1.0 / sqrt(1.0 + t * t)
                        val s = t * c
                        val tau = s / (1.0 + c)
                        val thresh = matrix[p][q]
                        matrix[p][q] = 0.0
                        val app = matrix[p][p]
                        val aqq = matrix[q][q]
                        matrix[p][p] = app - t * thresh
                        matrix[q][q] = aqq + t * thresh
                        val api = matrix[p][p] // placeholder

                        for (i in 0 until n) {
                            if (i != p && i != q) {
                                val aip = matrix[i][p]
                                val aiq = matrix[i][q]
                                matrix[i][p] = aip - s * (aiq + tau * aip)
                                matrix[p][i] = matrix[i][p]
                                matrix[i][q] = aiq + s * (aip - tau * aiq)
                                matrix[q][i] = matrix[i][q]
                            }
                        }

                        for (i in 0 until n) {
                            val vip = v[i][p]
                            val viq = v[i][q]
                            v[i][p] = vip - s * (viq + tau * vip)
                            v[i][q] = viq + s * (vip - tau * viq)
                        }
                    }
                }
            }
        }

        // Find eigenvalue with smallest absolute value (or smallest algebraic value)
        var minEval = Double.MAX_VALUE
        var minIdx = 0
        for (i in 0 until n) {
            val eval = matrix[i][i]
            if (eval < minEval) {
                minEval = eval
                minIdx = i
            }
        }

        if (minEval.isNaN()) return null

        val res = DoubleArray(n)
        for (i in 0 until n) {
            res[i] = v[i][minIdx]
        }
        return res
    }

    fun parallaxScore(a: DoubleArray, b: DoubleArray, depth: DoubleArray, scale: Double): Double {
        if (a.size < 16 || a.size != b.size || a.size != depth.size * 2 || scale <= 0.0) return 0.0
        for (v in a) if (v.isNaN()) return 0.0
        for (v in b) if (v.isNaN()) return 0.0
        for (v in depth) if (v.isNaN()) return 0.0

        val n = a.size / 2
        if (n < 8) return 0.0

        val H = homography(a, b) ?: return 0.0

        // Map a through H, residual r = (b - mapped) / scale (2D per point)
        val rX = DoubleArray(n)
        val rY = DoubleArray(n)

        for (i in 0 until n) {
            val ax = a[2 * i]
            val ay = a[2 * i + 1]
            val bx = b[2 * i]
            val by = b[2 * i + 1]

            val denom = H[6] * ax + H[7] * ay + H[8]
            if (denom == 0.0 || denom.isNaN()) return 0.0
            val mx = (H[0] * ax + H[1] * ay + H[2]) / denom
            val my = (H[3] * ax + H[4] * ay + H[5]) / denom

            rX[i] = (bx - mx) / scale
            rY[i] = (by - my) / scale
        }

        // Mean-centered residuals covariance (2 x 2)
        var meanRX = 0.0
        var meanRY = 0.0
        for (i in 0 until n) {
            meanRX += rX[i]
            meanRY += rY[i]
        }
        meanRX /= n
        meanRY /= n

        var covXX = 0.0
        var covXY = 0.0
        var covYY = 0.0
        for (i in 0 until n) {
            val dx = rX[i] - meanRX
            val dy = rY[i] - meanRY
            covXX += dx * dx
            covXY += dx * dy
            covYY += dy * dy
        }
        covXX /= n
        covXY /= n
        covYY /= n

        // Principal direction t: largest-eigenvalue eigenvector of their 2 x 2 covariance, closed form
        // Cov matrix C = [covXX covXY; covXY covYY]
        // Eigenvalues of 2x2: tr = covXX + covYY, det = covXX * covYY - covXY^2
        // lambda = (tr + sqrt(tr^2 - 4*det)) / 2
        val tr = covXX + covYY
        val detCov = covXX * covYY - covXY * covXY
        val disc = max(0.0, tr * tr - 4.0 * detCov)
        val lambda1 = (tr + sqrt(disc)) / 2.0

        val tx: Double
        val ty: Double
        if (abs(covXY) > 1e-14) {
            // C - lambda1 * I = [covXX - lambda1, covXY; covXY, covYY - lambda1]
            // Eigenvector [tx, ty]^T satisfies (C - lambda1*I)t = 0 => covXY * ty + (covXX - lambda1) * tx = 0
            tx = 1.0
            ty = -(covXX - lambda1) / covXY
        } else {
            // Diagonal matrix or zero covariance
            if (covXX >= covYY) {
                tx = 1.0
                ty = 0.0
            } else {
                tx = 0.0
                ty = 1.0
            }
        }
        val tNorm = sqrt(tx * tx + ty * ty)
        if (tNorm == 0.0) return 0.0
        val unitTx = tx / tNorm
        val unitTy = ty / tNorm

        // d_i = r_i · t (using unit vector t)
        val d = DoubleArray(n)
        for (i in 0 until n) {
            val cx = rX[i] - meanRX
            val cy = rY[i] - meanRY
            d[i] = cx * unitTx + cy * unitTy
        }

        // x_i, y_i = point i of a minus the mean of a, divided by scale
        var meanAX = 0.0
        var meanAY = 0.0
        for (i in 0 until n) {
            meanAX += a[2 * i]
            meanAY += a[2 * i + 1]
        }
        meanAX /= n
        meanAY /= n

        val xNorm = DoubleArray(n)
        val yNorm = DoubleArray(n)
        for (i in 0 until n) {
            xNorm[i] = (a[2 * i] - meanAX) / scale
            yNorm[i] = (a[2 * i + 1] - meanAY) / scale
        }

        // Remove from both d and depth their least-squares fit on the basis 1, x, y, x^2, y^2, xy
        // Basis functions: phi_0 = 1, phi_1 = x, phi_2 = y, phi_3 = x^2, phi_4 = y^2, phi_5 = x*y
        val numBasis = 6
        val z = DoubleArray(n) { i -> depth[i] }

        val dp = removeLeastSquaresFit(d, xNorm, yNorm, numBasis, n)
        val zp = removeLeastSquaresFit(z, xNorm, yNorm, numBasis, n)

        // return |Σ d'·z'| / (‖d'‖ ‖z'‖), absolute correlation of the two residual vectors, in [0, 1]
        var dot = 0.0
        var normD = 0.0
        var normZ = 0.0
        for (i in 0 until n) {
            dot += dp[i] * zp[i]
            normD += dp[i] * dp[i]
            normZ += zp[i] * zp[i]
        }

        if (normD == 0.0 || normZ == 0.0) return 0.0
        return abs(dot) / (sqrt(normD) * sqrt(normZ))
    }

    private fun removeLeastSquaresFit(values: DoubleArray, x: DoubleArray, y: DoubleArray, numBasis: Int, n: Int): DoubleArray {
        // Build normal equations: (B^T * B) * c = B^T * values
        val ata = Array(numBasis) { DoubleArray(numBasis) }
        val atv = DoubleArray(numBasis)

        for (i in 0 until n) {
            val xi = x[i]
            val yi = y[i]
            val xi2 = xi * xi
            val yi2 = yi * yi
            val xyi = xi * yi

            val phi = doubleArrayOf(1.0, xi, yi, xi2, yi2, xyi)
            val v = values[i]

            for (r in 0 until numBasis) {
                atv[r] += phi[r] * v
                for (c in r until numBasis) {
                    ata[r][c] += phi[r] * phi[c]
                }
            }
        }

        for (r in 0 until numBasis) {
            for (c in 0 until r) {
                ata[r][c] = ata[c][r]
            }
        }

        // Solve ATA * c = atv using Gaussian elimination with partial pivoting
        val c = solveLinearSystem(ata, atv, numBasis) ?: DoubleArray(numBasis)

        // Residuals = values - B * c
        val res = DoubleArray(n)
        for (i in 0 until n) {
            val xi = x[i]
            val yi = y[i]
            val xi2 = xi * xi
            val yi2 = yi * yi
            val xyi = xi * yi

            val phi = doubleArrayOf(1.0, xi, yi, xi2, yi2, xyi)
            var fit = 0.0
            for (k in 0 until numBasis) {
                fit += phi[k] * c[k]
            }
            res[i] = values[i] - fit
        }
        return res
    }

    private fun solveLinearSystem(mat: Array<DoubleArray>, rhs: DoubleArray, dim: Int): DoubleArray? {
        val a = Array(dim) { r -> DoubleArray(dim) { c -> mat[r][c] } }
        val b = DoubleArray(dim) { i -> rhs[i] }

        for (i in 0 until dim) {
            // Pivot selection
            var maxRow = i
            var maxVal = abs(a[i][i])
            for (k in i + 1 until dim) {
                val v = abs(a[k][i])
                if (v > maxVal) {
                    maxVal = v
                    maxRow = k
                }
            }

            if (maxVal < 1e-14) return null

            if (maxRow != i) {
                val tempA = a[i]; a[i] = a[maxRow]; a[maxRow] = tempA
                val tempB = b[i]; b[i] = b[maxRow]; b[maxRow] = tempB
            }

            // Elimination
            for (k in i + 1 until dim) {
                val factor = a[k][i] / a[i][i]
                b[k] -= factor * b[i]
                for (j in i until dim) {
                    a[k][j] -= factor * a[i][j]
                }
            }
        }

        // Back substitution
        val x = DoubleArray(dim)
        for (i in dim - 1 downTo 0) {
            var sum = b[i]
            for (j in i + 1 until dim) {
                sum -= a[i][j] * x[j]
            }
            val diag = a[i][i]
            if (diag == 0.0 || diag.isNaN()) return null
            x[i] = sum / diag
        }
        return x
    }
}
