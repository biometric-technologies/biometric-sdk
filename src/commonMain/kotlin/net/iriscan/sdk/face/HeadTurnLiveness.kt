package net.iriscan.sdk.face

import net.iriscan.sdk.core.image.NativeImage

/**
 * Settings of the head-turn liveness check ([FaceOperations.livenessHeadTurn]).
 *
 * The check asks the person to turn the head in a random sequence of directions and, on each left or right
 * turn, measures whether what turned moved like a head or like a flat surface (photo, print, screen). See
 * [HeadTurnLivenessCheck].
 */
class HeadTurnLivenessProperties(
    /** MediaPipe's face landmark model. Required on Android and iOS; on the JVM it is bundled and may be null. */
    val faceMesh: FaceMeshModelConfiguration?,
    /**
     * Score at or above which a turn counts as a head. It depends on how the score is measured, so it has no
     * default: use the value published with the SDK release that measured it.
     */
    val parallaxThreshold: Double,
    /**
     * Head angle in degrees from which a frame counts as turned (left, right, up or down). The parallax score was
     * measured on turns of 12 to 35 degrees; values in that range keep it valid.
     */
    val turnDegrees: Double = 20.0,
    /** Directions to ask for in one check, at least one of them left or right. */
    val steps: Int = 3,
    /** Time for each phase of a step (straight, then turned). */
    val stepTimeoutMillis: Long = 4000,
    /**
     * A light sequence before the turns: needed to stop a replayed video whose attacker switches clips to follow
     * the direction prompts. Null: no light sequence.
     */
    val light: HeadTurnLightProperties? = null,
    /** What to do with signs that the frames do not come from this phone's camera; by default they are reported. */
    val integrity: CaptureIntegrityProperties = CaptureIntegrityProperties(),
) {
    init {
        require(parallaxThreshold.isFinite()) { "parallaxThreshold must be a number" }
        require(turnDegrees in 5.0..45.0) { "turnDegrees must be from 5 to 45, was $turnDegrees" }
        require(steps in 1..10) { "steps must be from 1 to 10, was $steps" }
        require(stepTimeoutMillis > 0) { "stepTimeoutMillis must be positive" }
    }
}

/**
 * The light sequence of a head-turn check: while the person looks straight at the phone, the app lights the face
 * in a random sequence and the face must follow it ([ColourChallenge] on the front camera, [TorchChallenge] on
 * the back camera). It takes 2.4 s with the screen and 4 s with the torch, plus 0.4 s.
 */
class HeadTurnLightProperties(
    val source: HeadTurnLightSource,
    /**
     * Score at or above which the face followed the light. Checked on synthetic frames only so far, not on real
     * captures, so it has no default: set it from captures with the phones it will run on.
     */
    val threshold: Double,
) {
    init {
        require(threshold.isFinite() && threshold > -1.0 && threshold < 1.0) {
            "threshold must be between -1 and 1, was $threshold"
        }
    }
}

enum class HeadTurnLightSource {
    /** The front camera: fill the screen with [HeadTurnLivenessCheck.screenColour]. */
    SCREEN_COLOUR,

    /** The back camera: switch the torch with [HeadTurnLivenessCheck.torchOn]. */
    TORCH,
}

/** Starts head-turn liveness checks. */
interface HeadTurnLiveness {
    /** A new check with a random sequence of directions. */
    fun start(): HeadTurnLivenessCheck

    /**
     * A new check whose [HeadTurnLivenessCheck.summary] carries [serverChallenge] (at most 256 characters, no ';'),
     * a fresh value from your server, so that an attested summary cannot be replayed.
     */
    fun start(serverChallenge: String?): HeadTurnLivenessCheck
}

/**
 * One head-turn liveness check on a camera stream. Show the user [currentDirection] and pass every camera frame
 * to [onFrame] until the state is no longer [HeadTurnLivenessState.IN_PROGRESS].
 *
 * With [HeadTurnLivenessProperties.light], the check starts with the light sequence: while [inLightPhase], ask
 * the user to look straight at the phone and show [screenColour] full screen or set the torch to [torchOn],
 * reading them after every [onFrame]; the direction prompts start after it.
 *
 * What it stops: a photo, a print (also bent) or a photo on a screen held in front of the camera, and a replayed
 * video that does not follow the random directions; with the light sequence, also a replayed video that an
 * attacker switches to follow the directions. What it does not stop on its own: a real-time deepfake, or frames
 * injected into the camera stream; [integritySignals] report the common injection tools and timing anomalies
 * ([CaptureIntegrityProperties]), and a server can verify a platform attestation over [summary]. It is not
 * certified.
 *
 * Not thread-safe: feed frames from one thread.
 */
interface HeadTurnLivenessCheck {
    /** The directions asked for, in order: 1 left, 2 right, 3 up, 4 down. */
    val steps: List<Int>

    /** The direction to show the user now (1 left, 2 right, 3 up, 4 down), or null once the check has ended. */
    val currentDirection: Int?

    /** Whether the user should first look straight before the next turn. */
    val waitingForStraight: Boolean

    /** Whether the light sequence is still running or waiting for a straight face; the turns come after it. */
    val inLightPhase: Boolean

    /** The colour to fill the screen with now ([HeadTurnLightSource.SCREEN_COLOUR]); null outside the sequence. */
    val screenColour: ColourChallenge.Colour?

    /** Whether the torch should be on now ([HeadTurnLightSource.TORCH]); false outside the sequence. */
    val torchOn: Boolean

    /**
     * The parallax scores of the left and right turns measured so far, in order; NaN when the face was lost on a
     * turn. For setting and checking thresholds on your own captures; the decision is already in the state.
     */
    val parallaxScores: List<Double>

    /** The light sequence's score once it has been measured; null before that and without a light sequence. */
    val lightScore: Double?

    /** [CaptureIntegritySignals] found so far: the device's, from the start, and the frames'. */
    val integritySignals: Set<String>

    /**
     * One line with the server challenge, a random session id, the state, the steps, the scores, the integrity
     * signals and the SHA-256 of [faceImage]:
     * `iriscan-head-turn-v1;challenge=...;session=...;state=...;steps=...;parallax=...;light=...;signals=...;face=...`.
     * Scores are written with at most six decimals and no exponent, the same on every platform. To let a server
     * trust the outcome, request a platform attestation (Play Integrity, App Attest) with the SHA-256 of this line
     * as the nonce or client data, and send both; the server checks the attestation, hashes the line itself and
     * checks its own challenge. The server half is the `biometric-verifier` library (`verifier/` in this repository).
     */
    fun summary(): String

    /**
     * The face this check measured, as PNG bytes: the straight frame the last left or right turn started from (the
     * one the parallax measurement compared the turned head with), cropped to a square 1.6 times the face mesh's
     * extent. Null until a turn has been measured. Its SHA-256 is the `face=` field of [summary], so a server that
     * receives these bytes with an attested summary can check that the face it matches or stores is the face that
     * passed, and not a photo the app took elsewhere. Send the bytes as they are: decoding and re-encoding them
     * changes the digest. Made once (the PNG encoding takes a moment on a phone), then copied on every call.
     */
    fun faceImage(): ByteArray?

    fun onFrame(image: NativeImage, timestampMillis: Long): HeadTurnLivenessState
}

enum class HeadTurnLivenessState {
    IN_PROGRESS,

    /** Every step was done and every left or right turn moved like a head. */
    PASSED,

    /** A step was not done in time. */
    TIMEOUT,

    /** The head turned the wrong way. */
    WRONG_TURN,

    /** A turn moved like a flat surface, or the face was lost on it. */
    NOT_A_HEAD,

    /** No face mesh on the straight frame before a turn, or before the light sequence in time. */
    NO_FACE,

    /** The face did not follow the light sequence. */
    LIGHT_NOT_FOLLOWED,

    /** The device or the frames showed signs of an injected stream, and [CaptureIntegrityProperties] rejects them. */
    UNTRUSTED_CAPTURE,
}
