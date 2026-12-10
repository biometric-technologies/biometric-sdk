package net.iriscan.sdk.face.impl

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.core.image.NativeImage
import net.iriscan.sdk.face.ColourChallenge
import net.iriscan.sdk.face.GreyImage
import net.iriscan.sdk.face.HeadTurnLightSource
import net.iriscan.sdk.face.HeadTurnLiveness
import net.iriscan.sdk.face.HeadTurnLivenessCheck
import net.iriscan.sdk.face.HeadTurnLivenessProperties
import net.iriscan.sdk.face.HeadTurnLivenessState
import net.iriscan.sdk.face.LivenessChallenge
import net.iriscan.sdk.face.LivenessModelPositionConfiguration
import net.iriscan.sdk.face.TorchChallenge
import kotlin.random.Random

/** The platform image as the SDK's RGB [Image]. */
internal expect fun nativeToImage(image: NativeImage): Image

/**
 * Grey levels as OpenCV's `cvtColor(..., COLOR_BGR2GRAY)` computes them for 8-bit images (fixed point,
 * rounded), the conversion the liveness evaluation used.
 */
internal fun greyOf(image: Image): GreyImage = GreyImage(image.width, image.height, FloatArray(image.size) { k ->
    val c = image[k]
    val r = (c ushr 16) and 0xFF
    val g = (c ushr 8) and 0xFF
    val b = c and 0xFF
    ((r * 4899 + g * 9617 + b * 1868 + (1 shl 13)) shr 14).toFloat()
})

/** A random challenge of [steps] directions with at least one left or right turn. */
internal fun headTurnChallenge(steps: Int, stepTimeoutMillis: Long, random: Random = Random.Default): LivenessChallenge {
    while (true) {
        val c = LivenessChallenge.random(steps, random)
        if (c.steps.any { it == 1 || it == 2 }) return LivenessChallenge(c.steps, stepTimeoutMillis = stepTimeoutMillis)
    }
}

internal class HeadTurnLivenessImpl(private val props: HeadTurnLivenessProperties) : HeadTurnLiveness {
    private val mesh = FaceMeshInternal(props.faceMesh)
    private val position = FaceLivenessPositionDetectionInternal(LivenessModelPositionConfiguration(props.turnDegrees))

    /** A camera frame, converted only when the session needs it. */
    private class Frame(val native: NativeImage) {
        val image: Image by lazy { nativeToImage(native) }
        val grey: GreyImage by lazy { greyOf(image) }
    }

    override fun start(): HeadTurnLivenessCheck {
        val challenge = headTurnChallenge(props.steps, props.stepTimeoutMillis)
        val meshOf = { f: Frame -> mesh.landmarks(f.image) }
        val light = props.light?.let { l ->
            LightCheck<Frame>(
                colour = if (l.source == HeadTurnLightSource.SCREEN_COLOUR) ColourChallenge.random() else null,
                torch = if (l.source == HeadTurnLightSource.TORCH) TorchChallenge.random() else null,
                threshold = l.threshold,
                startTimeoutMillis = props.stepTimeoutMillis,
                mesh = meshOf,
                image = { it.image },
            )
        }
        val session = HeadTurnSession(
            challenge,
            HeadTurnParallax(props.parallaxThreshold),
            mesh = meshOf,
            grey = { it.grey },
            light = light,
        )
        return object : HeadTurnLivenessCheck {
            override val steps: List<Int> get() = challenge.steps
            override val currentDirection: Int? get() = challenge.currentDirection
            override val waitingForStraight: Boolean
                get() = challenge.state == LivenessChallenge.State.WaitingStraight
            override val inLightPhase: Boolean get() = session.inLightPhase
            override val screenColour: ColourChallenge.Colour? get() = light?.screenColour
            override val torchOn: Boolean get() = light?.torchOn ?: false
            override val parallaxScores: List<Double> get() = session.measured.map { it.score }
            override val lightScore: Double? get() = session.lightScore()

            override fun onFrame(image: NativeImage, timestampMillis: Long): HeadTurnLivenessState =
                when (val s = session.onFrame(Frame(image), position.detectPosition(image), timestampMillis)) {
                    is HeadTurnSession.State.InProgress -> HeadTurnLivenessState.IN_PROGRESS
                    is HeadTurnSession.State.Passed -> HeadTurnLivenessState.PASSED
                    is HeadTurnSession.State.Failed -> when (s.reason) {
                        HeadTurnSession.Reason.TIMEOUT -> HeadTurnLivenessState.TIMEOUT
                        HeadTurnSession.Reason.WRONG_TURN -> HeadTurnLivenessState.WRONG_TURN
                        HeadTurnSession.Reason.NOT_A_HEAD -> HeadTurnLivenessState.NOT_A_HEAD
                        HeadTurnSession.Reason.NO_FACE -> HeadTurnLivenessState.NO_FACE
                        HeadTurnSession.Reason.LIGHT_NOT_FOLLOWED -> HeadTurnLivenessState.LIGHT_NOT_FOLLOWED
                    }
                }
        }
    }
}
