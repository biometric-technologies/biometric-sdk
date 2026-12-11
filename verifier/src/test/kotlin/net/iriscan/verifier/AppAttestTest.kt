package net.iriscan.verifier

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppAttestTest {
    private val f = AppAttestFixtures
    private val clock = TestClock()
    private val root = AppAttestVerifier.loadCertificate(f.bytes("root"))
    private val verifier = AppAttestVerifier(root, f["appId"], clock = clock)

    private fun attested() = verifier.verifyAttestation(f.bytes("attestation"), f["keyId"], f["challenge"].toByteArray())

    @Test
    fun acceptsTheAttestationForItsChallenge() {
        val key = attested()
        assertEquals(0L, key.counter)
        assertEquals(false, key.development)
        assertEquals("receipt", String(key.receipt))
    }

    @Test
    fun rejectsAttestationsThatDoNotMatch() {
        fun reason(block: () -> Unit) = assertFailsWith<VerificationException> { block() }.reason
        assertEquals(Reason.ATTESTATION_INVALID, reason {
            verifier.verifyAttestation(f.bytes("attestation"), f["keyId"], "another-challenge".toByteArray())
        })
        assertEquals(Reason.ATTESTATION_INVALID, reason {
            AppAttestVerifier(root, "ZZZZZ99999.net.iriscan.demo", clock = clock)
                .verifyAttestation(f.bytes("attestation"), f["keyId"], f["challenge"].toByteArray())
        })
        assertEquals(Reason.ATTESTATION_INVALID, reason {
            verifier.verifyAttestation(f.bytes("attestation"), "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", f["challenge"].toByteArray())
        })
        // A chain that does not end at the configured root.
        val otherRoot = AppAttestVerifier.loadCertificate(f.bytes("otherRoot"))
        assertEquals(Reason.ATTESTATION_INVALID, reason {
            AppAttestVerifier(otherRoot, f["appId"], clock = clock)
                .verifyAttestation(f.bytes("attestation"), f["keyId"], f["challenge"].toByteArray())
        })
        // After the certificates have expired.
        clock.now = java.time.Instant.parse("2036-01-01T00:00:00Z")
        assertEquals(Reason.ATTESTATION_INVALID, reason { attested() })
        // Not CBOR at all.
        clock.now = java.time.Instant.parse("2026-12-11T09:00:00Z")
        assertEquals(Reason.ATTESTATION_INVALID, reason {
            verifier.verifyAttestation(byteArrayOf(1, 2, 3), f["keyId"], f["challenge"].toByteArray())
        })
    }

    @Test
    fun assertionsAreBoundToTheSummaryAndCountUp() {
        val key = attested()
        val summary = f["summary"].toByteArray()
        val k1 = verifier.verifyAssertion(f.bytes("assertion1"), summary, key)
        assertEquals(1L, k1.counter)
        val replay = assertFailsWith<VerificationException> { verifier.verifyAssertion(f.bytes("assertion1"), summary, k1) }
        assertEquals(Reason.ATTESTATION_STALE, replay.reason)
        val edited = assertFailsWith<VerificationException> {
            verifier.verifyAssertion(f.bytes("assertion2"), f["summary"].replace("-6.25", "-1.0").toByteArray(), k1)
        }
        assertEquals(Reason.ATTESTATION_NOT_FOR_SUMMARY, edited.reason)
        assertEquals(2L, verifier.verifyAssertion(f.bytes("assertion2"), summary, k1).counter)
    }

    @Test
    fun theWholeIosFlow() {
        val keys = InMemoryAppAttestKeyStore()
        val server = HeadTurnVerifier(
            FixedChallenges(f["challenge"], "liveness-challenge"),
            LivenessPolicy(parallaxThreshold = -8.0969),
            appAttest = verifier,
            appAttestKeys = keys,
        )
        assertNull(server.registerIosKey(f["keyId"], f.bytes("attestation"), f["challenge"]))
        val v = server.verifyIos(f["summary"], f["keyId"], f.bytes("assertion1"), FACE)
        assertTrue(v.accepted, v.toString())
        // The same request again: the challenge is used and the counter does not increase.
        val again = server.verifyIos(f["summary"], f["keyId"], f.bytes("assertion1"), FACE)
        assertEquals(listOf(Reason.ATTESTATION_STALE, Reason.UNKNOWN_CHALLENGE), again.reasons)
        assertEquals(listOf(Reason.ATTESTATION_INVALID, Reason.UNKNOWN_CHALLENGE),
            server.verifyIos(f["summary"], "bm90LWEta2V5", f.bytes("assertion2"), FACE).reasons)
    }
}
