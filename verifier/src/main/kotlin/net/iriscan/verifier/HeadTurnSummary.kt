package net.iriscan.verifier

/**
 * The line that the SDK's head-turn check returns from `HeadTurnLivenessCheck.summary()`, read field by field:
 *
 * `iriscan-head-turn-v1;challenge=<server challenge>;session=<32 hex>;state=<state>;steps=1,2,4;parallax=<scores>;light=<score>;signals=<signals>;face=<SHA-256 hex>`
 *
 * [parse] accepts only that exact shape, so a line that has been edited or extended is rejected rather than read
 * in part.
 */
public class HeadTurnSummary private constructor(
    /** The line as received; what the attestation signs is its UTF-8 bytes. */
    public val line: String,
    /** The value the server passed to `start(serverChallenge)`; empty when the app passed none. */
    public val challenge: String,
    /** A random id the SDK made for the check. */
    public val session: String,
    /** The final state of the check, e.g. `PASSED`, `NOT_A_HEAD`, `TIMEOUT`. */
    public val state: String,
    /** The directions asked for, in order: 1 left, 2 right, 3 up, 4 down. */
    public val steps: List<Int>,
    /** The parallax score of every left or right turn measured, in order; NaN where the face was lost. */
    public val parallaxScores: List<Double>,
    /** The light sequence's score, or null when the check had none or did not reach it. */
    public val lightScore: Double?,
    /** The capture integrity signals the SDK found (`emulator`, `root`, `hook`, `repeated_frames`, ...). */
    public val signals: Set<String>,
    /**
     * The SHA-256 (lowercase hex) of the PNG bytes of `HeadTurnLivenessCheck.faceImage()`, the face the check
     * measured; null when no turn was measured.
     */
    public val faceDigest: String?,
) {
    public companion object {
        public const val VERSION: String = "iriscan-head-turn-v1"

        private val KEYS = listOf("challenge", "session", "state", "steps", "parallax", "light", "signals", "face")
        private val SESSION = Regex("[0-9a-f]{32}")
        private val STATE = Regex("[A-Z_]{1,40}")
        private val SIGNAL = Regex("[a-z_]{1,40}")
        private val DIGEST = Regex("[0-9a-f]{64}")
        private const val MAX_LENGTH = 4096

        /** Reads [line]; throws [VerificationException] with [Reason.MALFORMED_SUMMARY] if it is not a v1 summary. */
        @JvmStatic
        public fun parse(line: String): HeadTurnSummary {
            fun bad(what: String): Nothing = throw VerificationException(Reason.MALFORMED_SUMMARY, what)
            if (line.length > MAX_LENGTH) bad("longer than $MAX_LENGTH characters")
            val parts = line.split(';')
            if (parts.size != KEYS.size + 1 || parts[0] != VERSION) bad("not a $VERSION summary")
            val values = HashMap<String, String>()
            for ((i, key) in KEYS.withIndex()) {
                val part = parts[i + 1]
                if (!part.startsWith("$key=")) bad("field ${i + 1} is not '$key'")
                values[key] = part.substring(key.length + 1)
            }
            val challenge = values.getValue("challenge")
            if (challenge.length > 256) bad("challenge longer than 256 characters")
            val session = values.getValue("session")
            if (!SESSION.matches(session)) bad("session is not 32 hex digits")
            val state = values.getValue("state")
            if (!STATE.matches(state)) bad("state '$state'")
            val steps = list(values.getValue("steps")).map { s ->
                s.toIntOrNull()?.takeIf { it in 1..4 } ?: bad("step '$s'")
            }
            if (steps.isEmpty() || steps.size > 10) bad("${steps.size} steps")
            val parallax = list(values.getValue("parallax")).map { number(it) ?: bad("parallax score '$it'") }
            val lightText = values.getValue("light")
            val light = if (lightText.isEmpty()) null else number(lightText)?.takeIf { !it.isNaN() }
                ?: bad("light score '$lightText'")
            val signals = list(values.getValue("signals"))
            if (!signals.all { SIGNAL.matches(it) }) bad("signals '${values.getValue("signals")}'")
            val face = values.getValue("face")
            if (face.isNotEmpty() && !DIGEST.matches(face)) bad("face is not a SHA-256 in hex")
            return HeadTurnSummary(
                line, challenge, session, state, steps, parallax, light, signals.toSet(), face.ifEmpty { null },
            )
        }

        private fun list(text: String): List<String> = if (text.isEmpty()) emptyList() else text.split(',')

        /** A number as the SDK writes it (at most six decimals, no exponent), or NaN; not infinity, not padded. */
        private fun number(text: String): Double? {
            if (text == "NaN") return Double.NaN
            if (!Regex("-?[0-9]+(\\.[0-9]{1,6})?").matches(text)) return null
            return text.toDouble().takeIf { it.isFinite() }
        }
    }

    override fun toString(): String = line
}
