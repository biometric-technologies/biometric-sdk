package net.iriscan.sdk.face.impl

import net.iriscan.sdk.core.image.Image
import net.iriscan.sdk.face.ColourChallenge
import net.iriscan.sdk.face.TorchChallenge
import kotlin.random.Random

/**
 * The light part of an active liveness check, before the head turns: while the person looks straight at the
 * phone, the app lights the face with a random sequence, the screen's colours on the front camera
 * ([ColourChallenge]) or the torch on the back camera ([TorchChallenge]), and the face must follow it. A video
 * replayed on a screen was filmed earlier and cannot follow a random sequence, even when the attacker switches
 * clips to follow the head-turn prompts; a print or a photo on a screen is left to the parallax check.
 *
 * The sequence starts on the first straight frame with a face mesh; the skin box (the middle of the mesh) is
 * taken from that mesh and from a new one every [MESH_EVERY] frames. Each straight frame then gives a sample of
 * the box: its mean colour on the front camera, its median brightness on the back camera. Once the sequence and
 * the longest camera lag the scores look for are over, the score decides.
 *
 * Exactly one of [colour] and [torch] is set. [threshold] is the lowest score that passes. Not thread-safe.
 */
internal class LightCheck<F>(
    val colour: ColourChallenge?,
    val torch: TorchChallenge?,
    val threshold: Double,
    /** How long to wait for a straight face with a mesh before the sequence can start. */
    private val startTimeoutMillis: Long,
    private val mesh: (F) -> FaceMeshPoints?,
    private val image: (F) -> Image,
) {
    init {
        require((colour == null) != (torch == null)) { "Set exactly one of colour and torch" }
        require(threshold.isFinite()) { "threshold must be a number" }
        require(startTimeoutMillis > 0) { "startTimeoutMillis must be positive" }
    }

    sealed class State {
        /** Waiting for a straight face to start the sequence on. */
        data object Waiting : State()

        data object Running : State()

        data class Passed(val score: Double) : State()

        /** [score] is null when the sequence never started (no face). */
        data class Failed(val score: Double?) : State()
    }

    var state: State = State.Waiting
        private set

    private val durationMillis = colour?.durationMillis ?: torch!!.durationMillis
    private var firstFrame = NOT_STARTED
    private var start = NOT_STARTED
    private var elapsed = -1L
    private var box: IntArray? = null
    private var frames = 0
    private val colourSamples = ArrayList<ColourChallenge.Sample>()
    private val torchSamples = ArrayList<TorchChallenge.Sample>()

    /** The colour to fill the screen with now (front camera); null before and after the sequence. */
    val screenColour: ColourChallenge.Colour?
        get() = if (state == State.Running) colour?.colourAt(elapsed) else null

    /** Whether the torch should be on now (back camera); false before and after the sequence. */
    val torchOn: Boolean
        get() = state == State.Running && torch?.torchOnAt(elapsed) == true

    /** Feeds one frame with its head direction (0 straight) taken at [timestampMillis]; returns the new state. */
    fun onFrame(frame: F, direction: Int, timestampMillis: Long): State {
        when (state) {
            is State.Passed, is State.Failed -> return state
            State.Waiting -> {
                if (firstFrame == NOT_STARTED) firstFrame = timestampMillis
                if (timestampMillis - firstFrame > startTimeoutMillis) {
                    state = State.Failed(null)
                    return state
                }
                if (direction != 0) return state
                val m = mesh(frame) ?: return state
                box = skinBox(m)
                start = timestampMillis
                elapsed = 0
                state = State.Running
                sample(frame, direction)
            }
            State.Running -> {
                elapsed = timestampMillis - start
                if (elapsed >= durationMillis + TAIL_MILLIS) {
                    val s = colour?.score(colourSamples) ?: torch!!.score(torchSamples)
                    state = if (s >= threshold) State.Passed(s) else State.Failed(s)
                    return state
                }
                if (++frames % MESH_EVERY == 0) mesh(frame)?.let { box = skinBox(it) }
                sample(frame, direction)
            }
        }
        return state
    }

    private fun sample(frame: F, direction: Int) {
        if (direction != 0 || elapsed >= durationMillis + TAIL_MILLIS) return
        val b = box ?: return
        val img = image(frame)
        if (colour != null) {
            val rgb = meanRgb(img, b) ?: return
            colourSamples += ColourChallenge.Sample(elapsed, rgb[0], rgb[1], rgb[2])
        } else {
            val luma = medianLuma(img, b) ?: return
            torchSamples += TorchChallenge.Sample(elapsed, luma)
        }
    }

    companion object {
        private const val NOT_STARTED = Long.MIN_VALUE

        /** The longest camera lag the scores look for (330 ms), and a frame more. */
        const val TAIL_MILLIS = 400L

        /** A new mesh, and so a new skin box, every this many frames while the sequence runs. */
        const val MESH_EVERY = 6

        /** Colours of the screen sequence ([screenChallenge]). */
        const val SCREEN_COLOURS = 12

        /** How long each colour of the screen sequence is shown. */
        const val SCREEN_STEP_MILLIS = 300L

        /**
         * The screen sequence of the head-turn check: [SCREEN_COLOURS] random colours of [SCREEN_STEP_MILLIS]
         * each, 3.6 s in all. With six colours a video recorded under another random sequence matches this one by
         * chance too often; twelve make that rarer. At 300 ms a step still keeps five or six frames in the
         * middle of each step that the score compares at 30 frames a second, and two or three at 15.
         */
        fun screenChallenge(random: Random = Random.Default): ColourChallenge =
            ColourChallenge.random(SCREEN_COLOURS, random, SCREEN_STEP_MILLIS)

        /** Steps of the torch pattern ([torchChallenge]), 500 ms each. */
        const val TORCH_STEPS = 13

        /**
         * The torch pattern of the head-turn check: [TORCH_STEPS] random on and off steps of 500 ms, 6.5 s in all. An
         * on or off step tells less than a colour, so with eight steps a video recorded under another random pattern
         * matches this one by chance too often; thirteen make that rarer. The steps stay at 500 ms: the score looks
         * for camera lags of up to 330 ms, and with shorter steps that search reaches most of a step, so a recording
         * that is a step off can line up. A step keeps nine or ten frames in its middle, where the score compares, at
         * 30 frames a second, and four or five at 15.
         */
        fun torchChallenge(random: Random = Random.Default): TorchChallenge = TorchChallenge.random(TORCH_STEPS, random)

        /**
         * The middle of the mesh's bounding box, a fifth of it off each side: forehead, eyes, nose and cheeks, with
         * little hair or background. [left, top, right, bottom) in pixels.
         */
        fun skinBox(m: FaceMeshPoints): IntArray {
            val x0 = m.x.min()
            val x1 = m.x.max()
            val y0 = m.y.min()
            val y1 = m.y.max()
            val dx = 0.2 * (x1 - x0)
            val dy = 0.2 * (y1 - y0)
            return intArrayOf((x0 + dx).toInt(), (y0 + dy).toInt(), (x1 - dx).toInt() + 1, (y1 - dy).toInt() + 1)
        }

        private fun clip(img: Image, b: IntArray): IntArray? {
            val l = b[0].coerceAtLeast(0)
            val t = b[1].coerceAtLeast(0)
            val r = b[2].coerceAtMost(img.width)
            val bottom = b[3].coerceAtMost(img.height)
            return if (l >= r || t >= bottom) null else intArrayOf(l, t, r, bottom)
        }

        /** Mean R, G, B of the box in a packed RGB image, as [ColourChallenge.meanRgb]; null if the box is empty. */
        fun meanRgb(img: Image, box: IntArray): DoubleArray? {
            val (l, t, r, b) = clip(img, box) ?: return null
            var sr = 0.0
            var sg = 0.0
            var sb = 0.0
            for (y in t until b) for (x in l until r) {
                val c = img[x, y]
                sr += (c ushr 16) and 0xFF
                sg += (c ushr 8) and 0xFF
                sb += c and 0xFF
            }
            val n = ((r - l) * (b - t)).toDouble()
            return doubleArrayOf(sr / n, sg / n, sb / n)
        }

        /** Median grey level of the box in a packed RGB image, as [TorchChallenge.medianLuma]; null if empty. */
        fun medianLuma(img: Image, box: IntArray): Double? {
            val (l, t, r, b) = clip(img, box) ?: return null
            val histogram = IntArray(256)
            for (y in t until b) for (x in l until r) {
                val c = img[x, y]
                val v = 0.299 * ((c ushr 16) and 0xFF) + 0.587 * ((c ushr 8) and 0xFF) + 0.114 * (c and 0xFF)
                histogram[v.toInt().coerceIn(0, 255)]++
            }
            val half = (r - l) * (b - t) / 2
            var seen = 0
            for (v in 0..255) {
                seen += histogram[v]
                if (seen > half) return v.toDouble()
            }
            return 255.0
        }
    }
}
