package net.iriscan.sdk.face.impl

import android.graphics.Bitmap
import android.graphics.Color
import io.github.aakira.napier.Napier
import net.iriscan.sdk.core.image.*
import net.iriscan.sdk.core.io.DataBytes
import net.iriscan.sdk.face.FaceNetModelConfiguration
import net.iriscan.sdk.tf.InterpreterImpl
import java.nio.ByteBuffer

/**
 * @author Slava Gornostal
 */
internal actual class FaceEncoderInternal actual constructor(
    private val faceNetModelConfig: FaceNetModelConfiguration
) {
    private val interpreter = InterpreterImpl(
        "facenet.tflite",
        faceNetModelConfig.path,
        faceNetModelConfig.modelChecksum,
        faceNetModelConfig.modelChecksumMethod,
        faceNetModelConfig.overrideCacheOnWrongChecksum
    )

    /** The resized, standardized crop; see FaceTensors.kt for why these steps must not change. */
    private fun modelInput(bitmap: Bitmap): FloatArray =
        faceNetInput(resizedRgb(bitmap, faceNetModelConfig.inputWidth, faceNetModelConfig.inputHeight))

    actual fun encode(image: Image, traceId: String?): ByteArray {
        Napier.d(tag = traceId) { "Encoding sdk image [${image.width},${image.height}]" }
        val bitmap = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
        for (x in 0 until image.width) {
            for (y in 0 until image.height) {
                val pixel = image[x, y]
                val newPixel = Color.argb(255, pixel.red(), pixel.green(), pixel.blue())
                bitmap.setPixel(x, y, newPixel)
            }
        }
        Napier.d(tag = traceId) { "Bitmap image created" }
        val input = modelInput(bitmap)
        bitmap.recycle()
        Napier.d(tag = traceId) { "Image pre-processed, ${input.size} values" }
        return encodeInternal(input)
    }

    actual fun encode(image: NativeImage, traceId: String?): DataBytes {
        Napier.d(tag = traceId) { "Encoding native image [${image.width},${image.height}]" }
        val input = modelInput(image)
        Napier.d(tag = traceId) { "Image pre-processed, ${input.size} values" }
        return encodeInternal(input, traceId)
    }

    private fun encodeInternal(input: FloatArray, traceId: String? = null): ByteArray {
        Napier.d(tag = traceId) { "Encoding image with FaceNet" }
        val faceNetModelInputs = mapOf(0 to input)
        val faceNetModelOutputs = mutableMapOf<Int, Any>(0 to Array(1) { FloatArray(faceNetModelConfig.outputLength) })
        interpreter.invoke(faceNetModelInputs, faceNetModelOutputs, traceId)
        val template = (faceNetModelOutputs[0] as Array<FloatArray>)[0]
        Napier.d(tag = traceId) { "Encoding done, result template size: ${template.size}" }
        val bb = ByteBuffer.allocate(template.size * 4)
        bb.asFloatBuffer().put(template)
        return bb.array()
    }
}
