package net.iriscan.sdk.core.utils

/**
 * Runs [block] for 0 until [tasks], each call on its own thread, and returns when all of them
 * have finished. The calling thread runs task 0. If a task throws, the first exception is
 * rethrown after all tasks have finished.
 */
internal expect fun runInParallel(tasks: Int, block: (Int) -> Unit)
