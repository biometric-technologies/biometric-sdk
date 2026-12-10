package net.iriscan.sdk.face.impl

/** [net.iriscan.sdk.face.CaptureIntegritySignals] of this device; computed once per check. */
internal expect fun deviceIntegritySignals(): Set<String>
