package net.iriscan.sdk.core.utils

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking

internal actual fun runInParallel(tasks: Int, block: (Int) -> Unit) {
    if (tasks <= 0) return
    if (tasks == 1) return block(0)
    runBlocking(Dispatchers.Default) {
        (0 until tasks).map { i -> async { block(i) } }.awaitAll()
    }
}
