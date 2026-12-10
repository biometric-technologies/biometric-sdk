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
) {
    init {
        require(parallaxThreshold.isFinite()) { "parallaxThreshold must be a number" }
        require(turnDegrees in 5.0..45.0) { "turnDegrees must be from 5 to 45, was $turnDegrees" }
        require(steps in 1..10) { "steps must be from 1 to 10, was $steps" }
        require(stepTimeoutMillis > 0) { "stepTimeoutMillis must be positive" }
    }
}

/** Starts head-turn liveness checks. */
interface HeadTurnLiveness {
    /** A new check with a random sequence of directions. */
    fun start(): HeadTurnLivenessCheck
}

/**
 * One head-turn liveness check on a camera stream. Show the user [currentDirection] and pass every camera frame
 * to [onFrame] until the state is no longer [HeadTurnLivenessState.IN_PROGRESS].
 *
 * What it stops: a photo, a print (also bent) or a photo on a screen held in front of the camera, and a replayed
 * video that does not follow the random directions. What it does not stop on its own: a replayed video that an
 * attacker switches to follow the directions, a real-time deepfake, or frames injected into the camera stream.
 * It is not certified.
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

    /** No face mesh on the straight frame before a turn. */
    NO_FACE,
}
