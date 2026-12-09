![](.github/readme/banner.svg)

# Biometric SDK

An open-source library that recognizes people by their iris, face or fingerprint, and runs on Android, iOS and the JVM from one Kotlin code base. You give it an eye image, a selfie or a fingerprint scan; it gives you a compact template and a yes-or-no answer to "is this the same person?". Nothing leaves the device or your server: there is no cloud call anywhere in the code.

Iriscan uses the same code in its own products, and the face match of this SDK is the one that runs inside [Inji Wallet](https://docs.iriscan.com/mosip), the reference wallet of MOSIP, the open-source national ID platform.

[![Release](https://github.com/biometric-technologies/biometric-sdk/actions/workflows/release.yml/badge.svg?branch=master)](https://github.com/biometric-technologies/biometric-sdk/actions/workflows/release.yml)
[![Maven Central](https://img.shields.io/maven-central/v/net.iriscan/biometric-sdk?label=Maven%20Central)](https://central.sonatype.com/artifact/net.iriscan/biometric-sdk)
[![Maven Central JVM](https://img.shields.io/maven-central/v/net.iriscan/biometric-sdk-jvm?label=Maven%20Central%20JVM)](https://central.sonatype.com/artifact/net.iriscan/biometric-sdk-jvm)
[![Maven Central Android](https://img.shields.io/maven-central/v/net.iriscan/biometric-sdk-android?label=Maven%20Central%20Android)](https://central.sonatype.com/artifact/net.iriscan/biometric-sdk-android)
[![CocoaPods](https://img.shields.io/github/v/tag/biometric-technologies/biometric-sdk-cocoapods-release?label=pod)](https://github.com/biometric-technologies/biometric-sdk-cocoapods-release)
[![GitHub release](https://img.shields.io/github/v/release/biometric-technologies/biometric-sdk?label=release)](https://github.com/biometric-technologies/biometric-sdk/releases)
[![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue.svg)](LICENSE.md)

## Contents

- [What it does](#what-it-does)
- [Quick start](#quick-start)
- [How it works](#how-it-works)
- [Status of the modules](#status-of-the-modules)
- [Architecture](#architecture)
- [Installation](#installation)
- [Initialization and configuration](#initialization-and-configuration)
- [Iris recognition](#iris-recognition)
- [Face recognition and liveness](#face-recognition-and-liveness)
- [Fingerprint recognition](#fingerprint-recognition)
- [Model loading and caching](#model-loading-and-caching)
- [Images, records and I/O](#images-records-and-io)
- [Accuracy and the benchmark](#accuracy-and-the-benchmark)
- [Where it is used](#where-it-is-used)
- [Related repositories](#related-repositories)
- [Building from source](#building-from-source)
- [CI and releases](#ci-and-releases)
- [Limitations and known gaps](#limitations-and-known-gaps)
- [Contributing](#contributing)
- [License](#license)
- [Contact](#contact)

## What it does

- Turns a near-infrared photo of an eye into an iris template and compares two templates. The whole iris pipeline is plain Kotlin, so it behaves the same on every platform and needs no native libraries.
- Finds a face in a photo, turns it into an embedding with a FaceNet-type model and compares embeddings. Uses ML Kit on Android, Apple Vision on iOS and the BlazeFace model (bundled) on the JVM to find the face, and TensorFlow Lite to run the models.
- Turns a fingerprint image from a contact scanner into a minutiae template and compares templates, with a port of SourceAFIS that scores exactly like the Java original.
- Checks that a face is live, not a printed photo or a screen, with a liveness model, and tells which way the head is turned.
- Reads and writes PNG and BMP images and converts to and from Bitmap, UIImage and BufferedImage.
- Serializes templates as ISO/IEC 19794-6 (iris image) and ISO/IEC 19794-2 (finger minutiae) records, the formats other biometric systems understand.

![What the SDK does with a real eye image: segmentation, unwrapped strip, iris code](.github/readme/iris-pipeline.svg)

## Quick start

Add the dependency. Replace `0.7.0` with the latest version shown in the badges.

```kotlin
// Android
implementation("net.iriscan:biometric-sdk-android:0.7.0")

// JVM
implementation("net.iriscan:biometric-sdk-jvm:0.7.0")
```

```ruby
# iOS, Podfile
pod 'BiometricSdk',
  :git => 'https://github.com/biometric-technologies/biometric-sdk-cocoapods-release.git',
  :tag => '0.7.0'
```

Configure once, then compare two eye images:

```kotlin
import net.iriscan.sdk.BiometricSdkFactory
import net.iriscan.sdk.iris.*

val config = BiometricSdkFactory.configBuilder()
    .withContext(applicationContext)                 // Android only
    .withIris(
        extractor = IrisExtractProperties(),
        encoder = IrisEncodeProperties(),
        matcher = IrisMatchProperties(threshold = 0.67),
    )
    .build()
BiometricSdkFactory.initialize(config)
val sdk = BiometricSdkFactory.getInstance()!!

val eye1 = sdk.io().readImage(bytesOfFirstPhoto)
val eye2 = sdk.io().readImage(bytesOfSecondPhoto)

val template1 = sdk.iris().encoder().extractAndEncode(eye1) // ByteArray, a few kilobytes
val template2 = sdk.iris().encoder().extractAndEncode(eye2)

val samePerson = sdk.iris().matcher().matches(template1, template2)
```

Store `template1` instead of the photo: it is what you compare against next time, and the photo cannot be rebuilt from it.

Face comparison works the same way, with the model file supplied by you:

```kotlin
import net.iriscan.sdk.face.*

val config = BiometricSdkFactory.configBuilder()
    .withContext(applicationContext)
    .withFace(
        extractor = FaceExtractProperties(),
        encoder = FaceEncodeProperties(
            FaceNetModelConfiguration(
                path = "https://example.com/models/facenet.tflite",  // URL or local file
                inputWidth = 160, inputHeight = 160, outputLength = 128,
                modelChecksum = null, modelChecksumMethod = null,
                overrideCacheOnWrongChecksum = null,
            )
        ),
        matcher = FaceMatchProperties(threshold = 1.0),
        liveness = null,
    )
    .build()
BiometricSdkFactory.initialize(config)
val sdk = BiometricSdkFactory.getInstance()!!

// nativeImage: Bitmap, UIImage or BufferedImage
val face1 = sdk.face().encoder().extractAndEncode(nativeImage1)
val face2 = sdk.face().encoder().extractAndEncode(nativeImage2)
val samePerson = face1 != null && face2 != null &&
    sdk.face().matcher().matches(face1, face2)
```

Models are downloaded once and cached on the device. Working example apps: [Android](https://github.com/biometric-technologies/biometric-sdk-android-example), [iOS](https://github.com/biometric-technologies/biometric-sdk-ios-example) and [React Native](https://github.com/biometric-technologies/biometric-sdk-react-native).

## How it works

**Iris.** The iris is the colored ring around the pupil. Its texture is formed before birth, does not change with age and differs even between identical twins and between a person's two eyes, which is why it is the most accurate biometric in everyday use. The SDK finds the pupil and the outer edge of the iris in the image, masks out eyelids and reflections, unwraps the ring into a rectangular strip and turns the texture of the strip into a string of bits, the iris code (with log-Gabor filters, the classic iris-code method; releases up to 0.6.0 compared neighboring pixels into local binary patterns). Two codes are compared by counting the bits that differ, ignoring masked areas; the SDK reports a similarity between 0 and 1 and calls it a match above the threshold you configured. Iris cameras use near-infrared light, which makes the texture visible even in dark eyes, so the algorithm expects NIR images.

![How two real iris codes are compared bit by bit](.github/readme/iris-steps.svg)

The pictures above are real output of the iris pipeline on the iris photo from our blog and on a [near-infrared eye photo](https://commons.wikimedia.org/wiki/File:IRiris.jpg) by Boodlemason (Wikimedia Commons, CC BY-SA 3.0); the figure files are under the same license.

**Face.** The platform's face detector finds the largest face and its eyes, the SDK crops and aligns it, and a FaceNet-type neural network turns the crop into a list of numbers called an embedding. Faces of the same person give embeddings that are close together; the matcher measures the distance and compares it with the threshold. The network is a TensorFlow Lite file that you choose and host, so you can replace it with a better one without touching the SDK. The liveness check runs a second model on the face crop and returns a score; the position check uses the detector's head angles.

**Fingerprint.** A fingerprint is recognized by its minutiae, the points where ridges end or split. The SDK finds the print in the image, follows the ridges and the valleys between them, thins them to lines and takes the ends of the lines as minutiae, with their position, direction and type. Two templates are compared by looking for a constellation of minutiae that the two prints share, with the same distances and angles between them. The engine is a port of SourceAFIS, an open-source algorithm by Robert Važan.

**Templates, not photos.** A template is small, cannot be turned back into the image, and is what you keep in your database. The ISO/IEC 19794 serializers let you exchange records with other vendors' software instead of being locked in.

Every configuration parameter, the iris pipeline step by step and the per-platform notes are in the sections below; integration guides for the cloud and the edge service are on [docs.iriscan.com](https://docs.iriscan.com/).

## Status of the modules

This README describes version `0.7.0`, which replaces the iris algorithm. Releases up
to `0.6.0` contain the previous iris encoder, whose templates are not compatible with
the new ones (see [Matching](#8-matching) for how old templates are handled).

| Area | API | Android | iOS | JVM | Notes |
|---|---|---|---|---|---|
| Iris extraction, encoding, matching | `iris()` | yes | yes | yes | Common Kotlin, no native dependencies |
| Iris quality assessment | `iris().quality()` | yes | yes | yes | Components of ISO/IEC 29794-6, not certified |
| Face extraction | `face().extractor()` | ML Kit | Vision | BlazeFace (TFLite, bundled) | |
| Face encoding and matching | `face().encoder()`, `face().matcher()` | TFLite | TFLite | TFLite | You supply the FaceNet-type model |
| Photo liveness | `face().livenessPhoto()` | TFLite | TFLite | TFLite | You supply the model (DeePixBiS-type) |
| Position liveness | `face().livenessPosition()` | ML Kit angles | Vision angles | always returns 0 | |
| Image I/O | `io()` | yes | yes | yes | PNG and BMP in common code |
| ISO/IEC 19794-6 and 19794-2 records | `io().readRecord()`, `io().writeRecord()`, serializer classes | yes | yes | yes | 2011 layouts |
| Fingerprint extraction and matching | `finger()` | yes | yes | yes | Common Kotlin port of SourceAFIS 3.18.1; contact-scanner images |
| Generic quality control | `qualityControl()` | no | no | no | Throws `NotImplementedError` |

## Architecture

### Modules and packages

The project is a single Gradle module with the source sets `commonMain`,
`androidMain`, `iosMain` and `jvmMain`. All packages live under `net.iriscan.sdk`.

| Package | Contents |
|---|---|
| `net.iriscan.sdk` | `BiometricSdkFactory` (entry point), `BiometricSdkConfig` and its builder, `IrisConfig`, `FaceConfig`, `FingerConfig`, `BiometricSdkOperations` |
| `core.image` | `Image` (width, height, color type, `IntArray` of pixels), `ImageColorType` (`RGB`, `GRAY`, `BINARY`), color helpers, `Point`, `Circle`, and the platform type `NativeImage` |
| `core.io` | Platform byte type `DataBytes`, `HashMethod` (`CRC32`, `SHA256`), `ModelSource` (where a model comes from, [not used yet](#model-sources-planned)), and internal pure-Kotlin `MemoryStream`, CRC-32, Adler-32, SHA-256 and zlib/DEFLATE |
| `core.record` | `BiometricRecord` interface and `BiometricType` |
| `io` | `InputOutputOperations` (image codecs, native image conversion, record I/O), `ResourceIO` and `ResourceIOFactory` (model files and cache), `ImageSerializer` and `BiometricRecordSerializer` interfaces, BMP and PNG serializers |
| `iris` | Public iris API (`IrisOperations`, `IrisExtractor`, `IrisEncoder`, `IrisMatcher`, `IrisQualityAssessor`, property classes) and `iris.impl` with the algorithm |
| `iris.record.iso` | `IsoRecord19794_6` model and `IsoRecord19794_6Serializer` |
| `face` | Public face API (`FaceOperations`, `FaceExtractor`, `FaceEncoder`, `FaceMatcher`, `FaceLivenessPhotoDetection`, `FaceLivenessPositionDetection`, property classes); `face.impl` holds the common alignment and matching code and the `expect` declarations of the platform parts |
| `finger` | Public fingerprint API (`FingerOperations`, `FingerEncoder`, `FingerMatcher`, property classes); `finger.impl` holds the ISO/IEC 19794-2 template reader and writer and `finger.impl.afis` the SourceAFIS port |
| `finger.record.iso` | `IsoRecord19794_2` model and `IsoRecord19794_2Serializer` |
| `qc` | `QualityControlOperations` interface (not implemented) |
| `tf` | `Interpreter` interface; each platform has its own TensorFlow Lite `InterpreterImpl` |
| `exception` | `SdkException`, `SdkInitializationException`, `SdkNotInitializedException`; `io.exception` holds `IOException` and `UnknownFormatException` |

```mermaid
%%{init: {"htmlLabels": false, "flowchart": {"htmlLabels": false, "wrappingWidth": 240}}}%%
flowchart TD
    APP["Application"]
    subgraph common["commonMain: shared Kotlin"]
        FACTORY["BiometricSdkFactory<br/>configBuilder / initialize /<br/>getInstance"]
        OPS["BiometricSdkOperations"]
        IRIS["iris()<br/>segmentation,<br/>encoding, matching,<br/>quality"]
        FINGER["finger()<br/>minutiae and<br/>matching,<br/>SourceAFIS port"]
        IO["io()<br/>image codecs,<br/>conversion,<br/>records"]
        FACE["face()<br/>operations,<br/>alignment,<br/>matcher"]
        CORE["core<br/>Image, MemoryStream,<br/>ZLib, CRC-32,<br/>SHA-256"]
        ISO["iris.record.iso,<br/>finger.record.iso<br/>ISO/IEC 19794-6<br/>and 19794-2;<br/>also used by the app"]
        RES["ResourceIO<br/>model loading<br/>and cache"]
    end
    subgraph platform["Platform code, expect / actual"]
        ANDR["androidMain<br/>Bitmap, ByteArray,<br/>Context<br/>ML Kit face detection<br/>LiteRT 2.3<br/>CompiledModel<br/>Ktor OkHttp"]
        IOSN["iosMain<br/>CGImageRef wrapper,<br/>NSData<br/>Vision framework<br/>TensorFlowLiteObjC<br/>2.12<br/>Ktor Darwin"]
        JVMN["jvmMain<br/>BufferedImage,<br/>ByteArray<br/>BlazeFace face detector<br/>TensorFlow Lite 2.21<br/>via JavaCPP<br/>Ktor OkHttp"]
    end
    APP --> FACTORY --> OPS
    OPS --> IRIS & FINGER & IO & FACE
    IRIS & FINGER & IO --> CORE
    IO --> ISO
    FACE --> RES
    FACE & RES -.-> platform
```

### How platform code is split

Everything that can be expressed in plain Kotlin is in `commonMain`: the whole iris
pipeline, iris quality, face crop alignment, the face matcher, PNG/BMP codecs,
checksums, zlib and the ISO record serializers. The platform source sets only provide
the pieces listed below, declared with `expect` in common code (the build enables
`-Xexpect-actual-classes`).

| `expect` declaration | Implementation per platform |
|---|---|
| `PlatformContext` | **Android:** `typealias` to `android.content.Context` (required)<br>**iOS:** empty abstract class (optional)<br>**JVM:** empty abstract class (optional) |
| `NativeImage` | **Android:** `typealias` to `android.graphics.Bitmap`<br>**iOS:** class wrapping a `CGImageRef` (`NativeImage(cgImage)`)<br>**JVM:** `typealias` to `java.awt.image.BufferedImage` |
| `DataBytes` | **Android:** `ByteArray`<br>**iOS:** `NSData`<br>**JVM:** `ByteArray` |
| `InputOutputImageConvertOperations` | **Android:** `convert(Bitmap)`, `convertToBitmap(Image)`<br>**iOS:** `convert(CGImageRef)`, `convertToCGImage(Image)`, `nsDataToByteArray`, `byteArrayToNsData`<br>**JVM:** `convert(BufferedImage)`, `convertToBufferedImage(Image)` |
| Native image read/write | **Android:** `BitmapFactory` / `Bitmap.compress`<br>**iOS:** ImageIO (`CGImageSource`) / raw pixel buffer<br>**JVM:** `javax.imageio.ImageIO` |
| `createResourceIO` | **Android:** assets, classpath, app files, HTTPS; cache in `Context.cacheDir`<br>**iOS:** app bundle, files, HTTPS; cache in `NSCachesDirectory`<br>**JVM:** classpath, files, HTTPS; cache in `${java.io.tmpdir}/.biometric-sdk/` |
| `FaceExtractorInternal` | **Android:** ML Kit face detection<br>**iOS:** Vision `VNDetectFaceLandmarksRequest`<br>**JVM:** BlazeFace short-range model in TensorFlow Lite; decoding in common code (`BlazeFace`) |
| `FaceEncoderInternal`,<br>`FaceLivenessPhotoDetectionInternal` | **Android:** LiteRT `CompiledModel` on CPU + `Bitmap` scaling<br>**iOS:** `TFLInterpreter` (XNNPACK on) + Core Graphics<br>**JVM:** JavaCPP TFLite + Java2D |
| `FaceLivenessPositionDetectionInternal` | **Android:** ML Kit head Euler angles<br>**iOS:** Vision yaw and pitch<br>**JVM:** not implemented, returns 0 |

The library logs through [Napier](https://github.com/AAkira/Napier).
`BiometricSdkFactory` installs a `DebugAntilog` when it is first touched, and a short
trace id is attached to the log lines of one face operation when debug logging is on.

## Installation

### Coordinates

| Platform | Artifact | Notes |
|---|---|---|
| Kotlin Multiplatform | `net.iriscan:biometric-sdk:<version>` | Gradle metadata selects the Android or JVM variant |
| Android | `net.iriscan:biometric-sdk-android:<version>` | AAR, `minSdk` 24, compiled against SDK 35; a `-debug` variant is also published |
| JVM | `net.iriscan:biometric-sdk-jvm:<version>` | Java 11 bytecode or newer |
| iOS | CocoaPods pod `BiometricSdk` | Static framework, deployment target iOS 13.0 |

Replace `<version>` with the release you use; the badges at the top show the latest
published versions.

### Android

```kotlin
// build.gradle.kts of the app module
dependencies {
    implementation("net.iriscan:biometric-sdk-android:0.7.0")
}
```

The library manifest declares no permissions. If you load models over HTTPS, add
`<uses-permission android:name="android.permission.INTERNET"/>` to your app manifest.
The AAR brings in LiteRT 2.3.2 (TensorFlow Lite under its new name; the SDK uses its
`CompiledModel` API) and ML Kit face detection 16.1.7 as dependencies, both from Google's Maven
repository (`google()`). Their native libraries are linked for 16 KB memory pages, which Google
Play requires of apps that target Android 15 or higher. The minimum Android version is 7.0
(API 24). LiteRT keeps some `org.tensorflow.lite` classes, so remove any
`org.tensorflow:tensorflow-lite*` dependency from your app: the old and the new artifacts
together fail the build with duplicate classes. The face models are loaded from a copy in the
app's cache directory (`litert-<model name>`), since `CompiledModel` loads from a file.

### JVM

```kotlin
dependencies {
    implementation("net.iriscan:biometric-sdk-jvm:0.7.0")
}
```

```xml
<dependency>
    <groupId>net.iriscan</groupId>
    <artifactId>biometric-sdk-jvm</artifactId>
    <version>0.7.0</version>
</dependency>
```

The JVM artifact depends on the JavaCPP build of TensorFlow Lite, `org.bytedeco:tensorflow-lite`
2.21.0-1.5.14, for face encoding, face detection and liveness, with its native libraries (and
JavaCPP's) for Linux x86_64 and arm64, macOS x86_64 and arm64 (Apple Silicon) and Windows
x86_64; on other platforms these operations cannot load TensorFlow Lite. To ship fewer
platforms, exclude `org.bytedeco:tensorflow-lite` and `org.bytedeco:javacpp` from this
dependency and declare both yourself with the classifiers you deploy to. Iris and fingerprint
recognition do not use native libraries. Releases up to 0.6.0 also depended on
`org.bytedeco:opencv-platform`, which brought OpenCV, OpenBLAS and CPython natives and needed
GTK 2 on Linux; it is gone.

Minimum runtime for JVM face operations (face detection, face encoding and photo liveness), read
from the published native libraries of TensorFlow Lite 2.21.0-1.5.14 and JavaCPP 1.5.14:

| Platform | Minimum | Works | Does not work |
|---|---|---|---|
| Linux x86_64, arm64 | glibc 2.34 and libstdc++ of GCC 12 (`GLIBCXX_3.4.30`, `CXXABI_1.3.9`) | Ubuntu 22.04 and 24.04, Debian 12, Amazon Linux 2023 | Ubuntu 20.04, Debian 11, RHEL 8, Amazon Linux 2 (older glibc); RHEL 9 and its rebuilds (glibc 2.34, but libstdc++ of GCC 11) |
| macOS arm64, x86_64 | macOS 15 (deployment target of the libraries) | macOS 15 and later | older macOS |
| Windows x86_64 | Windows Server 2022 is the oldest checked | Windows Server 2022 and 2025 (checked); the Visual C++ runtime comes with the libraries | Windows 11 on ARM with an arm64 JDK: no TensorFlow Lite natives. Use an x64 JDK there: it runs emulated, face operations about 2 to 3 times slower (checked) |

Below these versions the face operations cannot load TensorFlow Lite; the rest of the SDK keeps
working. Initialization logs `Face operations are unavailable` with the cause, for example
``version `GLIBCXX_3.4.30' not found`` on RHEL 9 or ``version `GLIBC_2.29' not found`` on RHEL 8,
and every face operation then throws `IllegalStateException: Face operations are unavailable`.
Iris and fingerprint operations are not affected on any platform: they use no native libraries.
Checked with the JVM sample of biometric-sdk-samples, built once on Ubuntu 24.04 and run
unchanged in containers: face works on Ubuntu 22.04 and 24.04, Debian 12 and Amazon Linux 2023,
and fails as described on Ubuntu 20.04, RHEL 8, RHEL 9 and Amazon Linux 2, where iris works.

**Face operations on an older Linux.** The requirement is on the libraries in the user space the
JVM runs in, not on the kernel, so a container with a newer distribution is enough, also on a
RHEL 8 or 9 or an Amazon Linux 2 host (Docker or Podman):

```dockerfile
# Ubuntu 22.04; eclipse-temurin:17-jre-noble (Ubuntu 24.04) works as well
FROM eclipse-temurin:17-jre-jammy
COPY build/libs/app.jar /app/app.jar
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
```

Alpine-based images cannot work: the libraries are built for glibc, and Alpine has musl. On a host
or in an image, `ldd --version` shows the glibc version and
`strings /usr/lib*/libstdc++.so.6 /usr/lib/*/libstdc++.so.6 2>/dev/null | grep GLIBCXX_3.4.30`
whether libstdc++ is new enough.

**Older macOS.** For a desktop application on macOS 14 or earlier there is no such workaround.
Keep iris and fingerprint in the application and run the face operations in a service on Linux,
as above, or build TensorFlow Lite's JavaCPP presets with an older deployment target (macOS 11 is
possible; open an issue if you need it).

TensorFlow Lite 2.21 also changes how the JVM runs FaceNet-type models with 8-bit weights: its
XNNPACK kernels now take the whole model, which makes encoding several times faster but moves
templates slightly. The same face crop encoded with TensorFlow Lite 2.10 and with 2.21 gives
templates up to about 0.017 apart (face distance, 0 to 2), and distances between different photos
moved by at most 0.003 on the samples. With the usual threshold of 1.0 this does not change a
match. JVM face templates made with releases up to 0.6.x also come from another face detector
(OpenCV, now BlazeFace), so the crop itself differs: re-enroll them, or re-check your threshold.

### iOS (CocoaPods)

```ruby
platform :ios, '13.0'

target 'YourApp' do
  pod 'BiometricSdk',
    :git => 'https://github.com/biometric-technologies/biometric-sdk-cocoapods-release.git',
    :tag => '0.7.0'
end
```

CocoaPods trunk, the central pod index, became read-only on 2 December 2026 and takes no
new versions, so releases from 0.7.0 on are not on cocoapods.org: the pod is installed from
its git repository and tag, as above. Versions up to 0.6.x stay installable with
`pod 'BiometricSdk', '~> 0.6'`. The `TensorFlowLiteObjC` dependency is still resolved from
trunk, where existing versions remain available.

The pod is a static framework named `BiometricSdk` and depends on the
`TensorFlowLiteObjC` pod, version 2.12.0. The podspec and the prebuilt XCFramework are
published from the
[biometric-sdk-cocoapods-release](https://github.com/biometric-technologies/biometric-sdk-cocoapods-release)
repository, tagged with the SDK version.

### Kotlin Multiplatform projects

```kotlin
kotlin {
    sourceSets {
        androidMain.dependencies { implementation("net.iriscan:biometric-sdk:0.7.0") }
        jvmMain.dependencies { implementation("net.iriscan:biometric-sdk:0.7.0") }
    }
}
```

The release workflow publishes the Maven artifacts from a Linux runner and distributes
iOS as the CocoaPods framework, so iOS apps should use the pod.

## Initialization and configuration

The SDK is a process-wide singleton:

1. `BiometricSdkFactory.configBuilder()` returns a `BiometricSdkConfigBuilder`.
2. `withContext(...)`, `withIris(...)`, `withFace(...)` and `withFinger(...)` select what to initialize;
   `build()` returns a `BiometricSdkConfig`.
3. `BiometricSdkFactory.initialize(config)` creates the operations. Only the first call
   has an effect: later calls return without changing the configuration.
4. `BiometricSdkFactory.getInstance()` returns `BiometricSdkOperations`, or `null` (and
   logs an error) before initialization.

`BiometricSdkOperations` exposes `io()`, `iris()`, `face()`, `finger()` and `qualityControl()`.
`iris()`, `face()` and `finger()` throw `IllegalStateException` when the modality was not configured,
and each face sub-operation throws the same exception when its own properties were not
given. `io()` is always available.

`initialize` creates the TensorFlow Lite interpreters of the configured face
operations immediately, which loads (and, for `https:` paths, downloads) the model
files. Downloads run synchronously on the calling thread, so on Android call
`initialize` off the main thread when models come from the network.

### Kotlin (Android)

```kotlin
import net.iriscan.sdk.BiometricSdkFactory
import net.iriscan.sdk.iris.IrisEncodeProperties
import net.iriscan.sdk.iris.IrisExtractProperties
import net.iriscan.sdk.iris.IrisMatchProperties
import net.iriscan.sdk.iris.IrisQualityProperties

val config = BiometricSdkFactory.configBuilder()
    .withContext(applicationContext)          // required on Android
    .withIris(
        extractor = IrisExtractProperties(),
        encoder = IrisEncodeProperties(),
        matcher = IrisMatchProperties(threshold = 0.67),
        quality = IrisQualityProperties(),     // optional, defaults shown
    )
    .build()

BiometricSdkFactory.initialize(config)
val sdk = BiometricSdkFactory.getInstance()!!

val eye = sdk.io().convert(bitmap)                       // Bitmap -> Image
val template: ByteArray? = sdk.iris().encoder().extractAndEncode(eye)
```

On the JVM and iOS the context can be omitted; a default one is created. On Android
`initialize` throws `SdkInitializationException` without a context.

### Kotlin with face and liveness

```kotlin
import net.iriscan.sdk.core.io.HashMethod
import net.iriscan.sdk.face.*

val config = BiometricSdkFactory.configBuilder()
    .withContext(applicationContext)
    .withFace(
        extractor = FaceExtractProperties(),
        encoder = FaceEncodeProperties(
            FaceNetModelConfiguration(
                path = "https://models.example.com/facenet.tflite", // your model
                inputWidth = 160,   // must match the model
                inputHeight = 160,
                outputLength = 128, // embedding length
                modelChecksum = "<sha-256 of the file, lowercase hex>",
                modelChecksumMethod = HashMethod.SHA256,
                overrideCacheOnWrongChecksum = true,
            )
        ),
        matcher = FaceMatchProperties(threshold = 1.0),  // distance, calibrate it
        liveness = FaceLivenessDetectionProperties(
            photo = LivenessModelPhotoConfiguration(
                path = "assets:liveness.tflite",
                inputWidth = 224,
                inputHeight = 224,
                threshold = 0.5,
            ),
            position = LivenessModelPositionConfiguration(threshold = 15.0), // degrees
        ),
    )
    .build()
```

The model URLs, sizes and thresholds above are placeholders. The SDK does not ship
face or liveness models; input size and output length must match the model you use.

### Java (JVM)

```java
import java.io.File;
import javax.imageio.ImageIO;
import net.iriscan.sdk.*;
import net.iriscan.sdk.core.image.Image;
import net.iriscan.sdk.iris.*;

BiometricSdkConfig config = BiometricSdkFactory.INSTANCE.configBuilder()
        .withIris(new IrisExtractProperties(), new IrisEncodeProperties(),
                new IrisMatchProperties())
        .build();
BiometricSdkFactory.INSTANCE.initialize(config);
BiometricSdkOperations sdk = BiometricSdkFactory.INSTANCE.getInstance();

Image eye = sdk.io().convert(ImageIO.read(new File("eye.png")));
byte[] template = sdk.iris().encoder().extractAndEncode(eye);   // null on failure
IrisQuality quality = sdk.iris().quality().assess(eye);         // null on failure
```

### Swift (iOS)

Kotlin objects are reached through `.shared` in Swift, `DataBytes` is `NSData`
(`Data` in Swift), and `NativeImage` wraps a `CGImage`.

```swift
import BiometricSdk

let builder = BiometricSdkFactory.shared.configBuilder()
let config = builder.withFace(
    extractor: FaceExtractProperties(),
    encoder: FaceEncodeProperties(tfModel: FaceNetModelConfiguration(
        path: "bundle:facenet.tflite", inputWidth: 160, inputHeight: 160,
        outputLength: 128)),
    matcher: FaceMatchProperties(threshold: 1.0),
    liveness: FaceLivenessDetectionProperties(
        photo: LivenessModelPhotoConfiguration(
            path: "bundle:liveness.tflite", inputWidth: 224, inputHeight: 224,
            threshold: 0.5),
        position: LivenessModelPositionConfiguration(threshold: 15.0))
).build()

try BiometricSdkFactory.shared.initialize(config: config)

guard let sdk = BiometricSdkFactory.shared.getInstance(),
      let cgImage = uiImage.cgImage else { return }
let image = NativeImage(cgImage: cgImage)

let template = sdk.face().encoder().extractAndEncode(nativeImage: image)     // Data?
let distance = sdk.face().matcher().matchScore(sample1: t1, sample2: t2)     // Double
// KotlinBoolean?
let live = sdk.face().livenessPhoto().extractAndValidate(nativeImage: image)
let position = sdk.face().livenessPosition().detectPosition(nativeImage: image)

// Iris works on the SDK Image type
let eye = sdk.io().convert(image: cgImage)
let quality = sdk.iris().quality().assess(sample: eye)
let score = sdk.iris().matcher().score(sample1: irisTemplate1, sample2: irisTemplate2)
// IrisMatch?
let best = sdk.iris().matcher().identify(sample: probe, samples: gallery)
```

Points specific to Swift:

- Kotlin default argument values are not exported to Objective-C and Swift. Every
  argument of `withFace`, `withIris` and of the property constructors has to be passed.
  This is easy for the face classes but verbose for the iris property classes
  (for example `IrisExtractProperties` takes a Kotlin array of `ClosedRange` values).
- Kotlin methods that are overloaded on the parameter type, such as
  `IrisEncoder.extractAndEncode(sample:)` for `Image` and `BiometricRecord`, get
  disambiguated names in the generated Objective-C header. Check `BiometricSdk.h` in
  the framework for the exact Swift names.
- Kotlin exceptions are only translated into Swift errors for functions annotated with
  `@Throws`, which here is `initialize`. Calling `iris()` or `face()` on an SDK that was
  not configured for that modality terminates the app.

## Iris recognition

### API

| Call | Returns | Description |
|---|---|---|
| `iris().extractor().extract(image)` | `Image?` | Unwrapped iris texture, `normalizedWidth` x `normalizedHeight`, `GRAY`, occluded pixels set to `-1`; `null` when segmentation fails |
| `iris().encoder().extractAndEncode(image)` | `DataBytes?` | Segment, normalize and encode in one step; `null` when segmentation fails or less than 20% of the texture is usable |
| `iris().encoder().encode(texture)` | `DataBytes` | Encode a texture produced by `extract` (or any grayscale texture, resampled to the configured size) |
| `iris().matcher().score(t1, t2)` | `Double` | Similarity 0.0 to 1.0 (`1 - HD`) |
| `iris().matcher().matches(t1, t2)` | `Boolean` | `score >= threshold` |
| `iris().matcher().identify(probe, gallery)` | `IrisMatch?` | Best candidate (`index`, `score`) if it reaches the threshold, otherwise `null` |
| `iris().matcher().matchesAny(probe, gallery)` | `Boolean` | `identify(...) != null` |
| `iris().quality().assess(image)` | `IrisQuality?` | Quality metrics, combined score and failed checks; `null` when no iris is found |

The overloads that take a `BiometricRecord` (`extract`, `encode`, `extractAndEncode`,
`matches`, `matchesAny`) are declared but not implemented and throw
`NotImplementedError`.

The input is an `Image` of any color type: `RGB` is converted with ITU-R BT.601 luma,
`BINARY` maps to 0 and 255. The input is never modified. The algorithm is tuned for
near-infrared eye images as produced by iris cameras; the eyelid detector, for example,
assumes that eyelid skin is brighter than the iris.

The iris code keeps no shared mutable state, so the iris operations can be called
from several threads.

### Pipeline

```mermaid
%%{init: {"htmlLabels": false, "flowchart": {"htmlLabels": false, "wrappingWidth": 240}}}%%
flowchart LR
    subgraph seg["1-4. Segmentation"]
        direction TB
        IN["Eye image"] --> GRAY["Grayscale, BT.601 luma"]
        GRAY --> SMALL["Working copy:<br/>area-average downscale,<br/>shorter side about 240 px"]
        SMALL --> REFL["Reflection mask:<br/>saturated pixels and<br/>compact bright spots,<br/>dilated and inpainted"]
        REFL --> BLOBS["Pupil candidates:<br/>up to 8 dark blobs"]
        BLOBS --> PUPIL["Pupil circle:<br/>integro-differential operator,<br/>64 directions in 8 sectors,<br/>glint-ring check"]
        PUPIL --> LIMBUS["Limbus circle:<br/>lateral sectors only,<br/>innermost strong edge,<br/>then refined"]
        LIMBUS --> LIDFIT["Eyelids, if detectEyelids:<br/>3 vertical bands,<br/>parabola or line"]
    end
    subgraph norm["5. Normalization"]
        direction TB
        UNWRAP["Rubber-sheet unwrap<br/>at full resolution,<br/>256 x 64 texture"]
        UNWRAP --> MASK["Mask: outside image,<br/>reflections, eyelids,<br/>outliers beyond 3 sigma;<br/>also used for quality"]
        MASK --> ENOUGH{"Usable<br/>texture<br/>≥ 20%?"}
        ENOUGH -->|"no"| FAIL["null:<br/>failure to enroll"]
        ENOUGH -->|"yes"| BANDS["16 radial bands,<br/>mean removed"]
    end
    subgraph enc["6-8. Encoding and matching"]
        direction TB
        GABOR["1D log-Gabor filter<br/>per band via FFT,<br/>wavelength 18 px"]
        GABOR --> BITS["2 phase bits at<br/>128 angular positions,<br/>15% weakest masked"]
        BITS --> TEMPLATE["IR2 template:<br/>4096-bit code + mask,<br/>1,032 bytes"]
        TEMPLATE --> MATCH["Masked fractional<br/>Hamming distance,<br/>shifts of ±8 columns"]
        MATCH --> SCORE["score = 1 - HD,<br/>threshold 0.67"]
    end
    seg --> norm --> enc
```

#### 1. Preparation and reflection removal

Segmentation runs on a copy downscaled by area averaging so that the shorter side is
about `workingSize` pixels (240 by default; images are never upscaled). Specular
reflections create strong false edges, so they are removed first. A pixel is a
reflection if it is saturated (at least the larger of 230 and the 99.5th percentile of
the image) or if it belongs to a compact bright spot: brighter than 170 and more than
40 grey levels above a Gaussian-smoothed background, in a connected component whose
bounding box is smaller than `max(6, shortSide / 20)` pixels. The size limit keeps
bright sclera along the limbus and bright iris texture out of the mask. The mask is
dilated by 3 pixels and the masked pixels are filled layer by layer from the 25th
percentile of their unmasked 7 x 7 neighbourhood, so the halo of a glint does not
spread into the fill. The result is smoothed with a Gaussian (sigma 1.2) for the
boundary searches.

#### 2. Pupil

Candidate pupils come from dark regions: starting from the darkest pixels below the
image median, regions are grown while pixels stay within
`max(12, 0.3 * (median - seed))` of the seed value. Regions of plausible size give up
to 8 candidates, each represented by its centroid and equivalent radius, which places
the search near the true centre even when the darkest pixel is off-centre.

Around each candidate the boundary is searched with Daugman's integro-differential
operator: for each centre and radius, the mean intensity on the circle is sampled in
64 directions grouped into 8 angular sectors, the radial derivative is computed per
sector and smoothed with a `[1 2 1]` kernel, and the sectors are combined by the 0.375
quantile instead of the mean. A boundary therefore has to be present in about five of
the eight sectors, which rejects circles that only touch a strong partial edge such as
an eyelid or a cluster of eyelashes. Candidates are ranked by edge strength multiplied
by the darkness of the disc inside. The best circle is refined on a half-pixel grid.

Illuminators often leave a ring of glints inside the pupil, which produces a circular
edge smaller than the pupil. The SDK therefore looks for a larger concentric edge; if
the ring between the two circles is as dark as the pupil, the larger circle is taken.

Pupil radius limits default to 3% to 22% of the shorter image side and can be set in
pixels with `minPupilRadius` and `maxPupilRadius`.

#### 3. Limbus (iris boundary)

The iris boundary is searched as a separate circle, so pupil and iris centres may
differ. Only the angular sectors in `irisAnglesToSearch` are used (by default
-40 to 40 degrees and 140 to 220 degrees, with 0 pointing right and 90 down), because
eyelids rarely cover the left and right sides of the iris. The search radius is limited
by `minIrisRadius` and `maxIrisRadius` (12% to 60% of the shorter side by default) and by
the allowed pupil-to-iris ratio (`minPupilIrisRatio` 0.15, `maxPupilIrisRatio` 0.75).

The search has two stages, because searching all centres at once lets eyelid and eye
corner edges win:

1. Centres within 2 pixels of the pupil centre are tried with a radial derivative taken
   over a wider scale, which measures the total step of the blurred limbus rather than
   iris texture. The four lateral sectors are combined by the 0.34 quantile, so both
   sides of the eye must show the edge, and at least 75% of the sectors must lie inside
   the image. The innermost local maximum that reaches 90% of the strongest edge is
   taken, since eyelids and eye corners lie further out. If nothing is found, the
   search is repeated with the 0.67 quantile, which accepts an edge visible in two of
   the four sectors.
2. Centre and radius are refined around that result: up to 12% of the radius
   horizontally but only 4% vertically, since lateral arcs fix the horizontal position
   well and the vertical one only weakly, and within 10% of the radius.

A pair is rejected when the pupil circle is not inside the iris circle.

#### 4. Eyelids

When `detectEyelids` is true, upper and lower eyelids are located separately. The
central 1.5 iris radii of the iris width are split into three vertical bands. In each
band, mean intensities of the iris rows (between pupil and limbus) are compared above
and below every row, and the eyelid is the row with the strongest step from bright
skin to darker iris. A step is accepted only if it is at least
`max(15, 0.2 * iris intensity)` grey levels and the skin side is brighter than the
typical iris intensity, measured as the median of the lateral iris sectors, by at least
`max(15, 1.5 * robust sigma)`. Three points define a parabola, which must be convex
towards the pupil; otherwise the most occluding point gives a horizontal line. The
upper eyelid is searched down to the pupil centre, since it can cover part of the
pupil.

#### 5. Normalization

The iris is unwrapped with Daugman's rubber-sheet model to a `normalizedWidth` x
`normalizedHeight` texture (256 x 64 by default) by bilinear sampling of the
full-resolution grayscale image. Each column is an angle, starting at 0 degrees (to
the right in image coordinates); each row interpolates linearly between the point on
the pupil circle and the point on the limbus circle at that angle, which handles
non-concentric circles and pupil dilation. The radial coordinate runs from 4% to 96%
of the way out, to stay clear of the blurred boundaries.

A sample is marked invalid when it lies outside the image, on a reflection (mask
recomputed at full resolution), above the upper eyelid or below the lower eyelid.
Finally, samples further than `outlierSigma` (3.0) robust standard deviations from the
median intensity of the lateral sectors are masked, which removes eyelashes (darker)
and residual skin or glints (brighter). The lateral statistics keep a large occluded
area from shifting the reference. If less than 20% of the texture remains valid,
extraction returns `null`.

`extractor().extract(image)` returns this texture as a `GRAY` image in which invalid
pixels are `-1`.

#### 6. Encoding

The texture is averaged into `templateRows` radial bands (16 by default, 4 texture rows
each). A column of a band is valid if at least half of its rows are valid; a band with
fewer than a quarter valid columns stays fully masked. Each band is a periodic signal
around the eye. Its mean is removed and it is filtered in the frequency domain (radix-2
FFT, so the texture width must be a power of two) with a one-sided 1D log-Gabor filter:

```
G(f) = exp( -ln(f / f0)^2 / (2 * ln(sigmaOnF)^2) ),  f0 = 1 / wavelength,  G = 0 for f <= 0
```

With the defaults `wavelength = 18` texture pixels and `sigmaOnF = 0.5`. Because the
filter has no DC response, the code does not depend on image brightness or contrast.
Keeping only positive frequencies yields a complex response whose phase is quantized
to two bits, the signs of the real and imaginary parts, at `templateCols` angular
positions (128 by default, every second texture column).

The mask bit of a cell is set only if the centre column is valid and at least three
quarters of the filter window (half a wavelength on each side) saw valid iris. Fragile
bits, the responses closest to zero, flip easily between captures; the weakest
`fragileBitFraction` (15%) of the real and of the imaginary responses among valid
cells are masked as well.

#### 7. Template format (IR2)

| Offset | Size | Content |
|---|---|---|
| 0 | 3 | ASCII `IR2` |
| 3 | 1 | Version, currently `1` |
| 4 | 1 | Rows (`templateRows`) |
| 5 | 1 | Columns / 32 |
| 6 | 1 | Bits per cell, always `2` |
| 7 | 1 | Reserved, `0` |
| 8 | rows x cols x 2 / 8 | Code bit plane |
| ... | rows x cols x 2 / 8 | Mask bit plane |

Bit `(r * cols + c) * 2` is the sign of the real part for row `r` and column `c`, and
the next bit the sign of the imaginary part. Bits are packed into 64-bit words stored
little-endian; every row occupies whole words, so an eye rotation is a circular shift
of each row. With the defaults a template is 16 x 128 x 2 = 4096 code bits plus 4096
mask bits: 8 + 512 + 512 = **1,032 bytes**.

A template that starts with `IR2` but whose length does not match its header, or whose
header has another version, another number of bits per cell, or 0 rows or 0 columns, is
damaged (the encoder writes 1 to 255 rows and 32 to 2048 columns). The matcher throws
`IllegalArgumentException` when it reads one: both templates of `matches` and `score` when
both are `IR2` templates, the probe of `identify` and `matchesAny` when their list is not
empty, and every template of the list when the probe is an `IR2` template.

#### 8. Matching

Two templates are compared with the masked fractional Hamming distance. The probe is
shifted circularly by -`maxShift` to +`maxShift` columns (8 by default; one column is
360 / 128 = 2.8 degrees, so about plus or minus 22.5 degrees of head tilt are
compensated). For every shift:

```
n      = popcount(maskA AND maskB)                  bits valid in both templates
HDraw  = popcount((codeA XOR codeB) AND maskA AND maskB) / n
HDnorm = 0.5 - (0.5 - HDraw) * sqrt(n / normalizationBits)
```

The normalization (Daugman) pulls comparisons that rest on few bits towards 0.5, so a
small overlap cannot produce a confident match. `normalizationBits` defaults to 40% of
the template bits (1,638 for the default size). Shifts with fewer than
`minComparedBitsFraction` (15%, 614 bits by default) common bits are ignored. The
smallest `HDnorm` over all shifts gives the score `1 - HDnorm`: 1.0 for identical codes,
about 0.5 for unrelated irises. If no shift has enough common bits, or the templates
have different dimensions, the score is 0.

For 1:N search, `identify` prepares all rotations of the probe once and scans the
gallery linearly; with the defaults each comparison is 17 shifts over 64 words of code
and mask. It returns the index and score of the best candidate if the score reaches
the threshold.

Templates created by SDK 0.6 and earlier have no `IR2` header. Two such templates are
still compared with the old byte-equality method and `legacyThreshold` (0.7), but a
legacy template never matches an `IR2` template (score 0). To move to the new
algorithm, re-enroll from the stored images.

#### Choosing the threshold

The default threshold 0.67 corresponds to a Hamming distance of 0.33. The right value
depends on your sensors, population, capture conditions and the false match rate you
can accept, especially for large 1:N galleries, where the chance of a false match grows
with the gallery size. Measure score distributions on your own images with the
[benchmark](#accuracy-and-the-benchmark) and set `IrisMatchProperties(threshold = ...)`.

### Configuration reference

All radii are in pixels of the input image. Changing any encoding parameter, or the
texture size, produces templates that are not comparable with existing ones.

`IrisExtractProperties`

| Parameter | Default | Meaning |
|---|---|---|
| `workingSize` | 240 | Shorter side of the downscaled copy used for segmentation (at least 80) |
| `minPupilRadius`, `maxPupilRadius` | `null` (3% and 22% of the shorter side) | Pupil radius limits |
| `minIrisRadius`, `maxIrisRadius` | `null` (12% and 60% of the shorter side) | Limbus radius limits |
| `minPupilIrisRatio`, `maxPupilIrisRatio` | 0.15, 0.75 | Allowed pupil/iris radius ratio |
| `irisAnglesToSearch` | `-40..40`, `140..220` degrees | Sectors used to find the limbus |
| `normalizedWidth` | 256 | Texture width; a power of two, at least 64, and a multiple of `templateCols` |
| `normalizedHeight` | 64 | Texture height, at least 8 |
| `detectEyelids` | `true` | Detect and mask upper and lower eyelids |
| `outlierSigma` | 3.0 | Mask texture samples further than this many robust standard deviations from the iris median |

`IrisEncodeProperties`

| Parameter | Default | Meaning |
|---|---|---|
| `templateRows` | 16 | Radial bands (1 to 255) |
| `templateCols` | 128 | Angular positions; a multiple of 32, 32 to 2048 |
| `wavelength` | 18.0 | Log-Gabor centre wavelength in texture pixels (greater than 2) |
| `sigmaOnF` | 0.5 | Log-Gabor bandwidth (0.1 to 0.95) |
| `fragileBitFraction` | 0.15 | Share of weakest responses masked per bit plane (0 to 0.5) |
| `templateWidth`, `templateHeight` | 32, 4 | Deprecated, ignored by the v2 encoder |

`IrisMatchProperties`

| Parameter | Default | Meaning |
|---|---|---|
| `threshold` | 0.67 | Similarity threshold, `1 - HD` |
| `maxShift` | 8 | Rotation compensation in template columns, each side |
| `minComparedBitsFraction` | 0.15 | Minimum share of bits valid in both templates |
| `normalizationBits` | `null` (40% of template bits) | Reference bit count for score normalization |
| `legacyThreshold` | 0.7 | Threshold for pre-0.7 templates |

### Quality assessment

`iris().quality().assess(image)` segments the eye with the configured extractor
settings and reports the components of ISO/IEC 29794-6. It returns `null` when no iris
is found. Typical use is to ask for another capture before enrollment:

```kotlin
val q = sdk.iris().quality().assess(eye)
if (q == null || !q.isAcceptable) {
    // retake; q?.issues lists the failed checks
}
```

| Metric (`IrisQuality`) | How it is measured | Default threshold (`IrisQualityProperties`) and issue |
|---|---|---|
| `usableIrisArea` | Share of the normalized iris not masked by eyelids, eyelashes, reflections or image borders, 0 to 100 | `minUsableIrisArea` = 70<br>→ `LOW_USABLE_IRIS_AREA` |
| `irisScleraContrast` | `100 * (S - I) / (S + I)`; medians of sclera (1.1 to 1.25 iris radii) and outer iris in the lateral sectors; 0 if the sclera is outside the image | `minIrisScleraContrast` = 5<br>→ `LOW_IRIS_SCLERA_CONTRAST` |
| `irisPupilContrast` | `100 * (I - P) / (I + P)`; inner iris median and the lower quartile of pupil samples, which suppresses glints | `minIrisPupilContrast` = 30<br>→ `LOW_IRIS_PUPIL_CONTRAST` |
| `greyScaleUtilisation` | Entropy of the 256-bin image histogram, bits | `minGreyScaleUtilisation` = 6<br>→ `LOW_GREY_SCALE_UTILISATION` |
| `irisRadius` | Limbus radius, pixels | `minIrisRadius` = 75<br>→ `SMALL_IRIS` |
| `pupilIrisRatio` | `100 * pupil radius / iris radius` | `pupilIrisRatioRange` = 20 to 70<br>→ `PUPIL_TOO_SMALL_OR_LARGE` |
| `irisPupilConcentricity` | `100 * (1 - centre distance / iris radius)` | `minIrisPupilConcentricity` = 90<br>→ `LOW_CONCENTRICITY` |
| `marginAdequacy` | Worst margin between iris and image border, relative to 0.6 iris radius left and right and 0.2 iris radius top and bottom, capped at 100 | `minMarginAdequacy` = 80<br>→ `IRIS_TOO_CLOSE_TO_EDGE` |
| `sharpness` | Daugman's focus measure: power of the response to an 8 x 8 kernel (-1 outside, +3 in the central 4 x 4) over the visible iris, after scaling the image so that the iris radius is at most about 100 px; mapped to 0 to 100 by `x^2 / (x^2 + 120^2)` | `minSharpness` = 50<br>→ `OUT_OF_FOCUS` |

`score` (0 to 100) is the usable iris area multiplied by `min(1, value / threshold)` for
every other metric, so each metric below its threshold reduces it proportionally.
`issues` lists the failed checks and `isAcceptable` is true when it is empty.

The formulas follow the components of ISO/IEC 29794-6 but this is not a certified
implementation of the standard. Confirm the thresholds on images from your own capture
devices.

## Face recognition and liveness

### API

| Call | Returns | Description |
|---|---|---|
| `face().extractor().extract(nativeImage)` | `NativeImage?` | Face crop, aligned on JVM, `null` if no usable face |
| `face().encoder().encode(nativeImage)` | `DataBytes` | Embedding of an image that is already a face crop |
| `face().encoder().extractAndEncode(nativeImage)` | `DataBytes?` | Extract with alignment, then encode |
| `face().matcher().matchScore(t1, t2)` | `Double` | Distance between two embeddings; lower is more similar |
| `face().matcher().matches(t1, t2)` | `Boolean` | `distance <= threshold` |
| `face().matcher().matchScoreMin(t, list)` / `matchesAny(t, list)` | `Double` / `Boolean` | Smallest distance to any template in the list |
| `face().livenessPhoto().score(nativeImage)` / `validate(...)` | `Double` / `Boolean` | Liveness score of a face crop; valid if `score > threshold` |
| `face().livenessPhoto().extractAndScore(...)` / `extractAndValidate(...)` | `Double` / `Boolean?` | Extract the face first (no alignment); `-1.0` or `null` when no face is found |
| `face().livenessPosition().detectPosition(nativeImage)` | `Int` | 0 straight, 1 left, 2 right, 3 top, 4 bottom |

Note that for faces `matchScore` is a distance, unlike the iris matcher's similarity.

```mermaid
%%{init: {"htmlLabels": false, "flowchart": {"htmlLabels": false, "wrappingWidth": 240}}}%%
flowchart TD
    IMG["NativeImage"] --> DET["Platform face detector<br/>Android: ML Kit<br/>iOS: Vision<br/>JVM: BlazeFace in TFLite"]
    DET --> CROP["Face crop"]
    CROP --> PRE1["Resize to model input<br/>per-image standardization"]
    PRE1 --> NET["TFLite FaceNet-type model"]
    NET --> EMB["float32 embedding<br/>big-endian bytes"]
    EMB --> DIST["L2-normalized<br/>Euclidean distance;<br/>match if at most<br/>the threshold"]
    CROP --> PRE2["Resize to model input<br/>scale to -1..1, planar CHW"]
    PRE2 --> LIVE["TFLite liveness model"]
    LIVE --> MAP["Mean of 14 x 14 output map;<br/>live if the mean exceeds<br/>the threshold"]
```

### Face extraction per platform

| | Android | iOS | JVM |
|---|---|---|---|
| Detector | ML Kit face detection, fast mode, all landmarks | Vision `VNDetectFaceLandmarksRequest` | MediaPipe BlazeFace short-range model, 128 x 128 letterboxed input (details below) |
| Face chosen | Largest | First result | Largest |
| Requirements | Box strictly inside the image, both eye landmarks found | Box origin inside the image, both eye landmarks found | None beyond a detection |
| Crop | The detection box | The detection box | Square, 20% margin around the box, resampled to 192 x 192 |
| Alignment | Rotated only if the eye line is tilted by more than 45 degrees | Rotated only if the eye line is tilted by more than 45 degrees | Eyes from the model's keypoints; crop rotated so the eye line is level when the tilt is at most 30 degrees |

The JVM detector runs `face_detection_short_range.tflite`, keeps detections with a score of at least
0.5, merges them with weighted non-maximum suppression at IoU 0.3, as MediaPipe does, and drops
faces smaller than `max(24, shortSide / 8)` pixels.

On Android the detector is called synchronously (`Tasks.await`), so face operations
must run off the main thread. The JVM detector model (230 KB, Apache License 2.0, from
MediaPipe) is bundled in the JAR and read from the classpath; it is best for faces within
about two metres of the camera, which covers enrollment photos and selfies.

### Encoding and matching

The encoder resizes the crop to `inputWidth` x `inputHeight` (bilinear on Android,
area averaging on the JVM, Core Graphics high-quality interpolation on iOS) and
standardizes it per image: `(x - mean) / max(std, 1 / sqrt(N))` over all pixel values,
as FaceNet expects. The model output is `outputLength` float32 values, returned as
`4 * outputLength` bytes in big-endian order on all platforms. On iOS, the
`encode(Image)` path converts the SDK image to grey replicated in three channels; the
`NativeImage` path uses RGB on all platforms.

The matcher L2-normalizes both embeddings and returns their Euclidean distance: 0 for
identical directions, `sqrt(2)` for orthogonal ones, 2 for opposite ones. Normalizing
in the matcher keeps distances comparable for models without a final L2 layer.
Templates of different lengths cause an `IllegalArgumentException`.
A template without a direction is not the embedding of a face: an empty one, one whose
values are all zero, or one with a value that is not a finite number (NaN or an infinity,
as damaged or wrongly decoded bytes often contain) is at the distance
`Double.POSITIVE_INFINITY` from every template, so it matches nothing at a finite
threshold, and `matchScoreMin` and `matchesAny` pass over it.

`FaceMatchProperties` accepts thresholds from 0 to 2 and throws an
`IllegalArgumentException` for any other value: above 2 every pair of faces would
match, below 0 none would. SDK versions before 0.7 compared the embeddings without
normalizing them, so with a model that has no final L2 layer, a threshold chosen
with those versions has to be calibrated again.

### Photo liveness

The photo liveness check is written for a DeePixBiS-type model: the face crop is
resized to `inputWidth` x `inputHeight`, scaled to [-1, 1] with `(x / 255 - 0.5) / 0.5`,
converted to planar channel-first layout, and the model's 14 x 14 map of live
probabilities is averaged. `validate` returns `score > threshold`. The
`extractAndScore` and `extractAndValidate` variants run the platform face extractor
first, without alignment.

### Position check

`detectPosition` classifies head orientation against `threshold` (degrees) using the
detector's angles: `1` (left) if yaw >= threshold, `2` (right) if yaw <= -threshold,
`3` (top) and `4` (bottom) from the second angle, otherwise `0`. On Android the second
angle is ML Kit's `headEulerAngleZ`, which is in-plane rotation; on iOS it is Vision's
pitch, which Vision reports from iOS 15 (earlier versions are treated as 0). The JVM
implementation always returns `0`.

## Fingerprint recognition

The fingerprint engine is a Kotlin port of [SourceAFIS](https://sourceafis.machinezoo.com/)
3.18.1 by Robert Važan (Apache License 2.0, see
[NOTICE.md](src/commonMain/kotlin/net/iriscan/sdk/finger/impl/afis/NOTICE.md)). It is plain
common Kotlin, so it runs the same on Android, iOS and the JVM, and it gives the same minutiae
and the same scores as SourceAFIS for Java, to the last bit.

### API

```kotlin
BiometricSdkFactory.initialize(
    BiometricSdkFactory.configBuilder()
        .withFinger() // 500 dpi images, threshold 40
        .build()
)
val finger = BiometricSdkFactory.getInstance()!!.finger()

// An ISO/IEC 19794-2:2005 record as DataBytes (ByteArray on Android and the JVM,
// NSData on iOS), or null if no minutiae were found
val enrolled = finger.encoder().extractAndEncode(scan) ?: error("No fingerprint found")
val probe = finger.encoder().extractAndEncode(otherScan, dpi = 1000.0)
    ?: error("No fingerprint found")

finger.matcher().score(enrolled, probe)            // 0 = no similarity; 40 = FMR 0.01%
finger.matcher().matches(enrolled, probe)          // score >= threshold
finger.matcher().identify(probe, gallery)          // FingerMatch(index, score), or null
                                                   // below the threshold
finger.matcher().score(enrolled, otherVendorRecord) // ISO/IEC 19794-2:2005 or 2011
                                                    // from other systems
```

| Interface | Methods |
|---|---|
| `FingerEncoder` | `extractAndEncode(image)`, `extractAndEncode(image, dpi)` |
| `FingerMatcher` | `score`, `matches`, `matchesAny`, `identify` |

### Input images

The engine expects images from a contact fingerprint scanner or a scanned ink print: dark ridges
on a light background, at a known resolution. Gray images are read as they are; color images are
turned to gray as the average of the three channels. Images at other resolutions than 500 dpi are
scaled to 500 dpi first, so give the real `dpi`: a wrong value lowers the scores. Photos of a
finger taken with a phone camera are a different problem (contactless fingerprints) and are not
supported.

### How it works

1. **Segmentation.** The image is split into 15-pixel blocks; blocks with too little contrast,
   absolute or compared with the rest of the image, are background.
2. **Ridges.** Each block is equalized, the ridge orientation is estimated from pixel
   neighborhoods, the image is smoothed along the ridges and compared with a smoothing across
   them, which gives a binary image of ridges and one of valleys.
3. **Skeletons.** Both binary images are thinned to one-pixel lines and traced into graphs.
   Filters remove dots, pores, short tails and fragments, and join ridges broken by small gaps.
4. **Minutiae.** Ends of ridge lines are ridge endings; ends of valley lines are bifurcations.
   Minutiae near the edge of the print and dense clouds of minutiae are dropped, and at most 100
   are kept.
5. **Matching.** Every minutia is linked to its nearest neighbors by edges (length and two
   angles). Edges of the two templates that agree are used as starting pairs; from each, the
   matcher grows a tree of paired minutiae along agreeing edges and scores it by the number of
   pairs, the supporting edges, the minutia types and the distance and angle errors. The best
   tree gives the score, shaped so that 40 corresponds to a false match rate of 0.01%.

### Configuration reference

| Property | Default | Meaning |
|---|---|---|
| `FingerEncodeProperties.dpi` | `500.0` | Resolution of images passed without a `dpi` (20-20000) |
| `FingerMatchProperties.threshold` | `40.0` | Score from which templates count as the same finger. On the SourceAFIS scale, 40 is FMR 0.01%, 30 is 0.1% and 20 is 1% |

### Template format

The template is an ISO/IEC 19794-2:2005 finger minutiae record, the version most systems read
and the one NIST MINEX tested: one finger view, 500 dpi (197 pixels per cm), finger position
unknown, live-scan plain, finger quality 100, minutia quality 0, no extended data; 30 bytes
plus 6 per minutia (270 bytes for 40 minutiae). The bytes are the same as those of SourceAFIS
`FingerprintCompatibility.exportTemplates(ISO_19794_2_2005, ...)`.
[biometric-converter](https://github.com/biometric-technologies/biometric-converter) reads it
and turns it into ANSI INCITS 378 or the ISO card formats.

The matcher also reads records of version 2005 and 2011 from other systems, as SourceAFIS
imports them: positions are scaled to 500 dpi, minutiae of type "other" become ridge endings,
extended data (ridge counts, cores, deltas) is skipped, and a record with several finger views
is compared by its first view.

Two things to know when mixing with other extractors:

- Directions are stored in 256 steps (1.4 degrees); the SourceAFIS engine works with full
  precision inside, so a record scores very slightly lower than the extraction it came from.
- SourceAFIS places a ridge ending at the end of the ridge skeleton. The standard places it
  where the valley skeleton forks, about half a ridge period further, so ridge endings of other
  extractors lie a few pixels away from ours. Cross-vendor accuracy has not been measured.

### Tests

`FingerTest` and `FingerIsoTest` (common) check matching, 1:N search, the record layout, 2011
and multi-view records and input checks on synthetic fingerprints. `SourceAfisParityTest` (JVM)
runs SourceAFIS for Java 3.18.1 next to the port on synthetic prints at 420, 500 and 640 dpi,
with noise, shifts and rotations, and requires identical engine scores for every pair, templates
identical to the SourceAFIS ISO 2005 export byte for byte, and identical scores on ISO 2005 and
2011 records.

## Model loading and caching

Face and liveness models are loaded through `ResourceIO`, which is initialized by
`BiometricSdkFactory.initialize`. A model `path` has the form `location:path`:

| Prefix | Android | iOS | JVM |
|---|---|---|---|
| `assets:` | APK assets | no | no |
| `bundle:` | no | Main bundle resource (name and extension) | no |
| `classpath:` | yes | no | yes |
| `file:` | File in the app's internal files directory (`Context.openFileInput`) | Absolute path | Absolute path |
| `https:` | yes | yes | yes |

Examples:

```text
assets:models/facenet.tflite
bundle:facenet.tflite
classpath:/models/facenet.tflite
file:/opt/models/facenet.tflite
https://example.com/facenet.tflite
```

Local paths are read on every initialization. `https:` resources are downloaded with
Ktor and cached under a fixed name per
model type, `facenet.tflite` or `liveness-photo.tflite`, in the platform cache
directory (`Context.cacheDir`, `NSCachesDirectory`, `${java.io.tmpdir}/.biometric-sdk/`).
Once cached, the file is used without contacting the server.

The model configuration classes accept `modelChecksum`, `modelChecksumMethod`
(`HashMethod.SHA256` or `HashMethod.CRC32`) and `overrideCacheOnWrongChecksum`. The
checksum is compared as text: SHA-256 as lowercase hex; CRC-32 as Kotlin's signed
hexadecimal `Int.toString(16)`, kept for compatibility with earlier versions. When all
three are set:

- the downloaded (or locally read) file must match the checksum, otherwise an
  `IOException` is thrown;
- with `overrideCacheOnWrongChecksum = true`, a cached file with a different checksum
  is replaced by a fresh download.

Checksums are currently applied only on iOS. On Android and the JVM the interpreter
loads the model through a code path that accepts these arguments but does not check
them (see [Limitations](#limitations-and-known-gaps)). Because the cache name does not
depend on the URL, changing the model URL on Android or the JVM does not replace a
cached model; clear the cache file to force a new download.

### Model sources (planned)

The configuration classes above will take a `ModelSource` (`net.iriscan.sdk.core.io`) in
place of `path` and the three checksum parameters: one type for every operation that runs
a model, face detection on the JVM, face encoding and liveness now, iris segmentation and
fingerprint minutiae later. The type is in the SDK so that its API can be agreed on; no
configuration takes it yet.

| Source | The model | SHA-256 |
|---|---|---|
| `ModelSource.BuiltIn` | The SDK's own model for the operation; an operation without one rejects it | none |
| `ModelSource.AppResource(path)` | Shipped in the app: a classpath resource on the JVM, an asset on Android, a main bundle resource on iOS, by its path from the root, such as `"models/facenet.tflite"` | optional |
| `ModelSource.File(path)` | A file on the device, by its absolute path (on Android too), such as `"/opt/models/facenet.tflite"` | optional |
| `ModelSource.Download(url, sha256)` | Downloaded from an `https://` URL at the first initialization and cached on the device | required |

A checksum is the SHA-256 of the file as `sha256sum` prints it; CRC-32 is not accepted.
A download is cached under its checksum, so a new model never reuses an old cached file,
a damaged cached file is downloaded again, and a download with another checksum fails
`initialize` with an `IOException`. A URL that is not `https://`, a blank path or a
checksum that is not a SHA-256 throws `IllegalArgumentException` when the source is
created (a throwing initializer in Swift).

## Images, records and I/O

### Image types

`Image` is the SDK's own raster type, used by the iris pipeline and the common codecs:
`Image(width, height, colorType, colors)`, where `colors` is an `IntArray` in row-major
order. `RGB` pixels are `0xRRGGBB`, `GRAY` pixels 0 to 255 (`-1` marks masked pixels in
iris textures), `BINARY` pixels 0 or 1. `NativeImage` is the platform image used by the
face module (`Bitmap`, `CGImageRef` wrapper, `BufferedImage`).

### `io()` operations

| Call | Description |
|---|---|
| `readImage(bytes)` | Decode PNG or BMP in common code (format detected from the signature) into an `Image`: `GRAY` for grayscale files, `RGB` (0xRRGGBB) otherwise |
| `writeImage(image, ImageFormat.PNG / BMP)` | Encode in common code; `JPEG` throws `UnknownFormatException` |
| `readNativeImage(dataBytes)` | Decode with the platform decoder (any format the platform supports) |
| `writeNativeImage(nativeImage, format)` | Android: PNG or JPEG (quality 90), BMP not supported. JVM: PNG, JPEG, BMP via ImageIO. iOS: returns the raw 32-bit pixel buffer regardless of `format` |
| `convert(...)`, `convertTo...(...)` | Conversion between `Image` and the platform image, listed in [Architecture](#how-platform-code-is-split) |
| `readRecord(bytes)`, `writeRecord(record)` | Read and write ISO/IEC 19794-6 iris image and 19794-2 finger minutiae records (see below); anything else throws `UnknownFormatException` |

The common PNG decoder reads non-interlaced 8-bit images of every color type (grayscale,
grayscale with alpha, RGB, RGB with alpha, palette), all five row filters and image data
split across several IDAT chunks, and checks every chunk CRC. Alpha is dropped. It
writes `RGB` images as RGB and `GRAY` or `BINARY` images as grayscale. zlib inflate and
deflate are implemented in Kotlin, so PNG behaves the same everywhere. 16-bit and
interlaced PNGs are rejected with an `IOException`; for those, and for JPEG or TIFF,
decode with the platform (`readNativeImage` followed by `convert`).

The BMP codec reads uncompressed 8-bit (palette), 24-bit and 32-bit bitmaps, bottom-up
or top-down; an 8-bit bitmap with a gray palette becomes a `GRAY` image. It writes
24-bit bitmaps.

### ISO/IEC biometric records

`io().readRecord(bytes)` recognizes both formats by their signature and returns an
`IsoRecord19794_6` or an `IsoRecord19794_2`; `io().writeRecord(record)` writes them back. A
record to write must carry its format's identifier (`IIR` or `FMR`), as read records do. The
serializers are public classes that can also be used directly:

```kotlin
val serializer = IsoRecord19794_6Serializer()
if (serializer.canRead(bytes)) {
    val record: IsoRecord19794_6 = serializer.read(bytes)
    val firstImage: ByteArray = record.data.first().image   // e.g. PNG or JPEG 2000 bytes
}
```

| Class | Standard | Detected by | Content |
|---|---|---|---|
| `IsoRecord19794_6Serializer` | ISO/IEC 19794-6, iris image data | `IIR` signature | General header (format id, version, number of irises, certification flag, eyes represented) and per-image representation headers: capture date, device technology, vendor and type ids, quality blocks, eye label, image type, image format (raw, JPEG 2000, PNG), orientation and compression history, size, bit depth, range, roll angle and uncertainty, iris centre and diameter bounds, image data |
| `IsoRecord19794_2Serializer` | ISO/IEC 19794-2, finger minutiae | `FMR` signature | General header and per-finger representations: capture date, device ids, quality and certification records, finger position, sampling rates, impression type, size, minutiae (type, x, y, angle, quality) and extended data |

The field layout matches the 2011 editions of both standards (16-byte and 15-byte
general headers). Capture times are written and read in UTC with millisecond precision.
Writing and reading a record gives back the same record, which the tests check field by
field; the serializers are not validated against the conformance tests of ISO/IEC 29109.

## Accuracy and the benchmark

### Running the benchmark

`IrisDatasetBenchmark` is a JVM test (`src/jvmTest`) that enrolls every image of a
dataset with the default properties, compares all pairs and prints the results. It is
skipped unless `IRIS_DATASET` is set.

```sh
IRIS_DATASET=/data/CASIA-Iris-Interval IRIS_REPORT=build/iris-report \
  ./gradlew jvmTest --tests '*IrisDatasetBenchmark*'
```

| Variable | Meaning |
|---|---|
| `IRIS_DATASET` | Directory searched recursively for `bmp`, `jpg`, `jpeg`, `png`, `tif`, `tiff` files |
| `IRIS_SUBJECT` | Regex with one group that extracts the identity (one eye of one person) from the path relative to `IRIS_DATASET`. Default: the parent directory, which fits layouts such as CASIA-Iris-Interval `001/L/S1001L01.jpg` |
| `IRIS_LIMIT` | Maximum number of images |
| `IRIS_REPORT` | Directory for `scores.csv` (every comparison: subjects, genuine flag, score, compared bits, shift) and `det.csv` (FMR and FNMR for thresholds 0.40 to 1.00 in steps of 0.005) |

The report contains, in the terms of ISO/IEC 19795-1:

- **Failure to enroll**: images that could not be read or segmented, or whose usable
  texture was below 20%. Time per image is printed as well.
- **Genuine and impostor score distributions**: mean, standard deviation, minimum and
  maximum of `1 - HD` for pairs of the same eye and of different eyes.
- **EER**: the error rate at the threshold where FNMR and FMR are closest (thresholds
  0.40 to 1.00, step 0.001), with that threshold.
- **FNMR at fixed FMR**: for FMR of 1%, 0.1%, 0.01% and 0.001%, as far as the number of
  impostor pairs allows, with the threshold that achieves it.
- **FNMR and FMR at the configured default threshold**.

To evaluate other settings, change the property objects at the top of the test.

The unit tests in `commonTest` also check the pipeline on synthetic near-infrared eyes
(`SyntheticIris`): segmentation accuracy, eyelid masking, rotation compensation,
invariance to brightness and contrast, template serialization, 1:N identification and
separation of genuine and impostor scores. Synthetic data catches regressions but does
not measure accuracy.

## Where it is used

- Face match in [Inji Wallet](https://docs.iriscan.com/mosip), listed as compliant on the [MOSIP marketplace](https://marketplace.mosip.io/products/257).
- [Iriscan Cloud](https://www.iriscan.com/iris-recognition-sdk) and the Iriscan iris de-duplication server.
- Apps built with the [React Native wrapper](https://github.com/biometric-technologies/biometric-sdk-react-native).

## Related repositories

- [biometric-sdk-react-native](https://github.com/biometric-technologies/biometric-sdk-react-native): the same face match and liveness for React Native apps.
- [biometric-sdk-android-example](https://github.com/biometric-technologies/biometric-sdk-android-example) and [biometric-sdk-ios-example](https://github.com/biometric-technologies/biometric-sdk-ios-example): minimal apps that enroll and identify.
- [biometric-sdk-cocoapods-release](https://github.com/biometric-technologies/biometric-sdk-cocoapods-release): the prebuilt iOS framework behind the pod.
- [liveness-detection-model](https://github.com/biometric-technologies/liveness-detection-model): training code and released liveness models.
- [biometric-converter](https://github.com/biometric-technologies/biometric-converter): fingerprint images to ISO and ANSI minutiae templates.
- [docs](https://github.com/biometric-technologies/docs): source of the developer documentation.

## Building from source

Requirements:

- JDK 17 to run Gradle (the libraries target Java 11 bytecode)
- Android SDK with platform 35 (`ANDROID_HOME` or `sdk.dir` in `local.properties`)
- For the iOS targets: macOS with Xcode (CI uses Xcode 16.4) and CocoaPods

Toolchain versions in the build: Kotlin 2.3.0, Gradle 8.14.3 (wrapper), Android Gradle
Plugin 8.13.2.

```sh
./gradlew jvmTest                          # common and JVM tests on the JVM
./gradlew jvmTest compileDebugKotlinAndroid  # what the Linux CI job runs
./gradlew build                            # all targets the host supports, with tests
./gradlew allTests                         # tests on every target the host can run
./gradlew podPublishDebugXCFramework       # iOS XCFramework (macOS)
./gradlew publishToMavenLocal              # install into ~/.m2 for local testing
```

Main dependencies:

| Source set | Dependencies |
|---|---|
| common | kotlinx-datetime 0.6.2, kotlinx-coroutines 1.10.2, Napier 2.7.1, Ktor client 3.2.3 |
| Android | LiteRT 2.3.2 (CompiledModel API), ML Kit face detection 16.1.7, Ktor OkHttp |
| iOS | TensorFlowLiteObjC 2.12.0 (CocoaPods), Ktor Darwin |
| JVM | JavaCPP TensorFlow Lite 2.21.0-1.5.14, Ktor OkHttp |

## CI and releases

Two GitHub Actions workflows live in `.github/workflows`:

**`validate.yml`** runs on pushes to `dev` and on pull requests to `master` and `dev`:

- `build` on `macos-15` with Xcode 16.4, JDK 17 and CocoaPods:
  `./gradlew clean build podPublishDebugXCFramework`
- `jvm-android` on `ubuntu-latest` with JDK 17:
  `./gradlew jvmTest compileDebugKotlinAndroid`

**`release.yml`** runs on every push to `master`:

1. `check-version` reads the version with `./gradlew -q printVersion` and continues only
   if no git tag with that version exists yet.
2. `jvm-android` signs the artifacts and publishes all Maven publications with
   `publishAllPublicationsToSonatypeRepository closeAndReleaseSonatypeStagingRepository`.
   Publishing goes to Maven Central through the Central Portal's OSSRH-compatible
   staging API (`ossrh-staging-api.central.sonatype.com`); the legacy OSSRH service was
   shut down in June 2025.
3. `cocoapods` (macOS, Xcode 16.4) builds the release XCFramework with
   `podPublishReleaseXCFramework`, commits it to
   `biometric-technologies/biometric-sdk-cocoapods-release` (the checkout uses the deploy key
   in the `COCOAPODS_GIT_DEPLOY_KEY` secret) and tags it with the version. It no longer runs
   `pod trunk push`: CocoaPods trunk is read-only since 2 December 2026.
4. `git-release` creates a GitHub release named `v<version>` with the JAR and AAR files
   and the zipped XCFramework.

To release, raise `version` in `build.gradle.kts` and merge into `master`. The workflow
needs these repository secrets: `SIGNING_KEY_ID`, `SIGNING_PASSWORD`,
`SIGNING_SECRET_KEY_RING` (base64-encoded key ring), `OSSRH_USERNAME` and
`OSSRH_PASSWORD` (a Central Portal user token), `COCOAPODS_GIT_DEPLOY_KEY` and
`COCOAPODS_TRUNK_TOKEN`.

For a local publication, the same values can be put into `local.properties`
(`signing.keyId`, `signing.password`, `signing.secretKeyRingFile`, `ossrhUsername`,
`ossrhPassword`); artifacts are signed only when `SIGN_JAR_AND_AAR=true`.

## Limitations and known gaps

Accuracy and standards

- Thresholds must be calibrated. The iris threshold 0.67 is a starting point checked on
  one dataset, the quality defaults follow values commonly used with ISO/IEC 29794-6,
  and face and liveness thresholds depend entirely on the model you supply.
- Nothing in the SDK is a certified implementation of an ISO/IEC standard. Quality
  metrics follow the components of ISO/IEC 29794-6, and the record serializers follow
  the layout of ISO/IEC 19794-6 and 19794-2, without conformance testing.
- The iris pipeline is tuned for near-infrared images; visible-light iris images have
  not been evaluated. There is no iris presentation attack detection.
- The fingerprint engine is made for contact-scanner images. Phone camera photos of a
  finger are not supported, and there is no fingerprint presentation attack detection.
- 1:N iris identification is an exhaustive linear scan in memory. It has no index, so
  very large galleries need partitioning or a dedicated service.

Not implemented

- `qualityControl()` and the `BiometricRecord` overloads of the iris API throw
  `NotImplementedError`.
- Fingerprint templates are written as ISO/IEC 19794-2:2005 only; ANSI INCITS 378 and the
  card formats go through biometric-converter. The fingerprint engine is not MINEX-certified.
- Position liveness is not implemented on the JVM.

Known issues

- Model checksums are not verified on Android and the JVM (the data-loading path of
  `ResourceIO` ignores them); only iOS checks them.
- `writeNativeImage` on iOS returns raw pixels instead of an encoded file, and on Android
  does not support BMP.
- The common PNG decoder does not read 16-bit or interlaced files.
- The 19794-6 range field (camera to eye distance) is kept only as "unassigned",
  "failed" or "measured": a measured distance is read back as `RANGE_OVERFLOW`.
- The record serializers, and so `io().readRecord()`, recognize a record by its signature
  alone. A record of the 2005 editions (version `010` for iris images, ` 20` for finger
  minutiae) is read with the 2011 layout: this throws, or gives a record without images or
  fingers when its capture device field is 0.
- Face extraction differs between platforms (choice of face, crop margin, alignment),
  so embeddings of the same photo are not guaranteed to be identical across platforms.
- `BiometricSdkFactory.initialize` cannot reconfigure an initialized SDK, and debug
  logging is always installed.

For large-scale 1:N de-duplication, see the
[iris de-duplication service](https://www.iriscan.com/iris-deduplication); for other
licensing terms, [iriscan.com/get-started](https://www.iriscan.com/get-started).

## Contributing

Bug reports with steps that reliably reproduce the problem, and feature requests, are
welcome as [GitHub issues](https://github.com/biometric-technologies/biometric-sdk/issues).

For pull requests:

- Open pull requests against `dev`. `master` is the release branch: every push to it
  publishes a release when the version has changed.
- Keep platform code to what genuinely needs the platform; algorithms belong in
  `commonMain`.
- Add or update tests in `commonTest` (and `jvmTest` where JVM-only tooling is needed),
  and make sure `./gradlew jvmTest compileDebugKotlinAndroid` passes; the macOS CI job
  builds the iOS targets.
- Changes to the iris algorithm should state their effect on the benchmark (failure to
  enroll, EER and FNMR at fixed FMR) on a dataset you can name, together with the
  dataset size.
- Code style is the official Kotlin style (`kotlin.code.style=official`).

## License

GNU General Public License v3.0, see [LICENSE.md](LICENSE.md). You can use, change and redistribute the SDK freely as long as your software is open source under the same terms. For a closed-source product, Iriscan offers a [commercial license](https://www.iriscan.com/commercial-license).

The fingerprint engine in `finger.impl.afis` is a port of SourceAFIS for Java, Copyright Robert Važan and contributors, Apache License 2.0; see its [NOTICE.md](src/commonMain/kotlin/net/iriscan/sdk/finger/impl/afis/NOTICE.md).
The JVM face detector model `face_detection_short_range.tflite` is MediaPipe's BlazeFace short-range model, Copyright Google LLC, Apache License 2.0; see [its notice](src/jvmMain/resources/models/NOTICE.md).

## Contact

Bugs and feature requests: [open an issue](https://github.com/biometric-technologies/biometric-sdk/issues). Everything else: info@iriscan.com, https://www.iriscan.com.
