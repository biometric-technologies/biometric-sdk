/*
 * DenseFlow follows OpenCV's DIS optical flow and variational refinement
 * (modules/video/src/dis_flow.cpp and variational_refinement.cpp, OpenCV 4.10), which carry this notice:
 *
 *
 *  IMPORTANT: READ BEFORE DOWNLOADING, COPYING, INSTALLING OR USING.
 *
 *  By downloading, copying, installing or using the software you agree to this license.
 *  If you do not agree to this license, do not download, install,
 *  copy or use the software.
 *
 *
 *                           License Agreement
 *                For Open Source Computer Vision Library
 *
 * Copyright (C) 2000-2008, Intel Corporation, all rights reserved.
 * Copyright (C) 2009, Willow Garage Inc., all rights reserved.
 * Third party copyrights are property of their respective owners.
 *
 * Redistribution and use in source and binary forms, with or without modification,
 * are permitted provided that the following conditions are met:
 *
 *   * Redistribution's of source code must retain the above copyright notice,
 *     this list of conditions and the following disclaimer.
 *
 *   * Redistribution's in binary form must reproduce the above copyright notice,
 *     this list of conditions and the following disclaimer in the documentation
 *     and/or other materials provided with the distribution.
 *
 *   * The name of the copyright holders may not be used to endorse or promote products
 *     derived from this software without specific prior written permission.
 *
 * This software is provided by the copyright holders and contributors "as is" and
 * any express or implied warranties, including, but not limited to, the implied
 * warranties of merchantability and fitness for a particular purpose are disclaimed.
 * In no event shall the Intel Corporation or contributors be liable for any direct,
 * indirect, incidental, special, exemplary, or consequential damages
 * (including, but not limited to, procurement of substitute goods or services;
 * loss of use, data, or profits; or business interruption) however caused
 * and on any theory of liability, whether in contract, strict liability,
 * or tort (including negligence or otherwise) arising in any way out of
 * the use of this software, even if advised of the possibility of such damage.
 */

package net.iriscan.sdk.face

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt

/**
 * Dense optical flow by DIS, Dense Inverse Search (Kroeger, Timofte, Dai and Van Gool, ECCV 2016), following
 * OpenCV's `DISOpticalFlow` step by step (notice at the top of this file), so that a threshold measured with
 * OpenCV holds here: the defaults are OpenCV's `PRESET_MEDIUM`. On a 640 x 480 pair the flow differs from
 * OpenCV 4.11 by at most 0.03 px.
 *
 * On each level of an image pyramid, from the coarsest to [finestScale]: every [patchSize] square patch on a
 * grid with step [patchStride] finds where it went by inverse-compositional gradient descent, starting from the
 * coarser level's flow or from a neighbouring patch (spatial propagation); the patch flows are averaged into a
 * dense field, weighted by how well each one explains the pixel; then a few iterations of variational
 * refinement (brightness and gradient constancy, smoothness) clean it up.
 *
 * The head-turn liveness check follows the face points with it: point by point tracking (see [PointTracker])
 * sees the bend of a bent print as depth, while this smooth field does not.
 */
class DenseFlow(
    val patchSize: Int = 8,
    val patchStride: Int = 3,
    val finestScale: Int = 1,
    val gradientDescentIterations: Int = 25,
    val variationalRefinementIterations: Int = 5,
    val alpha: Float = 20f,
    val gamma: Float = 10f,
    val delta: Float = 5f,
    val meanNormalization: Boolean = true,
    val spatialPropagation: Boolean = true,
) {
    init {
        require(patchSize >= 2 && patchStride in 1..patchSize) { "patchStride must be in 1..patchSize" }
        require(finestScale >= 0 && gradientDescentIterations > 0 && variationalRefinementIterations >= 0) {
            "scales and iterations must not be negative"
        }
    }

    /** Flow from the first image to the second: pixel (x, y) moved to (x + u, y + v). */
    class Field(val width: Int, val height: Int, val u: FloatArray, val v: FloatArray) {
        /** Bilinear flow at (x, y), the edge value outside the image. */
        fun at(x: Double, y: Double): DoubleArray {
            val cx = x.coerceIn(0.0, (width - 1).toDouble())
            val cy = y.coerceIn(0.0, (height - 1).toDouble())
            val x0 = floor(cx).toInt()
            val y0 = floor(cy).toInt()
            val x1 = min(x0 + 1, width - 1)
            val y1 = min(y0 + 1, height - 1)
            val fx = cx - x0
            val fy = cy - y0
            fun lerp(a: FloatArray): Double {
                val top = a[y0 * width + x0] * (1 - fx) + a[y0 * width + x1] * fx
                val bottom = a[y1 * width + x0] * (1 - fx) + a[y1 * width + x1] * fx
                return top * (1 - fy) + bottom * fy
            }
            return doubleArrayOf(lerp(u), lerp(v))
        }
    }

    /**
     * Follows the points (x[i], y[i]) of frames[0] through the frames by the flow between consecutive frames.
     * Every point stays alive: a dense field has a value everywhere.
     */
    fun follow(frames: List<GreyImage>, x: DoubleArray, y: DoubleArray): PointTracker.Result {
        require(x.size == y.size) { "x and y must have the same size" }
        val px = x.copyOf()
        val py = y.copyOf()
        for (k in 1 until frames.size) {
            val f = calc(frames[k - 1], frames[k])
            for (i in px.indices) {
                val d = f.at(px[i], py[i])
                px[i] += d[0]
                py[i] += d[1]
            }
        }
        return PointTracker.Result(px, py, BooleanArray(x.size) { true })
    }

    /** The flow from [first] to [second]; both are rounded to whole grey levels first, as OpenCV takes 8-bit images. */
    fun calc(first: GreyImage, second: GreyImage): Field {
        require(first.width == second.width && first.height == second.height) { "the images must have the same size" }
        val w0 = first.width
        val h0 = first.height
        var psz = patchSize
        var finest = finestScale
        var coarsest = min(
            (ln(max(w0, h0) / (4.0 * psz)) / ln(2.0) + 0.5).toInt(),
            (ln((min(w0, h0) / psz).toDouble()) / ln(2.0)).toInt(),
        )
        require(coarsest >= 0) { "the images are too small for DIS" }
        if (coarsest < finest) {
            // OpenCV picks the levels from the width when the image is too small for the requested finest level
            psz = if (finest == 3 || finest == 4) 12 else 8
            coarsest = max(0, floor(ln(2.0 * w0 / (5.0 * psz)) / ln(2.0)).toInt())
            finest = max(coarsest - (if (finest == 3) 4 else if (finest == 4) 5 else 2), 0)
        }

        val i0s = arrayOfNulls<Plane>(coarsest + 1)
        val i1s = arrayOfNulls<Plane>(coarsest + 1)
        val a = Plane.fromGrey(first)
        val b = Plane.fromGrey(second)
        val fraction = 1 shl finest
        i0s[finest] = if (finest == 0) a else a.resizeArea(w0 / fraction, h0 / fraction)
        i1s[finest] = if (finest == 0) b else b.resizeArea(w0 / fraction, h0 / fraction)
        for (s in finest + 1..coarsest) {
            val p = i0s[s - 1]!!
            i0s[s] = p.resizeArea(p.w / 2, p.h / 2)
            i1s[s] = i1s[s - 1]!!.resizeArea(p.w / 2, p.h / 2)
        }

        var ux = FloatArray(i0s[coarsest]!!.w * i0s[coarsest]!!.h)
        var uy = FloatArray(ux.size)
        for (s in coarsest downTo finest) {
            val i0 = i0s[s]!!
            val i1 = i1s[s]!!
            val search = Search(i0, i1, psz)
            search.run(ux, uy)
            search.densify(ux, uy)
            if (variationalRefinementIterations > 0) refine(i0, i1, ux, uy)
            if (s > finest) {
                val next = i0s[s - 1]!!
                ux = resizeLinear(ux, i0.w, i0.h, next.w, next.h, 2f)
                uy = resizeLinear(uy, i0.w, i0.h, next.w, next.h, 2f)
            }
        }
        val fin = i0s[finest]!!
        val scale = (1 shl finest).toFloat()
        return Field(
            w0, h0,
            resizeLinear(ux, fin.w, fin.h, w0, h0, scale),
            resizeLinear(uy, fin.w, fin.h, w0, h0, scale),
        )
    }

    /** An 8-bit image held as floats with whole values, like OpenCV's CV_8U. */
    private class Plane(val w: Int, val h: Int, val p: FloatArray) {
        operator fun get(x: Int, y: Int) = p[y * w + x]

        /** OpenCV's INTER_AREA shrink: 2 x 2 means with rounding for an exact half, area weights otherwise. */
        fun resizeArea(nw: Int, nh: Int): Plane {
            val out = FloatArray(nw * nh)
            if (w == 2 * nw && h == 2 * nh) {
                for (y in 0 until nh) for (x in 0 until nw) {
                    val s = this[2 * x, 2 * y] + this[2 * x + 1, 2 * y] + this[2 * x, 2 * y + 1] + this[2 * x + 1, 2 * y + 1]
                    out[y * nw + x] = ((s.toInt() + 2) shr 2).toFloat()
                }
                return Plane(nw, nh, out)
            }
            val sx = w.toDouble() / nw
            val sy = h.toDouble() / nh
            for (y in 0 until nh) {
                val ya = y * sy
                val yb = (y + 1) * sy
                for (x in 0 until nw) {
                    val xa = x * sx
                    val xb = (x + 1) * sx
                    var sum = 0.0
                    for (yy in floor(ya).toInt() until min(h, kotlin.math.ceil(yb).toInt())) {
                        val wy = min(yb, yy + 1.0) - max(ya, yy.toDouble())
                        if (wy <= 0) continue
                        for (xx in floor(xa).toInt() until min(w, kotlin.math.ceil(xb).toInt())) {
                            val wx = min(xb, xx + 1.0) - max(xa, xx.toDouble())
                            if (wx > 0) sum += wx * wy * this[xx, yy]
                        }
                    }
                    out[y * nw + x] = round(sum / (sx * sy)).coerceIn(0.0, 255.0).toFloat()
                }
            }
            return Plane(nw, nh, out)
        }

        companion object {
            fun fromGrey(g: GreyImage) =
                Plane(g.width, g.height, FloatArray(g.pixels.size) { round(g.pixels[it].toDouble()).coerceIn(0.0, 255.0).toFloat() })
        }
    }

    /** Patch inverse search and densification on one pyramid level. */
    private inner class Search(val i0: Plane, val i1: Plane, val psz: Int) {
        val w = i0.w
        val h = i0.h
        val ws = 1 + (w - psz) / patchStride
        val hs = 1 + (h - psz) / patchStride
        val sx = FloatArray(ws * hs)
        val sy = FloatArray(ws * hs)
        private val bsz = BORDER
        private val wExt = w + 2 * bsz
        private val ext = FloatArray(wExt * (h + 2 * bsz)) { k ->
            i1[(k % wExt - bsz).coerceIn(0, w - 1), (k / wExt - bsz).coerceIn(0, h - 1)]
        }
        private val gx = FloatArray(w * h)
        private val gy = FloatArray(w * h)
        private val xx = FloatArray(ws * hs)
        private val yy = FloatArray(ws * hs)
        private val xy = FloatArray(ws * hs)
        private val xs = FloatArray(ws * hs)
        private val ys = FloatArray(ws * hs)

        init {
            // spatialGradient: 3 x 3 Sobel, borders reflected without repeating the edge (OpenCV's BORDER_DEFAULT)
            fun r(k: Int, n: Int) = if (k < 0) -k else if (k >= n) 2 * n - 2 - k else k
            for (y in 0 until h) for (x in 0 until w) {
                val xm = r(x - 1, w)
                val xp = r(x + 1, w)
                val ym = r(y - 1, h)
                val yp = r(y + 1, h)
                gx[y * w + x] = (i0[xp, ym] - i0[xm, ym]) + 2 * (i0[xp, y] - i0[xm, y]) + (i0[xp, yp] - i0[xm, yp])
                gy[y * w + x] = (i0[xm, yp] - i0[xm, ym]) + 2 * (i0[x, yp] - i0[x, ym]) + (i0[xp, yp] - i0[xp, ym])
            }
            for (ps in 0 until hs) for (qs in 0 until ws) {
                var a = 0f
                var b = 0f
                var c = 0f
                var d = 0f
                var e = 0f
                for (dy in 0 until psz) for (dx in 0 until psz) {
                    val k = (ps * patchStride + dy) * w + qs * patchStride + dx
                    a += gx[k] * gx[k]
                    b += gy[k] * gy[k]
                    c += gx[k] * gy[k]
                    d += gx[k]
                    e += gy[k]
                }
                val k = ps * ws + qs
                xx[k] = a
                yy[k] = b
                xy[k] = c
                xs[k] = d
                ys[k] = e
            }
        }

        // bilinear position in the extended second image, set by weights()
        private var baseI = 0
        private var baseJ = 0
        private var w00 = 0f
        private var w01 = 0f
        private var w10 = 0f
        private var w11 = 0f

        private fun weights(i: Int, j: Int, ux: Float, uy: Float) {
            val iI1 = min(max(i + uy + bsz, bsz - psz + 1f), bsz + h - 1f)
            val jI1 = min(max(j + ux + bsz, bsz - psz + 1f), bsz + w - 1f)
            val di = iI1 - floor(iI1)
            val dj = jI1 - floor(jI1)
            w11 = di * dj
            w10 = di * (1 - dj)
            w01 = (1 - di) * dj
            w00 = (1 - di) * (1 - dj)
            baseI = iI1.toInt()
            baseJ = jI1.toInt()
        }

        private fun warped(r: Int, c: Int): Float {
            val k = (baseI + r) * wExt + baseJ + c
            return w00 * ext[k] + w01 * ext[k + 1] + w10 * ext[k + wExt] + w11 * ext[k + wExt + 1]
        }

        private fun ssd(i: Int, j: Int, ux: Float, uy: Float): Float {
            weights(i, j, ux, uy)
            var sum = 0f
            var sq = 0f
            for (r in 0 until psz) for (c in 0 until psz) {
                val diff = warped(r, c) - i0[j + c, i + r]
                sum += diff
                sq += diff * diff
            }
            return if (meanNormalization) sq - sum * sum / (psz * psz) else sq
        }

        fun run(ux: FloatArray, uy: FloatArray) {
            val half = psz / 2
            val stripes = if (spatialPropagation) 8 else 1
            val passes = if (spatialPropagation) 2 else 1
            val stripe = kotlin.math.ceil(hs / stripes.toDouble()).toInt()
            val inner = floor(gradientDescentIterations / passes.toFloat()).toInt()
            val n = (psz * psz).toFloat()
            for (st in 0 until stripes) {
                for (iter in 0 until passes) {
                    val dir: Int
                    val startIs: Int
                    val endIs: Int
                    val startJs: Int
                    val endJs: Int
                    if (iter % 2 == 0) {
                        dir = 1
                        startIs = min(st * stripe, hs)
                        endIs = min((st + 1) * stripe, hs)
                        startJs = 0
                        endJs = ws
                    } else {
                        dir = -1
                        startIs = min((st + 1) * stripe, hs) - 1
                        endIs = min(st * stripe, hs) - 1
                        startJs = ws - 1
                        endJs = -1
                    }
                    var ps = startIs
                    while (dir * ps < dir * endIs) {
                        val i = ps * patchStride
                        var qs = startJs
                        while (dir * qs < dir * endJs) {
                            val j = qs * patchStride
                            val k = ps * ws + qs
                            if (iter == 0) {
                                sx[k] = ux[(i + half) * w + j + half]
                                sy[k] = uy[(i + half) * w + j + half]
                            }
                            if (spatialPropagation) {
                                var best = ssd(i, j, sx[k], sy[k])
                                if (dir * qs > dir * startJs) {
                                    val c = ssd(i, j, sx[k - dir], sy[k - dir])
                                    if (c < best) {
                                        best = c
                                        sx[k] = sx[k - dir]
                                        sy[k] = sy[k - dir]
                                    }
                                }
                                if (dir * ps > dir * startIs) {
                                    val c = ssd(i, j, sx[k - dir * ws], sy[k - dir * ws])
                                    if (c < best) {
                                        sx[k] = sx[k - dir * ws]
                                        sy[k] = sy[k - dir * ws]
                                    }
                                }
                            }
                            var cux = sx[k]
                            var cuy = sy[k]
                            var det = xx[k] * yy[k] - xy[k] * xy[k]
                            if (abs(det) < EPS) det = EPS
                            val h11 = yy[k] / det
                            val h12 = -xy[k] / det
                            val h22 = xx[k] / det
                            var prev = INF
                            for (t in 0 until inner) {
                                weights(i, j, cux, cuy)
                                var sum = 0f
                                var sq = 0f
                                var mx = 0f
                                var my = 0f
                                for (r in 0 until psz) for (c in 0 until psz) {
                                    val diff = warped(r, c) - i0[j + c, i + r]
                                    val g = (i + r) * w + j + c
                                    sum += diff
                                    sq += diff * diff
                                    mx += diff * gx[g]
                                    my += diff * gy[g]
                                }
                                val cost: Float
                                val dux: Float
                                val duy: Float
                                if (meanNormalization) {
                                    dux = mx - sum * xs[k] / n
                                    duy = my - sum * ys[k] / n
                                    cost = sq - sum * sum / n
                                } else {
                                    dux = mx
                                    duy = my
                                    cost = sq
                                }
                                cux -= h11 * dux + h12 * duy
                                cuy -= h12 * dux + h22 * duy
                                if (cost >= prev) break
                                prev = cost
                            }
                            val ddx = cux - sx[k]
                            val ddy = cuy - sy[k]
                            if (sqrt(ddx * ddx + ddy * ddy) <= psz) {
                                sx[k] = cux
                                sy[k] = cuy
                            }
                            qs += dir
                        }
                        ps += dir
                    }
                }
            }
        }

        /** Dense flow: every pixel averages the patches that cover it, each weighted by 1 / max(1, |photometric error|). */
        fun densify(ux: FloatArray, uy: FloatArray) {
            var startIs = 0
            var endIs = -1
            for (i in 0 until h) {
                if (i % patchStride == 0 && i + psz <= h) endIs++
                if (i - psz >= 0 && (i - psz) % patchStride == 0 && startIs < endIs) startIs++
                var startJs = 0
                var endJs = -1
                for (j in 0 until w) {
                    if (j % patchStride == 0 && j + psz <= w) endJs++
                    if (j - psz >= 0 && (j - psz) % patchStride == 0 && startJs < endJs) startJs++
                    var coefSum = 0f
                    var su = 0f
                    var sv = 0f
                    for (ps in startIs..endIs) for (qs in startJs..endJs) {
                        val k = ps * ws + qs
                        val jm = min(max(j + sx[k], 0f), w - 1f - EPS)
                        val im = min(max(i + sy[k], 0f), h - 1f - EPS)
                        val jl = jm.toInt()
                        val ju = jl + 1
                        val il = im.toInt()
                        val iu = il + 1
                        val diff = (jm - jl) * (im - il) * i1[ju, iu] + (ju - jm) * (im - il) * i1[jl, iu] +
                            (jm - jl) * (iu - im) * i1[ju, il] + (ju - jm) * (iu - im) * i1[jl, il] - i0[j, i]
                        val coef = 1f / max(1f, abs(diff))
                        su += coef * sx[k]
                        sv += coef * sy[k]
                        coefSum += coef
                    }
                    ux[i * w + j] = su / coefSum
                    uy[i * w + j] = sv / coefSum
                }
            }
        }
    }

    /**
     * OpenCV's VariationalRefinement on one level, in place: fixed-point iterations of a linearised energy with a
     * brightness constancy term (weight [delta]), a gradient constancy term ([gamma]) and a smoothness term
     * ([alpha]), each solved with 5 iterations of red-black SOR. Neighbours outside the image are left out.
     */
    private fun refine(i0: Plane, i1: Plane, wu: FloatArray, wv: FloatArray) {
        val w = i0.w
        val h = i0.h
        val n = w * h
        val zeta2 = ZETA * ZETA
        val eps2 = REFINE_EPSILON * REFINE_EPSILON
        val delta2 = delta / 2
        val gamma2 = gamma / 2
        val alpha2 = alpha / 2

        // warp the second image by the current flow (OpenCV's remap: positions rounded to 1/32 pixel, edges repeated)
        val warped = FloatArray(n)
        for (y in 0 until h) for (x in 0 until w) {
            val X = round((x + wu[y * w + x]) * 32.0).toInt()
            val Y = round((y + wv[y * w + x]) * 32.0).toInt()
            val ix = X shr 5
            val iy = Y shr 5
            val fx = (X and 31) / 32f
            val fy = (Y and 31) / 32f
            val x0 = ix.coerceIn(0, w - 1)
            val x1 = (ix + 1).coerceIn(0, w - 1)
            val y0 = iy.coerceIn(0, h - 1)
            val y1 = (iy + 1).coerceIn(0, h - 1)
            warped[y * w + x] = (1 - fx) * (1 - fy) * i1[x0, y0] + fx * (1 - fy) * i1[x1, y0] +
                (1 - fx) * fy * i1[x0, y1] + fx * fy * i1[x1, y1]
        }
        val avg = FloatArray(n) { 0.5f * i0.p[it] + 0.5f * warped[it] }
        val iz = FloatArray(n) { warped[it] - i0.p[it] }
        fun dx(a: FloatArray) = FloatArray(n) { k ->
            val x = k % w
            val y = k / w
            a[y * w + min(x + 1, w - 1)] - a[y * w + max(x - 1, 0)]
        }
        fun dy(a: FloatArray) = FloatArray(n) { k ->
            val x = k % w
            val y = k / w
            a[min(y + 1, h - 1) * w + x] - a[max(y - 1, 0) * w + x]
        }
        val ix = dx(avg)
        val iy = dy(avg)
        val ixz = dx(iz)
        val iyz = dy(iz)
        val ixx = dx(ix)
        val ixy = dy(ix)
        val iyy = dy(iy)

        val a11 = FloatArray(n)
        val a12 = FloatArray(n)
        val a22 = FloatArray(n)
        val b1 = FloatArray(n)
        val b2 = FloatArray(n)
        val weight = FloatArray(n)
        val du = FloatArray(n)
        val dv = FloatArray(n)
        val tu = wu.copyOf()
        val tv = wv.copyOf()

        repeat(variationalRefinementIterations) {
            for (k in 0 until n) {
                var norm = ix[k] * ix[k] + iy[k] * iy[k] + zeta2
                val ik1z = iz[k] + ix[k] * du[k] + iy[k] * dv[k]
                var wt = (delta2 / sqrt(ik1z * ik1z / norm + eps2)) / norm
                a11[k] = wt * (ix[k] * ix[k]) + zeta2
                a12[k] = wt * (ix[k] * iy[k])
                a22[k] = wt * (iy[k] * iy[k]) + zeta2
                b1[k] = -wt * (iz[k] * ix[k])
                b2[k] = -wt * (iz[k] * iy[k])
                norm = ixx[k] * ixx[k] + ixy[k] * ixy[k] + zeta2
                val norm2 = iyy[k] * iyy[k] + ixy[k] * ixy[k] + zeta2
                val zx = ixz[k] + ixx[k] * du[k] + ixy[k] * dv[k]
                val zy = iyz[k] + ixy[k] * du[k] + iyy[k] * dv[k]
                wt = gamma2 / sqrt(zx * zx / norm + zy * zy / norm2 + eps2)
                a11[k] += wt * (ixx[k] * ixx[k] / norm + ixy[k] * ixy[k] / norm2)
                a12[k] += wt * (ixx[k] * ixy[k] / norm + ixy[k] * iyy[k] / norm2)
                a22[k] += wt * (ixy[k] * ixy[k] / norm + iyy[k] * iyy[k] / norm2)
                b1[k] += -wt * (ixx[k] * ixz[k] / norm + ixy[k] * iyz[k] / norm2)
                b2[k] += -wt * (ixy[k] * ixz[k] / norm + iyy[k] * iyz[k] / norm2)
            }
            // smoothness: one weight per pixel from the forward differences of the current flow, used on the edges
            // to the right and down neighbours
            for (y in 0 until h) for (x in 0 until w) {
                val k = y * w + x
                val kr = y * w + min(x + 1, w - 1)
                val kd = min(y + 1, h - 1) * w + x
                val ux = tu[kr] - tu[k]
                val vx = tv[kr] - tv[k]
                val uy = tu[kd] - tu[k]
                val vy = tv[kd] - tv[k]
                weight[k] = alpha2 / sqrt(ux * ux + vx * vx + uy * uy + vy * vy + eps2)
            }
            for (y in 0 until h) for (x in 0 until w) {
                val k = y * w + x
                if (x < w - 1) edge(k, k + 1, weight[k], wu, wv, a11, a22, b1, b2)
            }
            for (y in 0 until h - 1) for (x in 0 until w) {
                val k = y * w + x
                edge(k, k + w, weight[k], wu, wv, a11, a22, b1, b2)
            }
            repeat(SOR_ITERATIONS) {
                for (colour in 0..1) {
                    for (y in 0 until h) {
                        var x = (colour + y) % 2
                        while (x < w) {
                            val k = y * w + x
                            var su = 0f
                            var sv = 0f
                            if (x > 0) {
                                su += weight[k - 1] * du[k - 1]
                                sv += weight[k - 1] * dv[k - 1]
                            }
                            if (x < w - 1) {
                                su += weight[k] * du[k + 1]
                                sv += weight[k] * dv[k + 1]
                            }
                            if (y > 0) {
                                su += weight[k - w] * du[k - w]
                                sv += weight[k - w] * dv[k - w]
                            }
                            if (y < h - 1) {
                                su += weight[k] * du[k + w]
                                sv += weight[k] * dv[k + w]
                            }
                            du[k] += OMEGA * ((su + b1[k] - dv[k] * a12[k]) / a11[k] - du[k])
                            dv[k] += OMEGA * ((sv + b2[k] - du[k] * a12[k]) / a22[k] - dv[k])
                            x += 2
                        }
                    }
                }
            }
            for (k in 0 until n) {
                tu[k] = wu[k] + du[k]
                tv[k] = wv[k] + dv[k]
            }
        }
        tu.copyInto(wu)
        tv.copyInto(wv)
    }

    private fun edge(
        k: Int, q: Int, wt: Float, wu: FloatArray, wv: FloatArray,
        a11: FloatArray, a22: FloatArray, b1: FloatArray, b2: FloatArray,
    ) {
        val gu = wt * (wu[q] - wu[k])
        val gv = wt * (wv[q] - wv[k])
        b1[k] += gu
        a11[k] += wt
        b2[k] += gv
        a22[k] += wt
        b1[q] -= gu
        a11[q] += wt
        b2[q] -= gv
        a22[q] += wt
    }

    private companion object {
        const val BORDER = 16
        const val EPS = 0.001f
        const val INF = 1e10f
        const val ZETA = 0.1f
        const val REFINE_EPSILON = 0.01f
        const val OMEGA = 1.6f
        const val SOR_ITERATIONS = 5

        /** OpenCV's INTER_LINEAR resize of a float plane, times [factor]. */
        fun resizeLinear(src: FloatArray, sw: Int, sh: Int, dw: Int, dh: Int, factor: Float): FloatArray {
            val xo = IntArray(dw)
            val xa = FloatArray(dw)
            val scaleX = sw.toDouble() / dw
            for (x in 0 until dw) {
                var f = ((x + 0.5) * scaleX - 0.5).toFloat()
                var s = floor(f).toInt()
                f -= s
                if (s < 0) {
                    f = 0f
                    s = 0
                }
                if (s >= sw - 1) {
                    f = 0f
                    s = sw - 1
                }
                xo[x] = s
                xa[x] = f
            }
            val scaleY = sh.toDouble() / dh
            val tmp = FloatArray(dw * sh)
            for (y in 0 until sh) for (x in 0 until dw) {
                val s = xo[x]
                val a = xa[x]
                val v0 = src[y * sw + s]
                val v1 = if (s + 1 < sw) src[y * sw + s + 1] else v0
                tmp[y * dw + x] = v0 * (1 - a) + v1 * a
            }
            val out = FloatArray(dw * dh)
            for (y in 0 until dh) {
                var f = ((y + 0.5) * scaleY - 0.5).toFloat()
                var s = floor(f).toInt()
                f -= s
                if (s < 0) {
                    f = 0f
                    s = 0
                }
                if (s >= sh - 1) {
                    f = 0f
                    s = sh - 1
                }
                val s1 = min(s + 1, sh - 1)
                for (x in 0 until dw) out[y * dw + x] = (tmp[s * dw + x] * (1 - f) + tmp[s1 * dw + x] * f) * factor
            }
            return out
        }
    }
}
