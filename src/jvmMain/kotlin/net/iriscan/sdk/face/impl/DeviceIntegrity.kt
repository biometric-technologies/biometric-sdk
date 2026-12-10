package net.iriscan.sdk.face.impl

/** A server JVM has no phone camera to protect; nothing is checked. */
internal actual fun deviceIntegritySignals(): Set<String> = emptySet()
