package net.iriscan.sdk.face.impl

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.core.image.ImageColorType
import net.iriscan.sdk.face.FaceMeshModelConfiguration
import net.iriscan.sdk.tf.InterpreterImpl

/**
 * Face mesh on Android: ML Kit finds the largest face and its eyes, and the face landmark model, loaded from
 * [config] through LiteRT like the other models, gives its 468 points.
 */
internal actual class FaceMeshInternal actual constructor(config: FaceMeshModelConfiguration?) {

    private val model = InterpreterImpl(
        "face_landmark.tflite",
        requireNotNull(config) { "On Android the face mesh needs a FaceMeshModelConfiguration with the model's path" }.path,
        config.modelChecksum,
        config.modelChecksumMethod,
        config.overrideCacheOnWrongChecksum,
    )

    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .build()
    )

    actual fun landmarks(image: Image): FaceMeshPoints? {
        val faces = Tasks.await(detector.process(InputImage.fromBitmap(toBitmap(image), 0)))
        // several faces in the frame: the largest, as the face extractor does
        val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() } ?: return null
        val a = face.getLandmark(FaceLandmark.LEFT_EYE)?.position ?: return null
        val b = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position ?: return null
        val box = face.boundingBox
        val roi = FaceMeshTensors.roiFromEyes(
            box.left.toDouble(), box.top.toDouble(), box.width().toDouble(), box.height().toDouble(),
            a.x.toDouble(), a.y.toDouble(), b.x.toDouble(), b.y.toDouble(),
        )
        return landmarks(image, roi)
    }

    actual fun landmarks(image: Image, roi: FaceMeshRoi): FaceMeshPoints? {
        val points = FloatArray(FaceMeshTensors.OUTPUT_SIZE)
        val faceLogit = FloatArray(1)
        // output 0 is the mesh [1, 1, 1, 1404], output 1 the face flag [1, 1, 1, 1]
        model.invoke(mapOf(0 to FaceMeshTensors.input(image, roi)), mutableMapOf(0 to points, 1 to faceLogit))
        if (FaceMeshTensors.faceProbability(faceLogit[0]) < MIN_FACE_MESH_PROBABILITY) return null
        return FaceMeshTensors.decode(points, roi)
    }

    /** ML Kit needs a Bitmap; the model itself reads the SDK image directly. */
    private fun toBitmap(image: Image): Bitmap {
        val argb = IntArray(image.width * image.height) { i ->
            val c = image[i]
            val rgb = when (image.colorType) {
                ImageColorType.RGB -> c and 0xFFFFFF
                ImageColorType.GRAY -> c.coerceIn(0, 255).let { (it shl 16) or (it shl 8) or it }
                ImageColorType.BINARY -> if (c != 0) 0xFFFFFF else 0
            }
            rgb or (0xFF shl 24)
        }
        return Bitmap.createBitmap(argb, image.width, image.height, Bitmap.Config.ARGB_8888)
    }
}
