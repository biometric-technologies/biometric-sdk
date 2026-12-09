# AGENTS.md — biometric-sdk

Rules for anyone, human or coding agent, who changes this repository. When a rule here conflicts with an explicit task decision, follow the task decision and update this file if needed. If the intended behavior remains unclear, ask before making a change that affects compatibility, public APIs, or releases.

## What the SDK is

A Kotlin Multiplatform library for iris, face and fingerprint biometrics on Android, iOS and the JVM. JS and native C targets are on hold; do not add code or dependencies for them.

The Android minimum supported API is 24. Review platform usage and implementation cost when considering future minimum-version changes; do not retain an older version solely for a very small user population.

The SDK's own code should stay thin: reading and writing images, converting pixels into model tensors, running models, and reading and writing standard templates. Benchmark pixel-processing work before moving it into a model graph. Preserve preprocessing behavior unless a change is intentional and validated, because even small changes can alter biometric templates and scores.

## Before writing an algorithm

1. Look for a platform API first. Face detection on Android is ML Kit, and on iOS it is Apple Vision; use these where they meet the requirements.
2. Then look for an open model that runs in the supported inference runtime. Check the model's licence and the licence of its training data; both must allow commercial use. Record both in a `NOTICE.md` next to the model file or in the model's documentation.
3. If neither exists, keep or write the algorithm in code and explain the choice in the PR. Benchmark before moving pixel-processing work into a fixed-weight model graph. A graph can use runtime threading and hardware delegates, but it must preserve the required output and remain practical to maintain.

Exceptions that stay in code: anything that must produce or read an ISO/IEC 19794 record (19794-2 minutiae, 19794-6 iris), because interoperability with other systems depends on it, and the matchers that compare those templates.

## Model inference by platform

Use the platform's established inference library and API:

- **Android:** LiteRT 2.x with the `CompiledModel` API.
- **iOS:** TensorFlow Lite with `TFLInterpreter`.
- **JVM:** TensorFlow Lite through the Bytedeco JavaCPP presets.

Keep platform-specific inference implementations behind the SDK's common interfaces. When changing a runtime or API, update the relevant platform implementation and tests, and check whether the change affects templates, scores, performance, supported OS versions, or transitive dependencies.

## Models

- Every operation that uses a model takes its model from configuration (`ModelSource`): the built-in default or the caller's own.
- Load models through `ResourceIO`: classpath or Android assets, a file path, or an `https:` URL that is downloaded once and cached on the device. Downloaded models need a checksum in the configuration.
- Built-in models must be small. Anything over a few megabytes is downloaded, not bundled.
- Document model versions and preprocessing assumptions. When a runtime, delegate, or kernel change can alter templates or scores, run the biometric sample checks and report the observed changes. Do not treat same-version comparisons as proof that templates made by different runtime versions remain interchangeable.

## Dependencies and native binaries

- Before adding or upgrading a dependency, run `./gradlew dependencies` for the affected configuration and list the relevant transitive dependencies, native binaries, and size impact in the PR.
- Check the dependency's licence, maintenance status, supported platforms, known security issues, documented thread-safety guarantees, and runtime requirements relevant to this SDK.
- Declare only the platform artifacts the SDK supports; avoid pulling native binaries for unrelated platforms. Platform-specific classifiers are preferred when they keep the runtime footprint smaller without making supported targets harder to use.
- For dependencies that supply native binaries, document the supported platform/architecture and minimum runtime requirements. Verify requirements from the actual published binary (for example ELF symbol versions or macOS deployment target); the OS used to build a binary does not by itself establish the minimum OS that can run it.
- Current JVM native requirements for face operations:
  - Linux x86_64 and arm64: Ubuntu 22.04 or an equivalent runtime providing glibc 2.34 and `GLIBCXX_3.4.30`.
  - Apple Silicon: macOS 15 is the minimum tested version. Do not claim it is the technical minimum unless the binary's deployment target or tests establish that.
  - The TensorFlow Lite native runtime is used by JVM face detection, encoding, and photo liveness. Iris and fingerprint operations do not use it.
- Android native dependencies must support 16 KB memory pages on 64-bit ABIs. Check the alignment of every packaged native library and the final APK or app bundle, and run affected operations in a 16 KB Android environment.
- Keep the README's dependency and platform requirements aligned with the resolved artifacts. Mention required dependency exclusions or migration steps for applications that declare conflicting runtime dependencies themselves.

## Concurrency and thread safety

- Before sharing an object across threads, check the dependency's documentation or source for its thread-safety guarantees. Do not assume an object is safe for concurrent use unless that guarantee is documented.
- For a shared object that is not thread-safe, serialize access or give each concurrent worker its own instance. Choose based on memory use, initialization cost, and measured throughput.
- Protect the complete operation that uses shared mutable state, including input preparation, the dependency call, and result extraction—not only the central inference call.
- Locks must be released in `finally`/`withLock` paths so a failed operation cannot block later calls.
- Distinguish concurrent calls into one instance from one call that uses multiple internal threads. Configure and benchmark them separately.
- Document concurrency guarantees and limitations in the relevant API. Add tests that call the object concurrently with distinct inputs and verify that callers receive the correct results. Also verify that a failed call does not block subsequent calls.
- If a platform detector or another dependency object is not thread-safe, protect its full operation or document the limitation and planned fix. Do not describe all face operations as thread-safe when only the model runtime is protected.

## Tests

- Pure logic goes in `commonTest` and runs on every target.
- Tests that need native inference runtimes go in the appropriate platform test source set. A test may skip only on a platform that is explicitly unsupported for that operation; do not silently skip a platform the SDK claims to support.
- For Android native dependencies, verify 16 KB alignment and run affected model operations on a 16 KB emulator or device. A successful compile or an iris-only sample does not verify Android face inference.
- A change visible to SDK users is also checked against `biometric-sdk-samples` (dispatch its workflow with `sdk_ref` set to your branch). For biometric behavior changes, include the relevant modality and platform in the sample run.
- Coverage: `./gradlew koverLog` prints line coverage per package; CI puts it in the job summary.

## Branches and pull requests

- Work branches start from `dev` and go back into it, one branch per feature or fix. A release goes from `dev` into `master`, through `release/x.y.z` when it needs release-only fixes.
- One change per pull request. The title says what now behaves differently ("X does Y instead of Z"), not which file changed.
- Request `sgornostal` as reviewer on every pull request.
- Merging: a pull request may be merged by its author or by an agent when all of these hold:
  - its base is `dev` or another work branch (never `master`: a merge there publishes a release, and that stays with a person);
  - `sgornostal`'s latest review is an approval of the current head commit, or the only commits after the approved one merge the base branch in, conflicts resolved without other changes;
  - the checks (`build`, `jvm-android`) are green on the current head;
  - it is not a draft (mark an approved draft ready first) and it does not wait on an unmerged pull request it depends on.
- Merge with a merge commit and keep the branch, so pull requests that depend on it can be moved to the new base. Then retarget those pull requests to the base the merged one went into.
- Nobody closes others' pull requests or force-pushes shared branches.
- Commit messages in English, imperative, no AI attribution trailers.

## Never

- Commit images of real people's eyes, faces or fingers, or any dataset whose licence forbids redistribution (CASIA, NIST SD, FVC). Tests use synthetic images unless the sample workflow retrieves licensed data without committing it.
- Put benchmark numbers from licensed datasets in the repository.
- Commit secrets, signing keys or tokens.
