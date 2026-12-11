package net.iriscan.sdk.face.impl

import net.iriscan.sdk.core.image.NativeImage
import net.iriscan.sdk.core.utils.generateTraceID
import net.iriscan.sdk.face.LivenessModelPhotoConfiguration
import net.iriscan.sdk.face.LivenessModelPositionConfiguration

/**
 * @author Slava Gornostal
 */
internal expect class FaceLivenessPhotoDetectionInternal(modelConfig: LivenessModelPhotoConfiguration) {
    fun validate(image: NativeImage, traceId: String? = generateTraceID()): Boolean
    fun score(image: NativeImage, traceId: String? = generateTraceID()): Double
}

internal expect class FaceLivenessPositionDetectionInternal(modelConfig: LivenessModelPositionConfiguration) {
    fun detectPosition(image: NativeImage, traceId: String? = generateTraceID()): Int

    /** The head position as [detectPosition] gives it, and the width of every face the detector found. */
    fun detectFaces(image: NativeImage, traceId: String? = generateTraceID()): PositionFaces
}

/**
 * What the platform face detector saw on one frame: the head position (0 straight, 1 left, 2 right, 3 top,
 * 4 bottom) and the width of every face it found, in any unit that is the same for all of them.
 */
internal class PositionFaces(val position: Int, val faceWidths: DoubleArray)

/**
 * A face is "another face" when it is at least this share of the largest face's width: a second person next to the
 * one being checked, or a photo held up beside them. A small face far in the background is not.
 */
internal const val OTHER_FACE_WIDTH_SHARE = 0.5

/** True when the frame shows more than one face of comparable size ([OTHER_FACE_WIDTH_SHARE]). */
internal fun anotherFaceInFrame(faceWidths: DoubleArray): Boolean {
    if (faceWidths.size < 2) return false
    val largest = faceWidths.max()
    return faceWidths.count { it >= OTHER_FACE_WIDTH_SHARE * largest } >= 2
}

/**
 * Head position from the head angles in degrees, as the platform face detector reports them:
 * [yawDeg] turns the head left and right, [pitchDeg] up and down. A turn counts once its angle
 * reaches [threshold]; the yaw is checked first.
 *
 * Returns 0 straight, 1 left, 2 right, 3 top, 4 bottom.
 */
internal fun getOrientationBasedOnAngles(yawDeg: Double, pitchDeg: Double, threshold: Double): Int =
    when {
        yawDeg <= -threshold -> 2
        yawDeg >= threshold -> 1
        pitchDeg <= -threshold -> 4
        pitchDeg >= threshold -> 3
        else -> 0
    }