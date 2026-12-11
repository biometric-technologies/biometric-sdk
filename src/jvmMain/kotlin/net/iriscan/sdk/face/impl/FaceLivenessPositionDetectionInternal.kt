package net.iriscan.sdk.face.impl

import net.iriscan.sdk.core.image.NativeImage
import net.iriscan.sdk.face.LivenessModelPositionConfiguration

/**
 * The JVM has no head-angle detector, so the position is always straight (0). The faces come from BlazeFace, the
 * detector the JVM face mesh uses, so that a frame with two people is seen here as on a phone.
 */
internal actual class FaceLivenessPositionDetectionInternal actual
constructor(modelConfig: LivenessModelPositionConfiguration) {
    private val extractor by lazy { FaceExtractorInternal() }

    actual fun detectPosition(image: NativeImage, traceId: String?): Int {
        return 0
    }

    actual fun detectFaces(image: NativeImage, traceId: String?): PositionFaces {
        val faces = extractor.detectFaces(nativeToImage(image))
        return PositionFaces(0, DoubleArray(faces.size) { faces[it].width })
    }
}