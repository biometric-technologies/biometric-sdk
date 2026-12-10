package net.iriscan.sdk.face

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sqrt

/** A grey image, row-major, values 0..255. */
class GreyImage(val width: Int, val height: Int, val pixels: FloatArray) {
    init {
        require(width > 0 && height > 0 && pixels.size == width * height) {
            "pixels must hold width * height values"
        }
    }

    /** Bilinear value at (x, y); outside the image the nearest edge pixel is used. */
    internal fun sample(x: Double, y: Double): Double {
        val cx = x.coerceIn(0.0, (width - 1).toDouble())
        val cy = y.coerceIn(0.0, (height - 1).toDouble())
        val x0 = floor(cx).toInt()
        val y0 = floor(cy).toInt()
        val x1 = min(x0 + 1, width - 1)
        val y1 = min(y0 + 1, height - 1)
        val fx = cx - x0
        val fy = cy - y0
        val top = pixels[y0 * width + x0] * (1 - fx) + pixels[y0 * width + x1] * fx
        val bottom = pixels[y1 * width + x0] * (1 - fx) + pixels[y1 * width + x1] * fx
        return top * (1 - fy) + bottom * fy
    }

    companion object {
        /** From interleaved RGB bytes (0..255 per channel): grey = 0.299 R + 0.587 G + 0.114 B. */
        fun fromRgb(rgb: ByteArray, width: Int, height: Int): GreyImage {
            require(width > 0 && height > 0 && rgb.size == width * height * 3) {
                "rgb must hold width * height * 3 bytes"
            }
            val grey = FloatArray(width * height) { i ->
                val r = rgb[3 * i].toInt() and 0xFF
                val g = rgb[3 * i + 1].toInt() and 0xFF
                val b = rgb[3 * i + 2].toInt() and 0xFF
                (0.299 * r + 0.587 * g + 0.114 * b).toFloat()
            }
            return GreyImage(width, height, grey)
        }
    }
}

/**
 * Sparse optical flow: follows points through a sequence of frames by their pixels, with pyramidal
 * Lucas-Kanade in Bouguet's formulation (the idea of OpenCV's calcOpticalFlowPyrLK).
 *
 * The head-turn liveness check needs the motion of points on the face measured from the image itself. A face
 * landmark model cannot give it: it fits a 3D face to whatever it sees, so it draws a turning head even on a
 * turned photo. Each step is also tracked back to the previous frame, and a point whose way back does not
 * return to where it started is dropped: that catches points that slid along an edge, went behind the nose or
 * out of the image.
 */
class PointTracker(
    val windowSize: Int = 21,
    val levels: Int = 3,
    val iterations: Int = 30,
    val epsilon: Double = 0.01,
    val maxForwardBackwardError: Double = 0.5,
) {
    init {
        require(windowSize >= 5 && windowSize % 2 == 1) { "windowSize must be odd and at least 5" }
        require(levels >= 0) { "levels must not be negative" }
        require(iterations > 0 && epsilon > 0 && maxForwardBackwardError > 0) { "limits must be positive" }
    }

    class Result(val x: DoubleArray, val y: DoubleArray, val alive: BooleanArray)

    /**
     * Follows the points (x[i], y[i]) of frames[0] through every following frame and returns their positions in
     * the last frame. A point dies (alive = false, position = last good one) when on any step the window leaves
     * the image, the 2x2 gradient matrix of the full-size image is singular (smallest eigenvalue below 1e-4 per
     * pixel of the window), or tracking it back from the new frame to the previous one lands more than
     * maxForwardBackwardError away from where it started.
     */
    fun track(frames: List<GreyImage>, x: DoubleArray, y: DoubleArray): Result {
        require(x.size == y.size) { "x and y must have the same size" }
        val px = x.copyOf()
        val py = y.copyOf()
        val alive = BooleanArray(x.size) { true }
        if (frames.isEmpty()) return Result(px, py, alive)
        var prev = Pyramid(frames[0], levels)
        for (k in 1 until frames.size) {
            val next = Pyramid(frames[k], levels)
            for (i in px.indices) {
                if (!alive[i]) continue
                val fwd = trackOne(prev, next, px[i], py[i])
                if (fwd == null) {
                    alive[i] = false
                    continue
                }
                val back = trackOne(next, prev, fwd[0], fwd[1])
                if (back == null || hypot(back[0] - px[i], back[1] - py[i]) > maxForwardBackwardError) {
                    alive[i] = false
                    continue
                }
                px[i] = fwd[0]
                py[i] = fwd[1]
            }
            prev = next
        }
        return Result(px, py, alive)
    }

    private val radius = windowSize / 2

    /** New position of (x, y) of [a] in [b], or null when the point cannot be tracked. */
    private fun trackOne(a: Pyramid, b: Pyramid, x: Double, y: Double): DoubleArray? {
        if (!windowInside(a.levels[0], x, y)) return null
        var gx = 0.0
        var gy = 0.0
        for (level in a.levels.indices.reversed()) {
            val scale = 1.0 / (1 shl level)
            val ux = x * scale
            val uy = y * scale
            val ia = a.levels[level]
            val ixs = a.gradX[level]
            val iys = a.gradY[level]
            val ib = b.levels[level]
            if (level > 0 && !windowInside(ia, ux, uy)) {
                // On a small level the window of a point near the edge is mostly repeated edge pixels, which
                // drag the estimate; skip that level and let the finer ones find the motion.
                gx *= 2
                gy *= 2
                continue
            }
            // The gradient matrix and the template come from the first image and stay fixed while iterating.
            val n = windowSize * windowSize
            val tpl = DoubleArray(n)
            val gxw = DoubleArray(n)
            val gyw = DoubleArray(n)
            var g11 = 0.0
            var g12 = 0.0
            var g22 = 0.0
            var j = 0
            for (dy in -radius..radius) {
                for (dx in -radius..radius) {
                    val sx = ux + dx
                    val sy = uy + dy
                    tpl[j] = ia.sample(sx, sy)
                    val ix = ixs.sample(sx, sy)
                    val iy = iys.sample(sx, sy)
                    gxw[j] = ix
                    gyw[j] = iy
                    g11 += ix * ix
                    g12 += ix * iy
                    g22 += iy * iy
                    j++
                }
            }
            // Smallest eigenvalue of [[g11, g12], [g12, g22]], per pixel of the window.
            val minEig = ((g11 + g22) - sqrt((g11 - g22) * (g11 - g22) + 4 * g12 * g12)) / 2 / n
            val det = g11 * g22 - g12 * g12
            if (minEig < 1e-4 || det <= 0.0) {
                // A coarse level can be too blurred to track the point (as in OpenCV, it is skipped and the
                // guess carries down); on the full image it means the point has no texture to follow.
                if (level == 0) return null
                gx *= 2
                gy *= 2
                continue
            }
            var nx = 0.0
            var ny = 0.0
            for (it in 0 until iterations) {
                var b1 = 0.0
                var b2 = 0.0
                j = 0
                for (dy in -radius..radius) {
                    for (dx in -radius..radius) {
                        val diff = tpl[j] - ib.sample(ux + gx + nx + dx, uy + gy + ny + dy)
                        b1 += diff * gxw[j]
                        b2 += diff * gyw[j]
                        j++
                    }
                }
                val ex = (g22 * b1 - g12 * b2) / det
                val ey = (g11 * b2 - g12 * b1) / det
                nx += ex
                ny += ey
                if (abs(ex) < epsilon && abs(ey) < epsilon) break
            }
            gx += nx
            gy += ny
            if (level > 0) {
                gx *= 2
                gy *= 2
            }
        }
        val rx = x + gx
        val ry = y + gy
        if (!rx.isFinite() || !ry.isFinite() || !windowInside(b.levels[0], rx, ry)) return null
        return doubleArrayOf(rx, ry)
    }

    private fun windowInside(img: GreyImage, x: Double, y: Double): Boolean =
        x - radius >= 0 && y - radius >= 0 && x + radius <= img.width - 1 && y + radius <= img.height - 1

    private fun hypot(a: Double, b: Double) = sqrt(a * a + b * b)

    /** An image, its smaller copies and their gradients. */
    private class Pyramid(image: GreyImage, count: Int) {
        val levels = ArrayList<GreyImage>()
        val gradX = ArrayList<GreyImage>()
        val gradY = ArrayList<GreyImage>()

        init {
            var img = image
            levels.add(img)
            for (l in 1..count) {
                if (img.width < 2 || img.height < 2) break
                img = halve(img)
                levels.add(img)
            }
            for (l in levels) {
                gradX.add(gradient(l, true))
                gradY.add(gradient(l, false))
            }
        }

        /** Blurred with [1, 4, 6, 4, 1] / 16 in both directions (edges repeated), every second pixel kept. */
        private fun halve(src: GreyImage): GreyImage {
            val w = src.width
            val h = src.height
            val k = floatArrayOf(1f, 4f, 6f, 4f, 1f)
            val tmp = FloatArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                var s = 0f
                for (t in -2..2) s += k[t + 2] * src.pixels[y * w + (x + t).coerceIn(0, w - 1)]
                tmp[y * w + x] = s / 16f
            }
            val nw = (w + 1) / 2
            val nh = (h + 1) / 2
            val out = FloatArray(nw * nh)
            for (y in 0 until nh) for (x in 0 until nw) {
                var s = 0f
                for (t in -2..2) s += k[t + 2] * tmp[(2 * y + t).coerceIn(0, h - 1) * w + 2 * x]
                out[y * nw + x] = s / 16f
            }
            return GreyImage(nw, nh, out)
        }

        /** Central differences, (I(x + 1) - I(x - 1)) / 2, edges repeated. */
        private fun gradient(src: GreyImage, alongX: Boolean): GreyImage {
            val w = src.width
            val h = src.height
            val out = FloatArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                out[y * w + x] = if (alongX) {
                    (src.pixels[y * w + min(x + 1, w - 1)] - src.pixels[y * w + maxOf(x - 1, 0)]) / 2f
                } else {
                    (src.pixels[min(y + 1, h - 1) * w + x] - src.pixels[maxOf(y - 1, 0) * w + x]) / 2f
                }
            }
            return GreyImage(w, h, out)
        }
    }
}
