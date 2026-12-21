package net.iriscan.sdk.core.utils

import java.util.concurrent.atomic.AtomicReference

internal actual fun runInParallel(tasks: Int, block: (Int) -> Unit) {
    if (tasks <= 0) return
    if (tasks == 1) return block(0)
    val error = AtomicReference<Throwable?>(null)
    val workers = (1 until tasks).map { i ->
        Thread {
            try {
                block(i)
            } catch (e: Throwable) {
                error.compareAndSet(null, e)
            }
        }.apply {
            isDaemon = true
            start()
        }
    }
    try {
        block(0)
    } catch (e: Throwable) {
        error.compareAndSet(null, e)
    } finally {
        workers.forEach { it.join() }
    }
    error.get()?.let { throw it }
}
