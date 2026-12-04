package net.iriscan.sdk.face.impl

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.sqrt

/*
 * Model inputs of the Android face encoder and photo liveness check. Until LiteRT 2 they were made
 * by the TensorFlow Lite Support Library: ResizeOp(BILINEAR) scales the bitmap with
 * Bitmap.createScaledBitmap(bitmap, width, height, true), TensorImage turns its pixels into
 * float32 red, green and blue values from 0 to 255 in row-major order, and each model's own
 * operator standardizes them. LiteRT 2 has no Support Library, so the same steps are written out
 * here. They must stay the same: a different resize or order changes every face template.
 */

/** The bitmap scaled with bilinear filtering, as float32 RGB values 0..255, row by row (HWC). */
internal fun resizedRgb(bitmap: Bitmap, width: Int, height: Int): FloatArray {
    val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
    val pixels = IntArray(width * height)
    scaled.getPixels(pixels, 0, width, 0, 0, width, height)
    if (scaled !== bitmap) scaled.recycle()
    return rgbOf(pixels)
}

/** ARGB pixels as float32 red, green and blue values, alpha dropped. */
internal fun rgbOf(pixels: IntArray): FloatArray {
    val rgb = FloatArray(pixels.size * 3)
    for (i in pixels.indices) {
        val p = pixels[i]
        rgb[3 * i] = ((p shr 16) and 0xFF).toFloat()
        rgb[3 * i + 1] = ((p shr 8) and 0xFF).toFloat()
        rgb[3 * i + 2] = (p and 0xFF).toFloat()
    }
    return rgb
}

/**
 * FaceNet input: zero mean and unit population deviation over all channels of the crop. A crop of
 * one colour has no deviation; it is divided by 1 / sqrt(n) instead of 0, as FaceNet's own
 * prewhitening does.
 */
internal fun faceNetInput(rgb: FloatArray): FloatArray {
    val mean = rgb.average().toFloat()
    var deviation = sqrt(rgb.map { (it - mean) * (it - mean) }.sum() / rgb.size.toFloat())
    deviation = max(deviation, 1f / sqrt(rgb.size.toFloat()))
    return FloatArray(rgb.size) { (rgb[it] - mean) / deviation }
}

/**
 * Photo liveness input: values scaled to -1..1 ((v / 255 - 0.5) / 0.5) and reordered from
 * height-width-channel to channel-height-width, the layout of the liveness model.
 */
internal fun livenessInput(rgb: FloatArray, height: Int, width: Int): FloatArray {
    val mean = 0.5f
    val std = 0.5f
    val chw = FloatArray(rgb.size)
    val channels = 3
    for (c in 0 until channels) {
        for (h in 0 until height) {
            for (w in 0 until width) {
                val hwc = h * width * channels + w * channels + c
                chw[c * height * width + h * width + w] = ((rgb[hwc] / 255f) - mean) / std
            }
        }
    }
    return chw
}
