package net.iriscan.sdk.face

/**
 * What the head-turn check does with signs that the frames may not come from this phone's camera (an injected
 * video, a virtual camera, an emulator, a hooked app). The signs are reported in
 * [HeadTurnLivenessCheck.integritySignals] either way; these settings decide whether they also fail the check.
 *
 * The device signs are heuristics a determined attacker can hide; they raise the cost of an attack, they do not
 * prove a clean device. A server that needs proof should verify a platform attestation (Play Integrity on
 * Android, App Attest on iOS) over [HeadTurnLivenessCheck.summary]; the SDK does not call those services itself.
 */
class CaptureIntegrityProperties(
    /** Fail on an emulator, a rooted or jailbroken device, a hooking framework in the process or a debugger. */
    val rejectCompromisedDevice: Boolean = false,
    /**
     * Fail when the frames do not behave like a camera's: timestamps that do not increase, a gap of more than a
     * second, or frames repeated exactly (a camera's sensor noise makes two frames differ).
     */
    val rejectIrregularFrames: Boolean = false,
)

/** The signs [CaptureIntegrityProperties] acts on, as they appear in [HeadTurnLivenessCheck.integritySignals]. */
object CaptureIntegritySignals {
    /** Running on an emulator or simulator. */
    const val EMULATOR = "emulator"

    /** Root (Android) or jailbreak (iOS) traces. */
    const val ROOT = "root"

    /** A hooking framework (Frida, Xposed, Substrate and similar) in the process. */
    const val HOOK = "hook"

    /** A debugger is attached. */
    const val DEBUGGER = "debugger"

    /** A frame timestamp was not later than the one before. */
    const val TIMESTAMPS_NOT_INCREASING = "timestamps_not_increasing"

    /** More than a second between two frames. */
    const val FRAME_GAP = "frame_gap"

    /** At least 3 frames identical to the frame before at every sampled pixel. */
    const val REPEATED_FRAMES = "repeated_frames"

    /** Fewer than 8 frames a second reached the check (slow phone or slow source); reported only. */
    const val LOW_FRAME_RATE = "low_frame_rate"

    internal val DEVICE = setOf(EMULATOR, ROOT, HOOK, DEBUGGER)
    internal val FRAMES = setOf(TIMESTAMPS_NOT_INCREASING, FRAME_GAP, REPEATED_FRAMES)
}
