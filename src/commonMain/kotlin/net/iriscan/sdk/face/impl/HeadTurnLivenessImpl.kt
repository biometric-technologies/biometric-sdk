package net.iriscan.sdk.face.impl

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.core.image.NativeImage
import net.iriscan.sdk.core.io.SHA256
import net.iriscan.sdk.core.io.toHexLower
import net.iriscan.sdk.face.CaptureIntegritySignals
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
import net.iriscan.sdk.io.image.serializers.PNG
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
        val decoded = lazy { nativeToImage(native) }
        val image: Image by decoded
        val grey: GreyImage by lazy { greyOf(image) }
    }

    override fun start(): HeadTurnLivenessCheck = start(null)

    override fun start(serverChallenge: String?): HeadTurnLivenessCheck {
        require(serverChallenge == null || (serverChallenge.length <= 256 && ';' !in serverChallenge)) {
            "serverChallenge must be at most 256 characters without ';'"
        }
        val device = deviceIntegritySignals()
        val frameIntegrity = FrameIntegrity()
        val sessionId = Random.nextBytes(16).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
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
            private var state = HeadTurnLivenessState.IN_PROGRESS
            private val ended get() = state != HeadTurnLivenessState.IN_PROGRESS

            override val steps: List<Int> get() = challenge.steps
            override val currentDirection: Int? get() = if (ended) null else challenge.currentDirection
            override val waitingForStraight: Boolean
                get() = !ended && challenge.state == LivenessChallenge.State.WaitingStraight
            override val inLightPhase: Boolean get() = !ended && session.inLightPhase
            override val screenColour: ColourChallenge.Colour? get() = if (ended) null else light?.screenColour
            override val torchOn: Boolean get() = !ended && light?.torchOn ?: false
            override val parallaxScores: List<Double> get() = session.measured.map { it.score }
            override val lightScore: Double? get() = session.lightScore()
            override val integritySignals: Set<String> get() = device + frameIntegrity.signals

            /** The PNG of [HeadTurnSession.faceFrame], made once per frame. */
            private var face: Pair<Frame, ByteArray>? = null

            override fun faceImage(): ByteArray? {
                val frame = session.faceFrame ?: return null
                val points = session.facePoints ?: return null
                val made = face?.takeIf { it.first === frame }
                    ?: Pair(frame, PNG.write(HeadTurnSummary.faceCrop(frame.image, points.x, points.y))).also { face = it }
                return made.second.copyOf()
            }

            override fun summary(): String = buildString {
                append("iriscan-head-turn-v1")
                append(";challenge=").append(serverChallenge ?: "")
                append(";session=").append(sessionId)
                append(";state=").append(state.name)
                append(";steps=").append(challenge.steps.joinToString(","))
                append(";parallax=").append(parallaxScores.joinToString(",") { HeadTurnSummary.number(it) })
                append(";light=").append(lightScore?.let { HeadTurnSummary.number(it) } ?: "")
                append(";signals=").append(integritySignals.sorted().joinToString(","))
                append(";face=").append(faceImage()?.let { SHA256.digest(it).toHexLower() } ?: "")
            }

            override fun onFrame(image: NativeImage, timestampMillis: Long): HeadTurnLivenessState {
                if (ended) return state
                frameIntegrity.onFrame(timestampMillis)
                if (props.integrity.rejectCompromisedDevice && device.isNotEmpty()) {
                    state = HeadTurnLivenessState.UNTRUSTED_CAPTURE
                    return state
                }
                val frame = Frame(image)
                val s = sessionState(session.onFrame(frame, position.detectPosition(image), timestampMillis))
                if (frame.decoded.isInitialized()) frameIntegrity.onImage(frame.image)
                state = if (props.integrity.rejectIrregularFrames &&
                    frameIntegrity.signals.any { it in CaptureIntegritySignals.FRAMES }
                ) HeadTurnLivenessState.UNTRUSTED_CAPTURE else s
                return state
            }

            private fun sessionState(s: HeadTurnSession.State): HeadTurnLivenessState =
                when (s) {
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
