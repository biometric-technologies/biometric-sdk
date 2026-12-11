package net.iriscan.sdk.face.impl

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.face.FaceMeshModelConfiguration
import net.iriscan.sdk.tf.InterpreterImpl

/**
 * Face mesh on the JVM: BlazeFace finds the faces, the highest-scoring one is taken as MediaPipe's face mesh graph
 * takes it ([BlazeFace.meshFace]), and the face landmark model gives its 468 points. The
 * model (1.2 MB, Apache-2.0, see models/NOTICE.md) is bundled in the jar like the detector, so nothing is
 * downloaded unless [config] names another file.
 */
internal actual class FaceMeshInternal actual constructor(config: FaceMeshModelConfiguration?) {
    private val extractor = FaceExtractorInternal()

    private val model: InterpreterImpl = if (config == null) bundledModel else InterpreterImpl(
        "face_landmark.tflite",
        config.path,
        config.modelChecksum,
        config.modelChecksumMethod,
        config.overrideCacheOnWrongChecksum,
    )

    actual fun landmarks(image: Image): FaceMeshPoints? {
        val face = BlazeFace.meshFace(extractor.detectFaces(image)) ?: return null
        // keypoint 0 is the person's right eye, keypoint 1 the left eye
        val roi = FaceMeshTensors.roi(
            face.left, face.top, face.width, face.height,
            face.keypointsX[0], face.keypointsY[0], face.keypointsX[1], face.keypointsY[1],
        )
        return landmarks(image, roi)
    }

    actual fun landmarks(image: Image, roi: FaceMeshRoi): FaceMeshPoints? {
        val points = FloatArray(FaceMeshTensors.OUTPUT_SIZE)
        val faceLogit = FloatArray(1)
        // output 0 is the mesh [1, 1, 1, 1404], output 1 the face flag [1, 1, 1, 1]; InterpreterImpl checks the sizes
        model.invoke(mapOf(0 to FaceMeshTensors.input(image, roi)), mutableMapOf(0 to points, 1 to faceLogit))
        if (FaceMeshTensors.faceProbability(faceLogit[0]) < MIN_FACE_MESH_PROBABILITY) return null
        return FaceMeshTensors.decode(points, roi)
    }

    private companion object {
        const val MODEL_RESOURCE = "/models/face_landmark.tflite"

        /** One interpreter for all instances that use the bundled model; InterpreterImpl runs one call at a time. */
        val bundledModel: InterpreterImpl by lazy {
            val bytes = FaceMeshInternal::class.java.getResourceAsStream(MODEL_RESOURCE)
                ?.use { it.readBytes() }
                ?: throw IllegalStateException("Resource $MODEL_RESOURCE is missing")
            InterpreterImpl(bytes)
        }
    }
}
