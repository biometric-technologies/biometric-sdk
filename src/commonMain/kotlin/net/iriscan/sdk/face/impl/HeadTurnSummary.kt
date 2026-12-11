package net.iriscan.sdk.face.impl

import net.iriscan.sdk.core.image.Image
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.round

/**
 * How the head-turn check writes its summary line, the same on every platform: a server reads the line and checks
 * an attestation over its exact bytes, so nothing in it may depend on how a platform prints a number.
 */
internal object HeadTurnSummary {
    /**
     * [x] with at most six decimals, without exponent or trailing zeros (`-6.825123`, `0.41`, `0`); `NaN` for a
     * number that is not finite or not below 1e12. Kotlin's own `Double.toString` is not used because its output
     * is not specified to be the same on the JVM and in Kotlin/Native.
     */
    fun number(x: Double): String {
        if (!x.isFinite() || abs(x) >= 1e12) return "NaN"
        val scaled = round(x * 1_000_000.0).toLong()
        val digits = abs(scaled)
        val whole = digits / 1_000_000
        val fraction = (digits % 1_000_000).toString().padStart(6, '0').trimEnd('0')
        return (if (scaled < 0) "-" else "") + whole + (if (fraction.isEmpty()) "" else ".$fraction")
    }

    /**
     * The square around the face mesh [x], [y] (image pixels) with a side [margin] times the larger extent of the
     * points, centred on them and cut to the image: what the check gives the app as the face it measured.
     */
    fun faceCrop(image: Image, x: DoubleArray, y: DoubleArray, margin: Double = 1.6): Image {
        require(x.isNotEmpty() && x.size == y.size) { "Face mesh points are needed" }
        val minX = x.min()
        val maxX = x.max()
        val minY = y.min()
        val maxY = y.max()
        val half = max(maxX - minX, maxY - minY) * margin / 2
        val cx = (minX + maxX) / 2
        val cy = (minY + maxY) / 2
        val x0 = floor(cx - half).toInt().coerceIn(0, image.width - 1)
        val x1 = (ceil(cx + half).toInt() - 1).coerceIn(x0, image.width - 1)
        val y0 = floor(cy - half).toInt().coerceIn(0, image.height - 1)
        val y1 = (ceil(cy + half).toInt() - 1).coerceIn(y0, image.height - 1)
        return image[x0..x1, y0..y1]
    }
}
