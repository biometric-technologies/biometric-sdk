# biometric-verifier

Server-side checks for the SDK's head-turn liveness results. The liveness check runs on the phone, so a server
cannot take the phone's word for it: an attacker can call your API directly, edit the result, or send an old one
again. This library lets a JVM server (Java or Kotlin, JDK 11 or newer) decide whether to trust a result. It has no
dependency besides the Kotlin standard library.

It checks, for every result:

1. **The summary.** `HeadTurnLivenessCheck.summary()` is one line with the server's challenge, the final state, the
   directions asked for, the parallax score of every turn, the light-sequence score and the capture integrity
   signals. The line must be a well-formed `iriscan-head-turn-v1` summary.
2. **The platform attestation over that exact line.** On Android, a Google Play Integrity verdict whose request hash
   is the SHA-256 of the line; on iOS, an App Attest assertion over the line. This shows the line was made by your
   app, from Play or the App Store, on a real device, and was not edited on the way.
3. **The challenge.** The line must carry a challenge this server issued, unused and unexpired, so a recorded
   result cannot be replayed.
4. **The policy, again on the server.** The state is `PASSED`; every left or right turn has a score at or above the
   server's parallax threshold; the light sequence, if you require it, scored at or above its threshold; and no
   rejected integrity signal (emulator, root, hook, debugger, irregular frame timing) was reported.

Every failed check is listed in the `Verdict`, with a reason code and a description for your logs.

## Flow

```
server                                   app
------                                   ---
challenge = challenges.issue()  ───────▶ check = liveness.start(challenge)
                                         ... run the check ...
                                         line = check.summary()
                                         attestation over SHA-256(line)
verifier.verifyAndroid(line, token) ◀─── line + attestation
   or verifyIos(line, keyId, assertion)
```

### Server (Kotlin)

```kotlin
val challenges = InMemoryChallengeStore()                 // one server instance; see ChallengeStore for several
val verifier = HeadTurnVerifier(
    challenges,
    LivenessPolicy(parallaxThreshold = THRESHOLD),        // the value published with the SDK release you use
    playIntegrity = PlayIntegrityVerifier(
        packageName = "com.example.app",
        certificateSha256Digests = setOf("AB:CD:..."),    // Play Console > App integrity > App signing
        decryptionKey = env("PLAY_INTEGRITY_DECRYPTION_KEY"),
        verificationKey = env("PLAY_INTEGRITY_VERIFICATION_KEY"),
    ),
    appAttest = AppAttestVerifier(
        AppAttestVerifier.loadCertificate(appleRootPem),  // see "Apple's root certificate" below
        "TEAMID1234.com.example.app",
    ),
    appAttestKeys = myKeyStore,                           // AppAttestKeyStore backed by your database
)

// GET /liveness/challenge
fun challenge(): String = challenges.issue()

// POST /liveness/result
fun result(req: Request): Boolean {
    val verdict = when (req.platform) {
        "android" -> verifier.verifyAndroid(req.summary, req.integrityToken)
        else -> verifier.verifyIos(req.summary, req.keyId, req.assertion)
    }
    if (!verdict.accepted) log.info("liveness rejected: $verdict")
    return verdict.accepted
}
```

From Java the same classes work as they are (`new HeadTurnVerifier(...)`, `verdict.getAccepted()`).

### Android app

Use the Play Integrity API's standard request with the hash of the summary:

```kotlin
val line = check.summary()
val hash = MessageDigest.getInstance("SHA-256").digest(line.toByteArray())
    .joinToString("") { "%02x".format(it) }
integrityTokenProvider.request(
    StandardIntegrityTokenRequest.builder().setRequestHash(hash).build()
).addOnSuccessListener { response -> send(line, response.token()) }
```

A classic request works too: pass the same digest base64url-encoded without padding as the nonce.

If you prefer not to hold the decryption keys, decode the token with Google's `decodeIntegrityToken` API on your
server and pass the JSON verdict to `verifyAndroidPayload` instead.

### iOS app

Once per install, generate an App Attest key and attest it with a challenge from your server; the server calls
`registerIosKey`:

```swift
let service = DCAppAttestService.shared
let keyId = try await service.generateKey()
let challenge = try await api.challenge()
let attestation = try await service.attestKey(keyId, clientDataHash: Data(SHA256.hash(data: Data(challenge.utf8))))
try await api.registerKey(keyId: keyId, attestation: attestation, challenge: challenge)
```

For every liveness result, sign the summary with that key:

```swift
let line = check.summary()
let assertion = try await service.generateAssertion(keyId, clientDataHash: Data(SHA256.hash(data: Data(line.utf8))))
try await api.sendResult(summary: line, keyId: keyId, assertion: assertion)
```

### Apple's root certificate

App Attest certificates chain to Apple's App Attestation Root CA, published at
<https://www.apple.com/certificateauthority/Apple_App_Attestation_Root_CA.pem>. Download it once, check it, and ship
it with your server; the library does not download it. Keys made in the development environment are refused unless
you pass `allowDevelopment = true`.

## What it does not establish

- **That the face that passed is the face you then use.** The summary does not yet carry a digest of the image the
  app matches or sends, so a modified app could pass the check with one person and send another's photo. Take the
  image for matching from the same camera session in your app; binding the two in the summary is planned in the SDK.
- **Liveness against attacks the check does not stop.** A real-time deepfake or frames injected below the app are
  not detected by the head-turn check itself; attestation makes injection harder (no emulator, no modified app), not
  impossible. See the SDK's notes on what the check stops.
- **Certification.** Neither the SDK's liveness check nor this library has been certified (ISO/IEC 30107-3 or
  similar).

## Building

A separate Gradle build from the SDK: `./gradlew -p verifier build` from the repository root. The App Attest test
data is made by `src/test/fixtures/make_appattest_fixtures.py` with a test root CA; the Play Integrity tests make
their tokens with test keys at run time.
