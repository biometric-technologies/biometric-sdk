package net.iriscan.sdk.face.impl

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.pointed
import kotlinx.cinterop.plus
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.face.FaceMeshModelConfiguration
import net.iriscan.sdk.tf.InterpreterImpl
import net.iriscan.sdk.utils.imageToCGImage
import net.iriscan.sdk.utils.throwError
import net.iriscan.sdk.utils.toByteArray
import net.iriscan.sdk.utils.toNSData
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGPoint
import platform.Foundation.NSData
import platform.Vision.VNDetectFaceLandmarksRequest
import platform.Vision.VNFaceLandmarkRegion2D
import platform.Vision.VNFaceObservation
import platform.Vision.VNImageRequestHandler

/**
 * Face mesh on iOS: Vision finds the largest face and its eyes, and the face landmark model, loaded from [config]
 * through TensorFlow Lite like the other models, gives its 468 points.
 */
internal actual class FaceMeshInternal actual constructor(config: FaceMeshModelConfiguration?) {

    private val model = InterpreterImpl(
        "face_landmark.tflite",
        requireNotNull(config) { "On iOS the face mesh needs a FaceMeshModelConfiguration with the model's path" }.path,
        config.modelChecksum,
        config.modelChecksumMethod,
        config.overrideCacheOnWrongChecksum,
    )

    actual fun landmarks(image: Image): FaceMeshPoints? {
        val cgImage = imageToCGImage(image)
        val face = try {
            throwError { errorPtr ->
                val handler = VNImageRequestHandler(cgImage, mapOf<Any?, Any?>())
                val result = CompletableDeferred<VNFaceObservation?>()
                val request = VNDetectFaceLandmarksRequest { data, error ->
                    // several faces in the frame: the largest, as the face extractor does
                    result.complete(
                        if (error != null) null
                        else data?.results?.filterIsInstance<VNFaceObservation>()
                            ?.maxByOrNull { it.boundingBox.useContents { size.width * size.height } }
                    )
                }
                handler.performRequests(listOf(request), errorPtr)
                runBlocking { result.await() }
            }
        } finally {
            CGImageRelease(cgImage)
        }
        if (face == null) return null
        val w = image.width.toDouble()
        val h = image.height.toDouble()
        // Vision's box is normalised with the origin at the bottom left of the image; the eye points are
        // normalised within that box
        val (left, top, bw, bh) = face.boundingBox.useContents {
            listOf(origin.x * w, (1 - origin.y - size.height) * h, size.width * w, size.height * h)
        }
        val a = centre(face.landmarks?.leftEye, left, top, bw, bh) ?: return null
        val b = centre(face.landmarks?.rightEye, left, top, bw, bh) ?: return null
        return landmarks(image, FaceMeshTensors.roiFromEyes(left, top, bw, bh, a[0], a[1], b[0], b[1]))
    }

    actual fun landmarks(image: Image, roi: FaceMeshRoi): FaceMeshPoints? {
        val outputs = mutableMapOf<Int, Any>(0 to NSData(), 1 to NSData())
        // output 0 is the mesh [1, 1, 1, 1404], output 1 the face flag [1, 1, 1, 1]
        model.invoke(mapOf(0 to floatsToNSData(FaceMeshTensors.input(image, roi))), outputs)
        val points = nsDataToFloats(outputs[0] as NSData)
        val faceLogit = nsDataToFloats(outputs[1] as NSData)
        check(points.size == FaceMeshTensors.OUTPUT_SIZE && faceLogit.size == 1) {
            "Face mesh model returned ${points.size} and ${faceLogit.size} values, expected 1404 and 1"
        }
        if (FaceMeshTensors.faceProbability(faceLogit[0]) < MIN_FACE_MESH_PROBABILITY) return null
        return FaceMeshTensors.decode(points, roi)
    }

    /** Mean of a landmark region's points in image pixels (y down), or null without points. */
    private fun centre(region: VNFaceLandmarkRegion2D?, left: Double, top: Double, bw: Double, bh: Double): DoubleArray? {
        val count = region?.pointCount?.toInt() ?: return null
        val points: CPointer<CGPoint> = region.normalizedPoints ?: return null
        if (count == 0) return null
        var sx = 0.0
        var sy = 0.0
        for (i in 0 until count) {
            val p = (points + i)!!.pointed
            sx += left + p.x * bw
            sy += top + (1 - p.y) * bh
        }
        return doubleArrayOf(sx / count, sy / count)
    }

    /** Float32 values as little-endian bytes, the layout of TensorFlow Lite tensors on iOS devices. */
    private fun floatsToNSData(values: FloatArray): NSData {
        val bytes = ByteArray(values.size * 4)
        for (i in values.indices) {
            val bits = values[i].toRawBits()
            for (k in 0 until 4) bytes[4 * i + k] = (bits shr (8 * k)).toByte()
        }
        return bytes.toNSData()
    }

    private fun nsDataToFloats(data: NSData): FloatArray {
        val bytes = data.toByteArray()
        return FloatArray(bytes.size / 4) { i ->
            var bits = 0
            for (k in 3 downTo 0) bits = (bits shl 8) or (bytes[4 * i + k].toInt() and 0xFF)
            Float.fromBits(bits)
        }
    }
}
