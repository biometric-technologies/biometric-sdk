package net.iriscan.sdk.face.impl

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.tf.InterpreterImpl

/**
 * MediaPipe's face mesh on the JVM: BlazeFace finds the largest face, and the face landmark model gives its 468
 * points in image pixels. The model (1.2 MB, Apache-2.0, see models/NOTICE.md) is bundled in the jar like the
 * detector, so nothing is downloaded. The head-turn liveness check uses these points.
 */
internal class FaceMeshInternal(private val extractor: FaceExtractorInternal = FaceExtractorInternal()) {

    /** The mesh of the largest face, or null when there is no face or the model does not see one in the crop. */
    fun landmarks(image: Image): FaceMeshPoints? {
        val face = extractor.detectFaces(image).maxByOrNull { it.width * it.height } ?: return null
        // keypoint 0 is the person's right eye, keypoint 1 the left eye
        val roi = FaceMeshTensors.roi(
            face.left, face.top, face.width, face.height,
            face.keypointsX[0], face.keypointsY[0], face.keypointsX[1], face.keypointsY[1],
        )
        return landmarks(image, roi)
    }

    /** The mesh in a given crop; in a video the crop can follow the previous frame's mesh instead of a detection. */
    fun landmarks(image: Image, roi: FaceMeshRoi): FaceMeshPoints? {
        val points = FloatArray(FaceMeshTensors.OUTPUT_SIZE)
        val faceLogit = FloatArray(1)
        // output 0 is the mesh [1, 1, 1, 1404], output 1 the face flag [1, 1, 1, 1]; InterpreterImpl checks the sizes
        model.invoke(mapOf(0 to FaceMeshTensors.input(image, roi)), mutableMapOf(0 to points, 1 to faceLogit))
        if (FaceMeshTensors.faceProbability(faceLogit[0]) < MIN_FACE_PROBABILITY) return null
        return FaceMeshTensors.decode(points, roi)
    }

    private companion object {
        const val MODEL_RESOURCE = "/models/face_landmark.tflite"

        /** MediaPipe's face mesh graph drops a face below this probability (min_tracking_confidence 0.5). */
        const val MIN_FACE_PROBABILITY = 0.5

        /** One interpreter for all instances; InterpreterImpl runs one call at a time. */
        val model: InterpreterImpl by lazy {
            val bytes = FaceMeshInternal::class.java.getResourceAsStream(MODEL_RESOURCE)
                ?.use { it.readBytes() }
                ?: throw IllegalStateException("Resource $MODEL_RESOURCE is missing")
            InterpreterImpl(bytes)
        }
    }
}
