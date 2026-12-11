package net.iriscan.verifier

import net.iriscan.verifier.internal.Cbor
import net.iriscan.verifier.internal.Der
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.cert.CertPathValidator
import java.security.cert.CertificateFactory
import java.security.cert.PKIXParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec
import java.time.Clock
import java.util.Base64
import java.util.Date

/**
 * A key that [AppAttestVerifier.verifyAttestation] has accepted. Store it with its [keyId] and the last [counter]
 * and give both to [AppAttestVerifier.verifyAssertion] for every result the app sends with that key.
 */
public class AppAttestKey(
    /** The key id the app got from `DCAppAttestService.generateKey`, base64 as the app has it. */
    public val keyId: String,
    /** The public key, X.509 SubjectPublicKeyInfo DER (the form [PublicKey.getEncoded] returns). */
    public val publicKey: ByteArray,
    /** The highest assertion counter accepted so far; 0 right after attestation. */
    public val counter: Long,
    /** True for a key made by the development environment (`appattestdevelop`). */
    public val development: Boolean,
    /** Apple's receipt from the attestation, for fraud-risk checks with Apple's server; not used here. */
    public val receipt: ByteArray,
)

/**
 * Verifies Apple App Attest offline, as Apple's "Validating apps that connect to your server" describes:
 *
 * 1. Once per app install, [verifyAttestation]: the app calls `DCAppAttestService.attestKey(keyId,
 *    clientDataHash: SHA256(challenge))` with a challenge from your [ChallengeStore], and sends the key id and the
 *    attestation object. Store the returned [AppAttestKey].
 * 2. For every liveness result, [verifyAssertion]: the app calls `generateAssertion(keyId, clientDataHash:
 *    SHA256(summary))` over the UTF-8 bytes of `HeadTurnLivenessCheck.summary()`, and sends the summary and the
 *    assertion. [HeadTurnVerifier] does this step for you.
 *
 * [rootCertificate] is Apple's App Attestation Root CA
 * (https://www.apple.com/certificateauthority/Apple_App_Attestation_Root_CA.pem); load it with [loadCertificate]
 * from a copy you ship with your server. [appId] is your team id and bundle id, `TEAMID.com.example.app`.
 * Development keys are refused unless [allowDevelopment].
 */
public class AppAttestVerifier @JvmOverloads constructor(
    private val rootCertificate: X509Certificate,
    appId: String,
    private val allowDevelopment: Boolean = false,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val rpIdHash = sha256(appId.toByteArray(Charsets.UTF_8))

    init {
        require(Regex("[A-Z0-9]{10}\\.[A-Za-z0-9.\\-]+").matches(appId)) { "appId must be TEAMID.bundle.id" }
    }

    public companion object {
        private const val NONCE_OID = "1.2.840.113635.100.8.2"
        private val AAGUID_PRODUCTION = "appattest".toByteArray() + ByteArray(7)
        private val AAGUID_DEVELOPMENT = "appattestdevelop".toByteArray()

        /** Reads one X.509 certificate, PEM or DER. */
        @JvmStatic
        public fun loadCertificate(bytes: ByteArray): X509Certificate =
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(bytes)) as X509Certificate
    }

    /**
     * Checks an attestation object made with `clientDataHash = SHA256(challenge)` for [keyId] (base64). Checking
     * and consuming [challenge] is up to you, as for any other request.
     */
    public fun verifyAttestation(attestationObject: ByteArray, keyId: String, challenge: ByteArray): AppAttestKey {
        val keyIdBytes = decodeBase64(keyId, "key id")
        val root = cbor(attestationObject)
        if (root["fmt"] != "apple-appattest") invalid("attestation format ${root["fmt"]}")
        val statement = root["attStmt"] as? Map<*, *> ?: invalid("no attStmt")
        val chain = (statement["x5c"] as? List<*>)?.map { it as? ByteArray ?: invalid("x5c entry is not bytes") }
            ?: invalid("no x5c")
        if (chain.size < 2) invalid("x5c has ${chain.size} certificates")
        val receipt = statement["receipt"] as? ByteArray ?: ByteArray(0)
        val authData = root["authData"] as? ByteArray ?: invalid("no authData")

        // 1. The certificate chain ends at Apple's App Attestation root.
        val certs = try {
            chain.map { loadCertificate(it) }
        } catch (e: Exception) {
            invalid("x5c: ${e.message}")
        }
        validateChain(certs)
        val leaf = certs[0]

        // 2-4. The nonce in the leaf certificate is SHA256(authData || SHA256(challenge)).
        val nonce = sha256(authData + sha256(challenge))
        if (!MessageDigest.isEqual(nonce, nonceExtension(leaf))) invalid("nonce does not match the challenge")

        // 5. The key id is the SHA-256 of the leaf's public key point.
        val point = uncompressedPoint(leaf.publicKey)
        if (!MessageDigest.isEqual(sha256(point), keyIdBytes)) invalid("key id is not the attested key")

        // 6-9. authData: this app, counter 0, the App Attest environment, the credential id is the key id.
        val auth = AuthData.parse(authData, attested = true)
        if (!MessageDigest.isEqual(auth.rpIdHash, rpIdHash)) invalid("attested for another app")
        if (auth.counter != 0L) invalid("attestation counter ${auth.counter}")
        val development = when {
            auth.aaguid.contentEquals(AAGUID_PRODUCTION) -> false
            auth.aaguid.contentEquals(AAGUID_DEVELOPMENT) -> true
            else -> invalid("unknown aaguid")
        }
        if (development && !allowDevelopment) invalid("development key")
        if (!MessageDigest.isEqual(auth.credentialId, keyIdBytes)) invalid("credential id is not the key id")

        return AppAttestKey(keyId, leaf.publicKey.encoded, 0, development, receipt)
    }

    /**
     * Checks an assertion made with `clientDataHash = SHA256(clientData)` by [key], whose last accepted counter is
     * [AppAttestKey.counter]. Returns the key with the new counter; store it before accepting the request, so the
     * same assertion is not accepted twice.
     */
    public fun verifyAssertion(assertion: ByteArray, clientData: ByteArray, key: AppAttestKey): AppAttestKey {
        val root = cbor(assertion)
        val signature = root["signature"] as? ByteArray ?: invalid("no signature")
        val authData = root["authenticatorData"] as? ByteArray ?: invalid("no authenticatorData")
        val publicKey = try {
            java.security.KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(key.publicKey))
        } catch (e: Exception) {
            invalid("stored public key: ${e.message}")
        }
        val nonce = sha256(authData + sha256(clientData))
        val valid = try {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(publicKey)
                update(nonce)
                verify(signature)
            }
        } catch (e: Exception) {
            false
        }
        if (!valid) notForData("assertion signature does not verify over this data")
        val auth = AuthData.parse(authData, attested = false)
        if (!MessageDigest.isEqual(auth.rpIdHash, rpIdHash)) invalid("assertion for another app")
        if (auth.counter <= key.counter) {
            throw VerificationException(Reason.ATTESTATION_STALE, "counter ${auth.counter} not above ${key.counter}")
        }
        return AppAttestKey(key.keyId, key.publicKey, auth.counter, key.development, key.receipt)
    }

    private fun validateChain(certs: List<X509Certificate>) {
        try {
            val factory = CertificateFactory.getInstance("X.509")
            val path = factory.generateCertPath(certs)
            val params = PKIXParameters(setOf(TrustAnchor(rootCertificate, null))).apply {
                isRevocationEnabled = false
                date = Date.from(clock.instant())
            }
            CertPathValidator.getInstance("PKIX").validate(path, params)
        } catch (e: Exception) {
            invalid("certificate chain: ${e.message}")
        }
    }

    private fun nonceExtension(cert: X509Certificate): ByteArray {
        val ext = cert.getExtensionValue(NONCE_OID) ?: invalid("no nonce extension")
        return try {
            // OCTET STRING { SEQUENCE { [1] { OCTET STRING nonce } } }
            val seq = Der.only(Der.only(ext, 0x04), 0x30)
            Der.only(Der.only(seq, 0xA1), 0x04)
        } catch (e: IllegalArgumentException) {
            invalid("nonce extension: ${e.message}")
        }
    }

    private fun uncompressedPoint(key: PublicKey): ByteArray {
        val ec = key as? ECPublicKey ?: invalid("attested key is not EC")
        val size = (ec.params.curve.field.fieldSize + 7) / 8
        fun fixed(v: java.math.BigInteger): ByteArray {
            val raw = v.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
            if (raw.size > size) invalid("EC coordinate too long")
            return ByteArray(size - raw.size) + raw
        }
        return byteArrayOf(4) + fixed(ec.w.affineX) + fixed(ec.w.affineY)
    }

    private class AuthData(
        val rpIdHash: ByteArray,
        val counter: Long,
        val aaguid: ByteArray,
        val credentialId: ByteArray,
    ) {
        companion object {
            fun parse(d: ByteArray, attested: Boolean): AuthData {
                if (d.size < 37) invalid("authData too short")
                val counter = (33 until 37).fold(0L) { acc, i -> (acc shl 8) or (d[i].toLong() and 0xFF) }
                if (!attested) return AuthData(d.copyOfRange(0, 32), counter, ByteArray(0), ByteArray(0))
                if (d.size < 55) invalid("authData has no attested credential")
                val idLength = ((d[53].toInt() and 0xFF) shl 8) or (d[54].toInt() and 0xFF)
                if (d.size < 55 + idLength) invalid("authData credential id too short")
                return AuthData(d.copyOfRange(0, 32), counter, d.copyOfRange(37, 53), d.copyOfRange(55, 55 + idLength))
            }
        }
    }

    private fun cbor(bytes: ByteArray): Map<*, *> = try {
        Cbor.decode(bytes) as? Map<*, *> ?: invalid("CBOR is not a map")
    } catch (e: Cbor.Error) {
        invalid(e.message ?: "CBOR")
    }
}

internal fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

internal fun decodeBase64(text: String, what: String): ByteArray = try {
    if (text.contains('-') || text.contains('_')) Base64.getUrlDecoder().decode(text) else Base64.getDecoder().decode(text)
} catch (e: IllegalArgumentException) {
    invalid("$what is not base64")
}

internal fun invalid(message: String): Nothing = throw VerificationException(Reason.ATTESTATION_INVALID, message)

internal fun notForData(message: String): Nothing =
    throw VerificationException(Reason.ATTESTATION_NOT_FOR_SUMMARY, message)
