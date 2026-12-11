package net.iriscan.verifier

/**
 * What the server requires of a head-turn result, checked again on the server from the scores in the summary, so
 * that the decision does not rest on the app's settings alone.
 */
public class LivenessPolicy @JvmOverloads constructor(
    /**
     * Every left or right turn must score at least this. Use the value published with the SDK release the app uses
     * (or a stricter one); it has no default because it depends on how the score is measured.
     */
    public val parallaxThreshold: Double,
    /**
     * When set, the summary must carry a light-sequence score at least this high. Null: the light sequence is not
     * required (a score that is present is not checked).
     */
    public val lightThreshold: Double? = null,
    /**
     * Integrity signals that reject the result. By default the device signs (emulator, root, hook, debugger) and
     * the frame-timing signs (timestamps not increasing, a gap of more than a second, repeated frames);
     * `low_frame_rate` is reported only.
     */
    public val rejectedSignals: Set<String> = DEFAULT_REJECTED_SIGNALS,
    /**
     * Require the face image of the check (`HeadTurnLivenessCheck.faceImage()`) with every result, and its SHA-256
     * to be the summary's `face=`. Turn it off only when no face leaves the phone (the app matches on the device and
     * the server needs the liveness result alone); a face image that is sent is checked either way.
     */
    public val requireFaceImage: Boolean = true,
) {
    init {
        require(parallaxThreshold.isFinite()) { "parallaxThreshold must be a number" }
        require(lightThreshold == null || lightThreshold.isFinite()) { "lightThreshold must be a number" }
    }

    public companion object {
        @JvmField
        public val DEFAULT_REJECTED_SIGNALS: Set<String> = setOf(
            "emulator", "root", "hook", "debugger", "timestamps_not_increasing", "frame_gap", "repeated_frames",
        )
    }

    /** The reasons [summary] fails this policy, each with a short explanation; empty when it passes. */
    internal fun check(summary: HeadTurnSummary): List<Pair<Reason, String>> {
        val failed = ArrayList<Pair<Reason, String>>()
        if (summary.state != "PASSED") failed += Reason.NOT_PASSED to "state ${summary.state}"
        val turns = summary.steps.count { it == 1 || it == 2 }
        when {
            turns == 0 -> failed += Reason.NO_TURN_MEASURED to "no left or right step"
            summary.parallaxScores.size != turns ->
                failed += Reason.NO_TURN_MEASURED to "$turns left or right steps, ${summary.parallaxScores.size} scores"
        }
        val low = summary.parallaxScores.filter { it.isNaN() || it < parallaxThreshold }
        if (low.isNotEmpty()) failed += Reason.PARALLAX_BELOW_THRESHOLD to "scores $low below $parallaxThreshold"
        if (lightThreshold != null) {
            val light = summary.lightScore
            if (light == null || light < lightThreshold) {
                failed += Reason.LIGHT_NOT_FOLLOWED to "light score ${light ?: "missing"}, required $lightThreshold"
            }
        }
        val signals = summary.signals.intersect(rejectedSignals)
        if (signals.isNotEmpty()) failed += Reason.INTEGRITY_SIGNAL to "signals ${signals.sorted()}"
        return failed
    }
}
