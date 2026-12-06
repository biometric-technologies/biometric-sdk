package net.iriscan.sdk.tf

import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import net.iriscan.sdk.core.io.HashMethod
import net.iriscan.sdk.io.ResourceIOFactory
import net.iriscan.sdk.io.ResourceIOImpl

/**
 * Runs a TensorFlow Lite model with LiteRT's `CompiledModel` API on Android.
 *
 * Inputs are `FloatArray`s in the model's input order. Each output is a `FloatArray` or a nested
 * `Array` of them shaped like the model's output tensor; it is filled in row-major order.
 *
 * @param model the compiled model; the face encoder and the photo liveness check keep one for all
 * their calls
 */
internal class InterpreterImpl(private val model: ModelRunner) : Interpreter {

    /** A model loaded through ResourceIO: assets, the classpath, a file or a cached download. */
    constructor(
        modelName: String,
        modelPath: String,
        modelChecksum: String?,
        modelChecksumMethod: HashMethod?,
        overrideCacheOnWrongChecksum: Boolean?
    ) : this(loadModel(modelName, modelPath, modelChecksum, modelChecksumMethod, overrideCacheOnWrongChecksum))

    /**
     * Synchronized over the whole call, writing the inputs, running and reading the outputs: a
     * compiled model and its tensor buffers are not documented as thread-safe, and the buffers are
     * shared between calls. A call from another thread between those steps would overwrite the
     * input or read the output of the other call. `@Synchronized` releases the lock when a call
     * throws, so a failed call does not block later ones.
     */
    @Synchronized
    override fun invoke(inputs: Map<Int, Any>, outputs: MutableMap<Int, Any>, traceId: String?) {
        for ((index, input) in inputs) {
            require(input is FloatArray) { "Model input $index must be a FloatArray, not ${input::class.simpleName}" }
            model.write(index, input)
        }
        model.run()
        for ((index, output) in outputs) {
            val values = model.read(index)
            val written = fill(output, values, 0)
            require(written == values.size) {
                "Model output $index holds ${values.size} float32 values, but the SDK reads $written: " +
                    "the sizes in the model configuration do not match the model"
            }
        }
    }
}

/**
 * The steps of one model call, kept apart so that tests can stand in for LiteRT, whose native
 * library local unit tests do not have.
 */
internal interface ModelRunner {
    fun write(index: Int, values: FloatArray)
    fun run()
    fun read(index: Int): FloatArray
}

/** [ModelRunner] over a LiteRT compiled model; its tensor buffers are created once and reused. */
internal class LiteRtModelRunner(private val model: CompiledModel) : ModelRunner {
    private val inputs: List<TensorBuffer> = model.createInputBuffers()
    private val outputs: List<TensorBuffer> = model.createOutputBuffers()

    override fun write(index: Int, values: FloatArray) = inputs[index].writeFloat(values)
    override fun run() = model.run(inputs, outputs)
    override fun read(index: Int): FloatArray = outputs[index].readFloat()
}

/** Copies [values] from [offset] into [target] in row-major order; returns the next offset. */
private fun fill(target: Any, values: FloatArray, offset: Int): Int = when (target) {
    is FloatArray -> {
        require(offset + target.size <= values.size) {
            "Model output holds ${values.size} float32 values, fewer than the SDK reads"
        }
        values.copyInto(target, 0, offset, offset + target.size)
        offset + target.size
    }
    is Array<*> -> target.fold(offset) { next, element -> fill(element!!, values, next) }
    else -> throw IllegalArgumentException("Model output must be a FloatArray or an Array of them, not ${target::class.simpleName}")
}

private fun loadModel(
    modelName: String,
    modelPath: String,
    modelChecksum: String?,
    modelChecksumMethod: HashMethod?,
    overrideCacheOnWrongChecksum: Boolean?
): ModelRunner {
    val resources = ResourceIOFactory.getInstance()
    val bytes = if (modelChecksum != null && modelChecksumMethod != null && overrideCacheOnWrongChecksum != null) {
        resources.readOrCacheLoadData(modelName, modelPath, modelChecksum, modelChecksumMethod, overrideCacheOnWrongChecksum)
    } else {
        resources.readOrCacheLoadData(modelName, modelPath)
    }
    // CompiledModel loads from an asset or a file, not from memory, and the model may come from
    // the classpath, a download or a checksum-checked cache, so it is written to the app's cache
    // directory first. The file is rewritten only when its content differs.
    val file = (resources as ResourceIOImpl).cacheFile("litert-$modelName")
    if (!file.exists() || !file.readBytes().contentEquals(bytes)) {
        file.writeBytes(bytes)
    }
    val options = CompiledModel.Options(Accelerator.CPU).apply {
        cpuOptions = CompiledModel.CpuOptions(numThreads = Runtime.getRuntime().availableProcessors())
    }
    return LiteRtModelRunner(CompiledModel.create(file.absolutePath, options))
}
