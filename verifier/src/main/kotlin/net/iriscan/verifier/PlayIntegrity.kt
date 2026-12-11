package net.iriscan.verifier

import net.iriscan.verifier.internal.Json
import java.math.BigDecimal
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.time.Clock
import java.time.Duration
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Verifies a Google Play Integrity verdict over a liveness summary.
 *
 * On the phone, request a token with the SHA-256 of the UTF-8 bytes of `HeadTurnLivenessCheck.summary()`:
 * a standard request with `requestHash` = that digest in lowercase hex, or a classic request with `nonce` = that
 * digest in base64url without padding. Send the summary and the token.
 *
 * On the server, either decrypt and verify the token here with the keys from the Play Console (Release > App
 * integrity > Response encryption, "Manage and download my response encryption keys"), [verifyToken], or decode it
 * with Google's `decodeIntegrityToken` API and pass the JSON verdict to [verifyPayload].
 *
 * The verdict must be for [packageName], signed with one of [certificateSha256Digests] (hex or base64, as the Play
 * Console shows them), recognised by Play, made within [maxAge] and on a device whose `deviceRecognitionVerdict`
 * contains [requiredDeviceVerdict].
 */
public class PlayIntegrityVerifier @JvmOverloads constructor(
    private val packageName: String,
    certificateSha256Digests: Set<String>,
    /** The base64 AES-256 decryption key from the Play Console; null when you only use [verifyPayload]. */
    decryptionKey: String? = null,
    /** The base64 EC verification key (X.509 DER) from the Play Console; null when you only use [verifyPayload]. */
    verificationKey: String? = null,
    private val maxAge: Duration = Duration.ofMinutes(2),
    private val requiredDeviceVerdict: String = "MEETS_DEVICE_INTEGRITY",
    /** Also require `appLicensingVerdict` LICENSED (the app was installed or bought from Play). */
    private val requireLicensed: Boolean = false,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val digests: List<ByteArray> = certificateSha256Digests.map { digestBytes(it) }
    private val aesKey: SecretKey? = decryptionKey?.let {
        val raw = Base64.getDecoder().decode(it)
        require(raw.size == 32) { "decryptionKey must be 32 bytes" }
        SecretKeySpec(raw, "AES")
    }
    private val ecKey = verificationKey?.let {
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(it)))
    }

    init {
        require(packageName.isNotBlank()) { "packageName is empty" }
        require(digests.isNotEmpty()) { "at least one certificate digest is needed" }
        require(!maxAge.isNegative && !maxAge.isZero) { "maxAge must be positive" }
    }

    /** Decrypts and verifies [token] locally, then checks the verdict as [verifyPayload] does. */
    public fun verifyToken(token: String, clientData: ByteArray) {
        val key = aesKey ?: throw IllegalStateException("no decryptionKey configured")
        val verify = ecKey ?: throw IllegalStateException("no verificationKey configured")
        val jws = decryptJwe(token, key)
        verifyPayload(verifyJws(jws, verify), clientData)
    }

    /** Checks a decoded verdict ([json]: the `tokenPayloadExternal` object) for [clientData]. */
    public fun verifyPayload(json: String, clientData: ByteArray) {
        val root = try {
            Json.parse(json) as? Map<*, *> ?: invalid("verdict is not a JSON object")
        } catch (e: Json.Error) {
            invalid("verdict JSON: ${e.message}")
        }
        val request = root["requestDetails"] as? Map<*, *> ?: invalid("no requestDetails")
        val app = root["appIntegrity"] as? Map<*, *> ?: invalid("no appIntegrity")
        val device = root["deviceIntegrity"] as? Map<*, *> ?: invalid("no deviceIntegrity")

        if (request["requestPackageName"] != packageName) invalid("requested by ${request["requestPackageName"]}")
        val digest = sha256(clientData)
        val hex = digest.joinToString("") { "%02x".format(it) }
        val b64 = Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        val bound = request["requestHash"] ?: request["nonce"] ?: invalid("no requestHash or nonce")
        if (bound != hex && (bound as? String)?.trimEnd('=') != b64) notForData("requestHash or nonce is not this summary")

        val timestamp = when (val t = request["timestampMillis"]) {
            is String -> t.toLongOrNull()
            is BigDecimal -> t.toLong()
            else -> null
        } ?: invalid("no timestampMillis")
        val age = clock.millis() - timestamp
        if (age > maxAge.toMillis() || age < -maxAge.toMillis()) {
            throw VerificationException(Reason.ATTESTATION_STALE, "verdict made ${age / 1000} s ago")
        }

        if (app["appRecognitionVerdict"] != "PLAY_RECOGNIZED") {
            throw VerificationException(Reason.DEVICE_NOT_TRUSTED, "app verdict ${app["appRecognitionVerdict"]}")
        }
        if (app["packageName"] != packageName) invalid("app package ${app["packageName"]}")
        val certs = (app["certificateSha256Digest"] as? List<*>)?.map { digestBytes(it as? String ?: "") }
            ?: invalid("no certificateSha256Digest")
        if (certs.none { c -> digests.any { MessageDigest.isEqual(it, c) } }) invalid("app signed with another certificate")

        val verdicts = (device["deviceRecognitionVerdict"] as? List<*>) ?: emptyList<Any?>()
        if (requiredDeviceVerdict !in verdicts) {
            throw VerificationException(Reason.DEVICE_NOT_TRUSTED, "device verdict $verdicts")
        }
        if (requireLicensed) {
            val licence = (root["accountDetails"] as? Map<*, *>)?.get("appLicensingVerdict")
            if (licence != "LICENSED") throw VerificationException(Reason.DEVICE_NOT_TRUSTED, "licensing $licence")
        }
    }

    private fun decryptJwe(token: String, key: SecretKey): String {
        val parts = token.split('.')
        if (parts.size != 5) invalid("token is not a JWE")
        val header = jsonObject(b64url(parts[0]), "JWE header")
        if (header["alg"] != "A256KW" || header["enc"] != "A256GCM") invalid("JWE ${header["alg"]}/${header["enc"]}")
        return try {
            val cek = Cipher.getInstance("AESWrap").run {
                init(Cipher.UNWRAP_MODE, key)
                unwrap(b64url(parts[1]), "AES", Cipher.SECRET_KEY) as SecretKey
            }
            val plain = Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, cek, GCMParameterSpec(128, b64url(parts[2])))
                updateAAD(parts[0].toByteArray(Charsets.US_ASCII))
                doFinal(b64url(parts[3]) + b64url(parts[4]))
            }
            String(plain, Charsets.UTF_8)
        } catch (e: VerificationException) {
            throw e
        } catch (e: Exception) {
            invalid("token does not decrypt with the decryption key")
        }
    }

    private fun verifyJws(jws: String, key: java.security.PublicKey): String {
        val parts = jws.split('.')
        if (parts.size != 3) invalid("payload is not a JWS")
        val header = jsonObject(b64url(parts[0]), "JWS header")
        if (header["alg"] != "ES256") invalid("JWS alg ${header["alg"]}")
        val ok = try {
            Signature.getInstance("SHA256withECDSAinP1363Format").run {
                initVerify(key)
                update("${parts[0]}.${parts[1]}".toByteArray(Charsets.US_ASCII))
                verify(b64url(parts[2]))
            }
        } catch (e: Exception) {
            false
        }
        if (!ok) invalid("verdict signature does not verify with the verification key")
        return String(b64url(parts[1]), Charsets.UTF_8)
    }

    private fun jsonObject(bytes: ByteArray, what: String): Map<*, *> = try {
        Json.parse(String(bytes, Charsets.UTF_8)) as? Map<*, *> ?: invalid("$what is not an object")
    } catch (e: Json.Error) {
        invalid("$what: ${e.message}")
    }

    private fun b64url(s: String): ByteArray = try {
        Base64.getUrlDecoder().decode(s)
    } catch (e: IllegalArgumentException) {
        invalid("token is not base64url")
    }

    private fun digestBytes(text: String): ByteArray {
        val t = text.trim().replace(":", "")
        val bytes = if (Regex("[0-9a-fA-F]{64}").matches(t)) {
            ByteArray(32) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        } else {
            decodeBase64(t.trimEnd('='), "certificate digest")
        }
        if (bytes.size != 32) invalid("certificate digest is not SHA-256")
        return bytes
    }
}
