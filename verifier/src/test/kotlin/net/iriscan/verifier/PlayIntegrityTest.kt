package net.iriscan.verifier

import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PlayIntegrityTest {
    private val clock = TestClock()
    private val signing = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val aes = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cert = ByteArray(32) { it.toByte() }
    private val b64url = Base64.getUrlEncoder().withoutPadding()

    private val verifier = PlayIntegrityVerifier(
        packageName = "net.iriscan.demo",
        certificateSha256Digests = setOf(cert.joinToString(":") { "%02X".format(it) }),
        decryptionKey = Base64.getEncoder().encodeToString(aes.encoded),
        verificationKey = Base64.getEncoder().encodeToString(signing.public.encoded),
        clock = clock,
    )

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    private fun verdict(
        bound: String = "\"requestHash\": \"${hex(MessageDigest.getInstance("SHA-256").digest(summaryLine().toByteArray()))}\"",
        timestamp: Long = clock.millis() - 5_000,
        app: String = "PLAY_RECOGNIZED",
        device: String = "\"MEETS_BASIC_INTEGRITY\", \"MEETS_DEVICE_INTEGRITY\"",
        certDigest: String = b64url.encodeToString(cert),
    ) = """{
      "requestDetails": {"requestPackageName": "net.iriscan.demo", $bound, "timestampMillis": "$timestamp"},
      "appIntegrity": {"appRecognitionVerdict": "$app", "packageName": "net.iriscan.demo",
                       "certificateSha256Digest": ["$certDigest"], "versionCode": "42"},
      "deviceIntegrity": {"deviceRecognitionVerdict": [$device]},
      "accountDetails": {"appLicensingVerdict": "LICENSED"}
    }"""

    /** The JWE(JWS(verdict)) that Google returns, made with the test keys. */
    private fun token(payload: String, signWith: java.security.PrivateKey = signing.private): String {
        val header = b64url.encodeToString("""{"alg":"ES256"}""".toByteArray())
        val body = b64url.encodeToString(payload.toByteArray())
        val sig = Signature.getInstance("SHA256withECDSAinP1363Format").run {
            initSign(signWith)
            update("$header.$body".toByteArray())
            sign()
        }
        val jws = "$header.$body.${b64url.encodeToString(sig)}"
        val jweHeader = b64url.encodeToString("""{"alg":"A256KW","enc":"A256GCM"}""".toByteArray())
        val cek = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val wrapped = Cipher.getInstance("AESWrap").run { init(Cipher.WRAP_MODE, aes); wrap(cek) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val sealed = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, cek, GCMParameterSpec(128, iv))
            updateAAD(jweHeader.toByteArray())
            doFinal(jws.toByteArray())
        }
        val ct = sealed.copyOfRange(0, sealed.size - 16)
        val tag = sealed.copyOfRange(sealed.size - 16, sealed.size)
        return listOf(jweHeader, b64url.encodeToString(wrapped), b64url.encodeToString(iv),
            b64url.encodeToString(ct), b64url.encodeToString(tag)).joinToString(".")
    }

    private fun reason(block: () -> Unit) = assertFailsWith<VerificationException> { block() }.reason

    @Test
    fun acceptsAVerdictOverTheSummary() {
        verifier.verifyToken(token(verdict()), summaryLine().toByteArray())
        val nonce = b64url.encodeToString(MessageDigest.getInstance("SHA-256").digest(summaryLine().toByteArray()))
        verifier.verifyPayload(verdict(bound = "\"nonce\": \"$nonce\""), summaryLine().toByteArray())
    }

    @Test
    fun rejectsAVerdictOverOtherData() {
        assertEquals(Reason.ATTESTATION_NOT_FOR_SUMMARY, reason {
            verifier.verifyToken(token(verdict()), summaryLine(parallax = "-1.0,-1.0").toByteArray())
        })
    }

    @Test
    fun rejectsTokensNotFromGoogle() {
        val other = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        assertEquals(Reason.ATTESTATION_INVALID, reason {
            verifier.verifyToken(token(verdict(), signWith = other.private), summaryLine().toByteArray())
        })
        val t = token(verdict()).split('.').toMutableList()
        t[3] = b64url.encodeToString(Base64.getUrlDecoder().decode(t[3]).also { it[0] = (it[0].toInt() xor 1).toByte() })
        assertEquals(Reason.ATTESTATION_INVALID, reason { verifier.verifyToken(t.joinToString("."), summaryLine().toByteArray()) })
        assertEquals(Reason.ATTESTATION_INVALID, reason { verifier.verifyToken("a.b.c", summaryLine().toByteArray()) })
    }

    @Test
    fun checksTheAppTheDeviceAndTheTime() {
        val data = summaryLine().toByteArray()
        assertEquals(Reason.ATTESTATION_STALE, reason { verifier.verifyPayload(verdict(timestamp = clock.millis() - 600_000), data) })
        assertEquals(Reason.DEVICE_NOT_TRUSTED, reason { verifier.verifyPayload(verdict(app = "UNRECOGNIZED_VERSION"), data) })
        assertEquals(Reason.DEVICE_NOT_TRUSTED, reason { verifier.verifyPayload(verdict(device = "\"MEETS_BASIC_INTEGRITY\""), data) })
        assertEquals(Reason.DEVICE_NOT_TRUSTED, reason { verifier.verifyPayload(verdict(device = ""), data) })
        assertEquals(Reason.ATTESTATION_INVALID, reason {
            verifier.verifyPayload(verdict(certDigest = b64url.encodeToString(ByteArray(32))), data)
        })
        assertEquals(Reason.ATTESTATION_INVALID, reason { verifier.verifyPayload("{}", data) })
    }

    @Test
    fun theWholeAndroidFlow() {
        val server = HeadTurnVerifier(FixedChallenges("c1"), LivenessPolicy(-8.0969), playIntegrity = verifier)
        val v = server.verifyAndroid(summaryLine(), token(verdict()), FACE)
        assertTrue(v.accepted, v.toString())
        assertEquals(listOf(Reason.UNKNOWN_CHALLENGE), server.verifyAndroid(summaryLine(), token(verdict()), FACE).reasons)
    }
}
