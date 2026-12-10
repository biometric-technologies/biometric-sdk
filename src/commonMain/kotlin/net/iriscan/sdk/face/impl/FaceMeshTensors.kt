package net.iriscan.sdk.face.impl

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.core.image.ImageColorType
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/**
 * The square of the image the face mesh model looks at: centre and side in image pixels, and the rotation in
 * radians that makes the eye line horizontal (positive when the person's left eye is lower in the image).
 */
internal class FaceMeshRoi(val centerX: Double, val centerY: Double, val size: Double, val rotation: Double)

/** The 468 face mesh points in image pixels. */
internal class FaceMeshPoints(val x: DoubleArray, val y: DoubleArray)

/**
 * Input and output of MediaPipe's face landmark model (`face_landmark.tflite`, Apache-2.0): 468 points of the
 * face mesh, the points the head-turn liveness check follows.
 *
 * The model sees a 192 x 192 RGB crop with values in [0, 1]. The crop is the square MediaPipe's face mesh
 * graph takes from a face detection: centred on the detection box, 1.5 times its longer side, rotated so that
 * the line from the person's right eye to the left eye is horizontal; outside the image the crop is black.
 * Output 0 holds 468 x (x, y, z) in crop pixels, output 1 one logit for "a face is in the crop".
 *
 * Checked against the MediaPipe 0.10.18 Python package on a public-domain portrait: this crop differs from
 * MediaPipe's by at most 3 of 255 grey levels (OpenCV interpolates in fixed point), and the points decoded
 * from the model's output are within 0.01 px of MediaPipe's face mesh.
 */
internal object FaceMeshTensors {
    const val INPUT_SIZE = 192
    const val POINTS = 468
    const val OUTPUT_SIZE = POINTS * 3

    /** Side of the crop relative to the longer side of the detection box (MediaPipe's RectTransformation). */
    const val ROI_SCALE = 1.5

    /** The crop for a detection box and the two eyes (the person's right eye first, as BlazeFace gives them). */
    fun roi(
        left: Double, top: Double, width: Double, height: Double,
        rightEyeX: Double, rightEyeY: Double, leftEyeX: Double, leftEyeY: Double,
    ): FaceMeshRoi {
        // MediaPipe: rotation = target angle (0) - angle of the eye line measured with y up, normalised to
        // [-pi, pi). With y pointing down in the image this is atan2(dy, dx).
        var rotation = atan2(leftEyeY - rightEyeY, leftEyeX - rightEyeX)
        rotation -= 2 * PI * floor((rotation + PI) / (2 * PI))
        return FaceMeshRoi(left + width / 2, top + height / 2, ROI_SCALE * max(width, height), rotation)
    }

    /**
     * The crop for a detection box and two eye centres in either order: the eye further left in the image is
     * taken as the first one. That is what BlazeFace's keypoint 0 is on an upright face, in a mirrored selfie
     * as well, so detectors that name the eyes differently (ML Kit, Vision) give MediaPipe's crop.
     */
    fun roiFromEyes(
        left: Double, top: Double, width: Double, height: Double,
        eyeAx: Double, eyeAy: Double, eyeBx: Double, eyeBy: Double,
    ): FaceMeshRoi =
        if (eyeAx <= eyeBx) roi(left, top, width, height, eyeAx, eyeAy, eyeBx, eyeBy)
        else roi(left, top, width, height, eyeBx, eyeBy, eyeAx, eyeAy)

    /**
     * The model input for [roi] of [image]: 192 x 192 x 3 floats, RGB in [0, 1], row by row. Crop pixel (u, v)
     * shows the image at origin + u * ax + v * ay, the axes of the rotated square scaled to image pixels,
     * sampled bilinearly with image pixel centres at whole coordinates; pixels outside the image count as black.
     */
    fun input(image: Image, roi: FaceMeshRoi): FloatArray {
        val out = FloatArray(INPUT_SIZE * INPUT_SIZE * 3)
        val m = matrix(roi)
        for (v in 0 until INPUT_SIZE) {
            for (u in 0 until INPUT_SIZE) {
                val px = m[0] * u + m[1] * v + m[2]
                val py = m[3] * u + m[4] * v + m[5]
                val x0 = floor(px).toInt()
                val y0 = floor(py).toInt()
                val wx = px - x0
                val wy = py - y0
                val o = (v * INPUT_SIZE + u) * 3
                for ((k, shift) in intArrayOf(16, 8, 0).withIndex()) {
                    val value = channel(image, x0, y0, shift) * (1 - wx) * (1 - wy) +
                        channel(image, x0 + 1, y0, shift) * wx * (1 - wy) +
                        channel(image, x0, y0 + 1, shift) * (1 - wx) * wy +
                        channel(image, x0 + 1, y0 + 1, shift) * wx * wy
                    out[o + k] = (value / 255.0).toFloat()
                }
            }
        }
        return out
    }

    /** The 468 points of output 0 in image pixels; null when the output does not have 1404 values. */
    fun decode(output: FloatArray, roi: FaceMeshRoi): FaceMeshPoints? {
        if (output.size != OUTPUT_SIZE) return null
        val m = matrix(roi)
        val x = DoubleArray(POINTS)
        val y = DoubleArray(POINTS)
        for (i in 0 until POINTS) {
            val u = output[3 * i].toDouble()
            val v = output[3 * i + 1].toDouble()
            x[i] = m[0] * u + m[1] * v + m[2]
            y[i] = m[3] * u + m[4] * v + m[5]
        }
        return FaceMeshPoints(x, y)
    }

    /** Probability that the crop shows a face, from the logit of output 1. */
    fun faceProbability(logit: Float): Double = 1.0 / (1.0 + exp(-logit.toDouble()))

    /** Crop pixel (u, v) -> image point, as the 2 x 3 matrix [a, b, c, d, e, f]: x = a u + b v + c, y = d u + e v + f. */
    private fun matrix(roi: FaceMeshRoi): DoubleArray {
        val step = roi.size / INPUT_SIZE
        val c = cos(roi.rotation) * step
        val s = sin(roi.rotation) * step
        val half = INPUT_SIZE / 2.0
        return doubleArrayOf(
            c, -s, roi.centerX - c * half + s * half,
            s, c, roi.centerY - s * half - c * half,
        )
    }

    private fun channel(image: Image, x: Int, y: Int, shift: Int): Double {
        if (x < 0 || y < 0 || x >= image.width || y >= image.height) return 0.0
        val c = image[x, y]
        val rgb = when (image.colorType) {
            ImageColorType.RGB -> c and 0xFFFFFF
            ImageColorType.GRAY -> c.coerceIn(0, 255).let { (it shl 16) or (it shl 8) or it }
            ImageColorType.BINARY -> if (c != 0) 0xFFFFFF else 0
        }
        return ((rgb shr shift) and 0xFF).toDouble()
    }
}
