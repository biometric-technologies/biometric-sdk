package net.iriscan.verifier

import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Where the server keeps App Attest keys between requests. Implementations must be safe to call from several
 * threads; [replace] must be atomic (compare and set), so that two requests with the same assertion cannot both
 * pass.
 */
public interface AppAttestKeyStore {
    public fun get(keyId: String): AppAttestKey?

    /** Stores a newly attested key; false if [key]'s id is already stored. */
    public fun add(key: AppAttestKey): Boolean

    /** Replaces [old] by [new] only if [old] is still the stored value (same counter); false otherwise. */
    public fun replace(old: AppAttestKey, new: AppAttestKey): Boolean
}

/** An [AppAttestKeyStore] in this process's memory, for tests and single-instance servers. */
public class InMemoryAppAttestKeyStore : AppAttestKeyStore {
    private val keys = ConcurrentHashMap<String, AppAttestKey>()

    override fun get(keyId: String): AppAttestKey? = keys[keyId]

    override fun add(key: AppAttestKey): Boolean = keys.putIfAbsent(key.keyId, key) == null

    override fun replace(old: AppAttestKey, new: AppAttestKey): Boolean {
        require(old.keyId == new.keyId) { "key ids differ" }
        return keys.replace(old.keyId, old, new)
    }
}

/**
 * Decides on the server whether a head-turn liveness result from the SDK can be trusted. It checks, in order:
 *
 * 1. that the summary line is a well-formed v1 summary;
 * 2. the platform attestation over exactly that line (Play Integrity on Android, App Attest on iOS), so the line was
 *    produced by your app on a real device and not edited;
 * 3. that the line carries a challenge from [challenges], not used before and not expired, so it is not a replay;
 * 4. the [policy], against the scores in the line: passed, every turn above the server's threshold, the light
 *    sequence if required, no rejected integrity signal;
 * 5. that the face image sent with the result is the face the check measured: its SHA-256 is the line's `face=`
 *    (required unless [LivenessPolicy.requireFaceImage] is off).
 *
 * Every failed check is listed in the [Verdict]. The flow:
 *
 * - server: `challenges.issue()` and send it to the app;
 * - app: `livenessHeadTurn.start(challenge)`, run the check, take `summary()` and `faceImage()`, request the
 *   attestation over the SHA-256 of the summary's UTF-8 bytes, send the summary, the attestation and the face image;
 * - server: [verifyAndroid], [verifyAndroidPayload] or [verifyIos]; once accepted, match or store that face image.
 */
public class HeadTurnVerifier @JvmOverloads constructor(
    private val challenges: ChallengeStore,
    private val policy: LivenessPolicy,
    private val playIntegrity: PlayIntegrityVerifier? = null,
    private val appAttest: AppAttestVerifier? = null,
    private val appAttestKeys: AppAttestKeyStore? = null,
) {
    init {
        require((appAttest == null) == (appAttestKeys == null)) { "appAttest and appAttestKeys go together" }
    }

    /**
     * Android: [integrityToken] is the encrypted Play Integrity token, decrypted here with the configured keys;
     * [faceImage] the bytes of `faceImage()` as the app sent them.
     */
    @JvmOverloads
    public fun verifyAndroid(summary: String, integrityToken: String, faceImage: ByteArray? = null): Verdict =
        verify(summary, faceImage) { s ->
            val play = playIntegrity ?: throw IllegalStateException("no PlayIntegrityVerifier configured")
            play.verifyToken(integrityToken, s.line.toByteArray(Charsets.UTF_8))
        }

    /** Android: [verdictJson] is the verdict as Google's `decodeIntegrityToken` returned it. */
    @JvmOverloads
    public fun verifyAndroidPayload(summary: String, verdictJson: String, faceImage: ByteArray? = null): Verdict =
        verify(summary, faceImage) { s ->
            val play = playIntegrity ?: throw IllegalStateException("no PlayIntegrityVerifier configured")
            play.verifyPayload(verdictJson, s.line.toByteArray(Charsets.UTF_8))
        }

    /** iOS: [assertion] from `DCAppAttestService.generateAssertion(keyId, clientDataHash: SHA256(summary))`. */
    @JvmOverloads
    public fun verifyIos(summary: String, keyId: String, assertion: ByteArray, faceImage: ByteArray? = null): Verdict =
        verify(summary, faceImage) { s ->
            val verifier = appAttest ?: throw IllegalStateException("no AppAttestVerifier configured")
            val keys = appAttestKeys!!
            val key = keys.get(keyId) ?: invalid("unknown App Attest key")
            val updated = verifier.verifyAssertion(assertion, s.line.toByteArray(Charsets.UTF_8), key)
            if (!keys.replace(key, updated)) {
                throw VerificationException(Reason.ATTESTATION_STALE, "the key was used by another request at the same time")
            }
        }

    /**
     * iOS, once per install: checks the attestation of a new App Attest key made with `clientDataHash =
     * SHA256(challenge)` over the UTF-8 bytes of a challenge from [challenges], and stores the key. Returns null on
     * success, or the reason.
     */
    public fun registerIosKey(keyId: String, attestationObject: ByteArray, challenge: String): VerificationException? {
        val verifier = appAttest ?: throw IllegalStateException("no AppAttestVerifier configured")
        if (!challenges.consume(challenge)) return VerificationException(Reason.UNKNOWN_CHALLENGE, "challenge not issued or used")
        return try {
            val key = verifier.verifyAttestation(attestationObject, keyId, challenge.toByteArray(Charsets.UTF_8))
            if (!appAttestKeys!!.add(key)) VerificationException(Reason.ATTESTATION_INVALID, "key id already registered") else null
        } catch (e: VerificationException) {
            e
        }
    }

    /**
     * No attestation: the line is checked for its challenge and the policy only. Anyone who can call your API can
     * write such a line, so use this only where the result does not grant anything (tests, demos, a desktop app
     * with its own trust).
     */
    @JvmOverloads
    public fun verifyUnattested(summary: String, faceImage: ByteArray? = null): Verdict = verify(summary, faceImage) { }

    private fun verify(line: String, faceImage: ByteArray?, attest: (HeadTurnSummary) -> Unit): Verdict {
        val summary = try {
            HeadTurnSummary.parse(line)
        } catch (e: VerificationException) {
            return Verdict(null, listOf(e.reason), listOf(e.message ?: ""))
        }
        val reasons = ArrayList<Reason>()
        val details = ArrayList<String>()
        try {
            attest(summary)
        } catch (e: VerificationException) {
            reasons += e.reason
            details += e.message ?: ""
        }
        if (summary.challenge.isEmpty() || !challenges.consume(summary.challenge)) {
            reasons += Reason.UNKNOWN_CHALLENGE
            details += if (summary.challenge.isEmpty()) "no challenge in the summary" else "challenge not issued, expired or used"
        }
        for ((reason, detail) in policy.check(summary)) {
            reasons += reason
            details += detail
        }
        val faceProblem = when {
            faceImage != null && summary.faceDigest == null -> "a face image was sent but the check measured no face"
            faceImage != null && !MessageDigest.isEqual(
                sha256(faceImage).joinToString("") { "%02x".format(it) }.toByteArray(),
                summary.faceDigest!!.toByteArray(),
            ) -> "the face image is not the face the check measured"
            faceImage == null && policy.requireFaceImage -> "no face image was sent"
            else -> null
        }
        if (faceProblem != null) {
            reasons += Reason.FACE_NOT_FROM_CHECK
            details += faceProblem
        }
        return Verdict(summary, reasons, details)
    }
}
