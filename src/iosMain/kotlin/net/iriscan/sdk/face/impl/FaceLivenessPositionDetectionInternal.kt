package net.iriscan.sdk.face.impl

import io.github.aakira.napier.Napier
import kotlinx.cinterop.ptr
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import net.iriscan.sdk.core.image.NativeImage
import net.iriscan.sdk.core.utils.Math
import net.iriscan.sdk.face.LivenessModelPositionConfiguration
import net.iriscan.sdk.utils.throwError
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRef
import platform.Vision.VNDetectFaceRectanglesRequest
import platform.Vision.VNFaceObservation
import platform.Vision.VNImageRequestHandler

internal actual class FaceLivenessPositionDetectionInternal actual
constructor(private val modelConfig: LivenessModelPositionConfiguration) {
    actual fun detectPosition(image: NativeImage, traceId: String?): Int =
        detectInternal(image.cgImage, traceId).position

    actual fun detectFaces(image: NativeImage, traceId: String?): PositionFaces =
        detectInternal(image.cgImage, traceId)

    private fun detectInternal(cgImage: CGImageRef, traceId: String?): PositionFaces {
        Napier.d(tag = traceId) {
            "Detecting face position from native image [${CGImageGetWidth(cgImage)},${
                CGImageGetHeight(
                    cgImage
                )
            }]"
        }
        val faces = throwError { errorPtr ->
            val handler = VNImageRequestHandler(cgImage, mapOf<Any?, Any?>())
            val faceRects = CompletableDeferred<List<VNFaceObservation>>()
            val request = VNDetectFaceRectanglesRequest { data, error ->
                if (error != null) {
                    Napier.e(tag = traceId) { "Could not extract face from image: ${error.localizedDescription}" }
                    faceRects.complete(emptyList())
                    return@VNDetectFaceRectanglesRequest
                }
                faceRects.complete(data?.results?.filterIsInstance<VNFaceObservation>() ?: emptyList())
            }
            handler.performRequests(listOf(request), errorPtr)
            runBlocking { faceRects.await() }
        }
        val face = faces.firstOrNull()
        if (face == null) {
            Napier.w(tag = traceId) { "No biometrics were found on provided image" }
            return PositionFaces(0, DoubleArray(0))
        }
        // Vision's boxes are normalised to the image, the same unit for every face
        val widths = DoubleArray(faces.size) { faces[it].boundingBox.useContents { size.width } }
        Napier.d(tag = traceId) { "Face angles (x,y,z): ${face.roll?.floatValue}, ${face.yaw?.floatValue}, ${face.pitch?.floatValue}" }
        val yawDeg = Math.toDegrees(face.yaw?.doubleValue ?: 0.0)
        val pitchDeg = Math.toDegrees(face.pitch?.doubleValue ?: 0.0)
        return PositionFaces(getOrientationBasedOnAngles(yawDeg, pitchDeg, modelConfig.threshold), widths)
    }
}