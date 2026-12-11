package net.iriscan.sdk.face

/**
 * One depth map from a depth camera beside the colour camera (on iPhones with Face ID, the front TrueDepth camera),
 * registered to the colour frames: it covers the same field of view, usually at a lower resolution, so the colour
 * pixel (x, y) of a frame [width] x [height] in size is the depth pixel (x * width / colourWidth,
 * y * height / colourHeight).
 *
 * Get one on iOS with `depthFrameOf(AVDepthData, ...)` and on Android, where a phone exposes its depth camera, with
 * `depthFrameOf(Image, ...)` and `DepthCameras`.
 */
class DepthFrame(
    val width: Int,
    val height: Int,
    /** Distance from the camera in metres, row by row; 0, a negative value or NaN where there is no depth. */
    val metres: FloatArray,
    val timestampMillis: Long,
) {
    init {
        require(width > 0 && height > 0) { "width and height must be positive" }
        require(metres.size == width * height) { "metres must hold width * height values, had ${metres.size}" }
    }

    /** The depth at (x, y) in metres, or NaN where there is none or outside the map. */
    fun at(x: Int, y: Int): Float {
        if (x !in 0 until width || y !in 0 until height) return Float.NaN
        val v = metres[y * width + x]
        return if (v.isFinite() && v > 0f) v else Float.NaN
    }
}
