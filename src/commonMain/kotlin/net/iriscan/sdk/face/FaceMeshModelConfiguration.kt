package net.iriscan.sdk.face

import net.iriscan.sdk.core.io.HashMethod

/**
 * Where MediaPipe's face landmark model (`face_landmark.tflite`, Apache-2.0, 468 points) is loaded from on
 * Android and iOS, like the other models: a path, an asset or a URL that is downloaded once and cached. The SDK
 * is tested with the file of the MediaPipe 0.10.18 Python package, SHA-256
 * `1055cb9d4a9ca8b8c688902a3a5194311138ba256bcc94e336d8373a5f30c814`. On the JVM the model is bundled in the jar
 * and this configuration is optional.
 */
class FaceMeshModelConfiguration(
    val path: String,
    val modelChecksum: String? = null,
    val modelChecksumMethod: HashMethod? = null,
    val overrideCacheOnWrongChecksum: Boolean? = null,
) {
    init {
        require(path.isNotBlank()) { "Face mesh model path must not be blank" }
    }
}
