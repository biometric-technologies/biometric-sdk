package net.iriscan.sdk.tf

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * The face encoder and the photo liveness check keep one [InterpreterImpl] for all their calls,
 * and an application may call them from several threads, while a LiteRT compiled model and its
 * tensor buffers are not documented as thread-safe. LiteRT needs its native library, which local
 * unit tests do not have, so these tests run [InterpreterImpl] over [StandInModel].
 */
class InterpreterImplTest {

    @Test
    fun callsFromSeveralThreadsRunOneAtATimeAndGetTheirOwnResults() {
        val model = StandInModel()
        val interpreter = InterpreterImpl(model)
        val pool = Executors.newFixedThreadPool(THREADS)
        val start = CountDownLatch(1)
        val wrongResults = AtomicInteger()
        val tasks = (0 until THREADS).map { thread ->
            pool.submit {
                start.await()
                repeat(CALLS_PER_THREAD) { call ->
                    val input = (thread * CALLS_PER_THREAD + call).toFloat()
                    val output = FloatArray(1)
                    interpreter.invoke(mapOf(0 to floatArrayOf(input)), mutableMapOf(0 to output))
                    if (output[0] != StandInModel.result(input)) wrongResults.incrementAndGet()
                }
            }
        }
        start.countDown()
        tasks.forEach { it.get(TIMEOUT_SECONDS, TimeUnit.SECONDS) }
        pool.shutdown()
        assertEquals(1, model.mostCallsInside.get(), "calls between write and read at the same time")
        assertEquals(0, wrongResults.get(), "calls that returned the result for another call's input")
    }

    @Test
    fun aCallThatFailsDoesNotBlockLaterCalls() {
        val model = StandInModel()
        val interpreter = InterpreterImpl(model)
        assertFailsWith<IllegalArgumentException> {
            interpreter.invoke(mapOf(0 to floatArrayOf(StandInModel.FAILING_INPUT)), mutableMapOf(0 to FloatArray(1)))
        }
        // From another thread: a lock left held by the failed call would still let its own thread in
        val output = FloatArray(1)
        val other = Executors.newSingleThreadExecutor()
        other.submit { interpreter.invoke(mapOf(0 to floatArrayOf(3f)), mutableMapOf(0 to output)) }
            .get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        other.shutdown()
        assertEquals(StandInModel.result(3f), output[0])
    }

    @Test
    fun nestedOutputsAreFilledInRowMajorOrder() {
        // The photo liveness check reads its [1, 1, 14, 14] output into nested arrays
        val values = FloatArray(6) { it.toFloat() }
        val interpreter = InterpreterImpl(FixedOutput(values))
        val output = Array(1) { Array(2) { FloatArray(3) } }
        interpreter.invoke(mapOf(0 to floatArrayOf(0f)), mutableMapOf(0 to output))
        assertContentEquals(floatArrayOf(0f, 1f, 2f), output[0][0])
        assertContentEquals(floatArrayOf(3f, 4f, 5f), output[0][1])
    }

    @Test
    fun anOutputOfAnotherSizeThanTheModelsThrows() {
        val interpreter = InterpreterImpl(FixedOutput(FloatArray(6)))
        assertFailsWith<IllegalArgumentException> {
            interpreter.invoke(mapOf(0 to floatArrayOf(0f)), mutableMapOf(0 to FloatArray(4)))
        }
        assertFailsWith<IllegalArgumentException> {
            interpreter.invoke(mapOf(0 to floatArrayOf(0f)), mutableMapOf(0 to FloatArray(8)))
        }
    }

    /**
     * Stands in for a compiled model the way LiteRT shares state between calls: one input and one
     * output buffer, written, run and read in separate steps. The model doubles its input and counts
     * the calls between their write and their read.
     */
    private class StandInModel : ModelRunner {
        val mostCallsInside = AtomicInteger()
        private val callsInside = AtomicInteger()

        @Volatile
        private var inputBuffer = 0f

        @Volatile
        private var outputBuffer = 0f

        override fun write(index: Int, values: FloatArray) {
            val now = callsInside.incrementAndGet()
            mostCallsInside.accumulateAndGet(now) { most, current -> maxOf(most, current) }
            inputBuffer = values[0]
        }

        override fun run() {
            if (inputBuffer == FAILING_INPUT) {
                callsInside.decrementAndGet()
                throw IllegalArgumentException("the model failed")
            }
            // A model computes for milliseconds; a call that comes in meanwhile overwrites the buffers
            Thread.sleep(1)
            outputBuffer = result(inputBuffer)
            Thread.sleep(1)
        }

        override fun read(index: Int): FloatArray {
            callsInside.decrementAndGet()
            return floatArrayOf(outputBuffer)
        }

        companion object {
            const val FAILING_INPUT = -1f

            fun result(input: Float) = 2 * input
        }
    }

    private class FixedOutput(private val values: FloatArray) : ModelRunner {
        override fun write(index: Int, values: FloatArray) {}
        override fun run() {}
        override fun read(index: Int): FloatArray = values.copyOf()
    }

    private companion object {
        const val THREADS = 4
        const val CALLS_PER_THREAD = 20
        const val TIMEOUT_SECONDS = 30L
    }
}
