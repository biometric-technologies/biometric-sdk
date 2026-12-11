package net.iriscan.verifier

/** Why a result was not accepted. */
public enum class Reason {
    /** The summary line is not a v1 head-turn summary. */
    MALFORMED_SUMMARY,

    /** The challenge in the summary was not issued by this server, has expired or was already used. */
    UNKNOWN_CHALLENGE,

    /** The platform attestation is missing, malformed, not signed by the platform or not for this app. */
    ATTESTATION_INVALID,

    /** The attestation is valid but was made over different data than this summary. */
    ATTESTATION_NOT_FOR_SUMMARY,

    /** The platform says the app or the device does not meet the required integrity. */
    DEVICE_NOT_TRUSTED,

    /** The attestation is older than allowed, or its counter did not increase (a replayed assertion). */
    ATTESTATION_STALE,

    /** The check on the phone did not end in `PASSED`. */
    NOT_PASSED,

    /** No left or right turn, or a turn without a score: the head-turn measurement did not happen. */
    NO_TURN_MEASURED,

    /** A turn scored below the server's parallax threshold. */
    PARALLAX_BELOW_THRESHOLD,

    /** The policy requires the light sequence and it is missing or scored below the threshold. */
    LIGHT_NOT_FOLLOWED,

    /** The SDK reported a capture integrity signal that the policy rejects. */
    INTEGRITY_SIGNAL,

    /**
     * The face image sent with the result is not the face the check measured (its SHA-256 is not the summary's
     * `face=`), or no face image was sent and the policy requires one.
     */
    FACE_NOT_FROM_CHECK,
}

/** Thrown by the parsers and attestation verifiers; [HeadTurnVerifier] turns it into a rejected [Verdict]. */
public class VerificationException(public val reason: Reason, message: String) : Exception(message)

/**
 * The outcome of [HeadTurnVerifier.verify]: accepted only when [reasons] is empty. [summary] is null when the line
 * could not be read. [details] says in words what failed, for logs; do not show it to the person being checked.
 */
public class Verdict internal constructor(
    public val summary: HeadTurnSummary?,
    public val reasons: List<Reason>,
    public val details: List<String>,
) {
    public val accepted: Boolean get() = reasons.isEmpty()

    override fun toString(): String =
        if (accepted) "accepted" else "rejected: " + reasons.zip(details).joinToString("; ") { (r, d) -> "$r ($d)" }
}
