package net.iriscan.sdk.face

import net.iriscan.sdk.core.io.HashMethod

/**
 * @author Slava Gornostal
 */
class FaceExtractProperties

class FaceEncodeProperties(val tfModel: FaceNetModelConfiguration)

/**
 * The FaceNet model and the sizes of its input and output, which must match the model.
 * Sizes of 0 or less are rejected here, when the configuration is created, because no
 * model has them and the platforms would only fail later, after the model has been
 * loaded, each in its own way.
 */
class FaceNetModelConfiguration(
    val path: String,
    /** Width in pixels of the model input; the face image is resized to it. */
    val inputWidth: Int,
    /** Height in pixels of the model input. */
    val inputHeight: Int,
    /** Number of float32 values the model returns: the template is `4 * outputLength` bytes. */
    val outputLength: Int,
    val modelChecksum: String?,
    val modelChecksumMethod: HashMethod?,
    val overrideCacheOnWrongChecksum: Boolean?
) {
    init {
        requirePositiveModelSize("FaceNet", "inputWidth", inputWidth)
        requirePositiveModelSize("FaceNet", "inputHeight", inputHeight)
        requirePositiveModelSize("FaceNet", "outputLength", outputLength)
    }

    constructor(
        path: String,
        inputWidth: Int,
        inputHeight: Int,
        outputLength: Int
    ) : this(path, inputWidth, inputHeight, outputLength, null, null, null)
}

/**
 * Largest distance the face matcher can return. The matcher L2-normalizes both
 * embeddings before it measures their Euclidean distance, so whatever the model,
 * the distance runs from 0 (same direction) through `sqrt(2)` (orthogonal) to 2
 * (opposite directions).
 */
internal const val MAX_FACE_DISTANCE = 2.0

/**
 * Face matching settings. Two faces match when the distance between their
 * embeddings is at most [threshold].
 */
class FaceMatchProperties(
    /**
     * Largest distance at which two faces match, from 0 to 2 (the range of the
     * distance); calibrate it for your model on your own data. Other values are
     * rejected: above 2 every pair of faces would match, below 0 (or NaN) none
     * would, not even a template compared with itself. SDK versions before 0.7
     * compared the embeddings without normalizing them, so for a model that does
     * not L2-normalize its output, a threshold chosen with them must be chosen again.
     */
    val threshold: Double,
) {
    init {
        require(threshold in 0.0..MAX_FACE_DISTANCE) {
            "Face match threshold must be from 0.0 to $MAX_FACE_DISTANCE " +
                    "(a distance between L2-normalized embeddings), was $threshold"
        }
    }
}

class FaceLivenessDetectionProperties(
    val photo: LivenessModelPhotoConfiguration?,
    val position: LivenessModelPositionConfiguration?,
    /** The head-turn liveness check ([FaceOperations.livenessHeadTurn]); null leaves it off. */
    val headTurn: HeadTurnLivenessProperties? = null,
)

class LivenessModelPositionConfiguration(
    val threshold: Double
)

/**
 * The photo liveness model and the size of its input, which must match the model.
 * Sizes of 0 or less are rejected when the configuration is created, as in
 * [FaceNetModelConfiguration].
 */
class LivenessModelPhotoConfiguration(
    val path: String,
    /** Width in pixels of the model input; the face image is resized to it. */
    val inputWidth: Int,
    /** Height in pixels of the model input. */
    val inputHeight: Int,
    val threshold: Double,
    val modelChecksum: String?,
    val modelChecksumMethod: HashMethod?,
    val overrideCacheOnWrongChecksum: Boolean?
) {
    init {
        requirePositiveModelSize("Photo liveness", "inputWidth", inputWidth)
        requirePositiveModelSize("Photo liveness", "inputHeight", inputHeight)
    }

    constructor(
        path: String,
        inputWidth: Int,
        inputHeight: Int,
        threshold: Double
    ) : this(path, inputWidth, inputHeight, threshold, null, null, null)
}

/**
 * Model sizes are used only after the model has been loaded (on the JVM and iOS at the
 * first encode or liveness check), and a size of 0 or less fails there in a different
 * way on each platform (on the JVM, `BufferedImage` throws for a width or height of 0,
 * and an `outputLength` of 0 asks the model for an empty template). Checked once here
 * instead, with the name of the setting in the message.
 */
private fun requirePositiveModelSize(model: String, name: String, value: Int) {
    require(value > 0) { "$model $name must be positive (it must match the model), was $value" }
}