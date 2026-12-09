package net.iriscan.sdk.face.impl

import io.github.aakira.napier.Napier
import net.iriscan.sdk.core.image.NativeImage
import net.iriscan.sdk.face.LivenessModelPhotoConfiguration
import net.iriscan.sdk.tf.InterpreterImpl

/**
 * @author Slava Gornostal
 */
internal actual class FaceLivenessPhotoDetectionInternal actual constructor(
    private val modelConfig: LivenessModelPhotoConfiguration
) {
    private val interpreter = InterpreterImpl(
        "liveness-photo.tflite",
        modelConfig.path,
        modelConfig.modelChecksum,
        modelConfig.modelChecksumMethod,
        modelConfig.overrideCacheOnWrongChecksum
    )

    actual fun validate(image: NativeImage, traceId: String?): Boolean {
        Napier.d(tag = traceId) { "Validate face liveness on native image [${image.width},${image.height}]" }
        return calculateScore(image) > modelConfig.threshold
    }

    actual fun score(image: NativeImage, traceId: String?): Double {
        Napier.d(tag = traceId) { "Calculate face liveness score on native image [${image.width},${image.height}]" }
        return calculateScore(image)
    }

    private fun calculateScore(image: NativeImage, traceId: String? = null): Double {
        // The resized crop in the liveness model's layout; see FaceTensors.kt
        val rgb = resizedRgb(image, modelConfig.inputWidth, modelConfig.inputHeight)
        val input = livenessInput(rgb, modelConfig.inputHeight, modelConfig.inputWidth)
        Napier.d(tag = traceId) { "Image pre-processed, ${input.size} values" }
        val modelInputs = mapOf(0 to input)
        val output = Array(1) { Array(1) { Array(14) { FloatArray(14) } } }
        val modelOutputs = mutableMapOf<Int, Any>(0 to output)
        interpreter.invoke(modelInputs, modelOutputs, traceId)
        val score = output.flatten().toTypedArray()
            .flatten().toTypedArray()
            .flatMap { it.asList() }
            .average()
        Napier.d(tag = traceId) { "Resolved liveness score: $score" }
        return score
    }

}
