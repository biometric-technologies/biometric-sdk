import kotlinx.kover.gradle.plugin.dsl.AggregationType
import kotlinx.kover.gradle.plugin.dsl.CoverageUnit
import kotlinx.kover.gradle.plugin.dsl.GroupingEntityType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("multiplatform") version "2.2.20"
    kotlin("native.cocoapods") version "2.2.20"
    id("io.github.gradle-nexus.publish-plugin") version "2.0.0"
    id("maven-publish")
    id("com.android.library")
    id("convention.publication")
    // test coverage of the JVM and Android unit tests (commonTest runs as part of them)
    id("org.jetbrains.kotlinx.kover") version "0.9.1"
}

group = "net.iriscan"
version = "0.7.0"

repositories {
    google()
    mavenCentral()
}

nexusPublishing {
    repositories {
        // Maven Central Portal, OSSRH-compatible staging API (legacy OSSRH was shut down in June 2025).
        // OSSRH_USERNAME / OSSRH_PASSWORD must hold a Central Portal user token.
        sonatype {
            nexusUrl.set(uri("https://ossrh-staging-api.central.sonatype.com/service/local/"))
            snapshotRepositoryUrl.set(uri("https://central.sonatype.com/repository/maven-snapshots/"))
            username.set(System.getenv("OSSRH_USERNAME") ?: "")
            password.set(System.getenv("OSSRH_PASSWORD") ?: "")
        }
    }
}

kotlin {
    androidTarget {
        publishLibraryVariants("debug", "release")
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }
    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    iosArm64()
    iosX64()
    iosSimulatorArm64()

    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    cocoapods {
        name = "BiometricSdk"
        summary = "Biometric SDK"
        homepage = "https://github.com/biometric-technologies/biometric-sdk"

        license = "{ :type => 'GPL-3.0', :text => 'GNU General Public License v3.0' }"
        source =
            "{ :git => 'https://github.com/biometric-technologies/biometric-sdk-cocoapods-release.git', :tag => '${project.version}' }"
        authors = "Slava Gornostal"

        ios.deploymentTarget = "13.0"
        framework {
            baseName = "BiometricSdk"
            isStatic = true
        }
        pod(name = "TensorFlowLiteObjC", moduleName = "TFLTensorFlowLite", version = "2.12.0")
    }

    sourceSets {
        // Opt-ins must be the same in a source set and the ones depending on it
        all {
            languageSettings.optIn("kotlin.ExperimentalUnsignedTypes")
            languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi")
            languageSettings.optIn("kotlinx.cinterop.BetaInteropApi")
        }
        commonMain {
            dependencies {
                implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.6.2")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
                implementation("io.github.aakira:napier:2.7.1")
                implementation("io.ktor:ktor-client-core:3.2.3")
            }
        }
        commonTest {
            dependencies {
                implementation(kotlin("test"))
            }
        }
        jvmTest {
            dependencies {
                // Reference implementation for the fingerprint port; tests only.
                implementation("com.machinezoo.sourceafis:sourceafis:3.18.1")
            }
        }
        jvmMain {
            dependencies {
                // TensorFlow Lite on the JVM is JavaCPP's build (bytedeco). 2.10.0-1.5.8 had no natives
                // for macOS arm64, so face detection, encoding and liveness failed on Apple Silicon;
                // bytedeco builds them since 2.19.0-1.5.12.
                val javacpp = "1.5.14"
                val tensorflowLite = "2.21.0-$javacpp"
                implementation("org.bytedeco:tensorflow-lite:$tensorflowLite")
                // Natives only for the five desktop platforms bytedeco builds TensorFlow Lite for. The
                // tensorflow-lite-platform artifact would also bring Android natives, which a JVM app
                // never loads (Android uses org.tensorflow:tensorflow-lite), and since 1.5.13
                // javacpp-platform, JavaCPP's natives for twelve platforms. JavaCPP's own natives are
                // added for the same five platforms, as bytedeco now ships them with TensorFlow Lite.
                for (platform in listOf("linux-x86_64", "linux-arm64", "macosx-x86_64", "macosx-arm64", "windows-x86_64")) {
                    implementation("org.bytedeco:tensorflow-lite:$tensorflowLite:$platform")
                    implementation("org.bytedeco:javacpp:$javacpp:$platform")
                }
                implementation("io.ktor:ktor-client-okhttp:3.2.3")
            }
        }
        androidMain {
            dependencies {
                // LiteRT is TensorFlow Lite under its new name, with the same org.tensorflow.lite classes.
                // Its native libraries are linked for 16 KB memory pages, which Google Play requires of
                // apps that target Android 15 or higher; those of TensorFlow Lite 2.12.0 are not.
                // 1.4.2 is the last 1.x release and needs minSdk 21; moving to 2.x is a step of its own
                // (new Support package names, built with a newer Kotlin than this project's).
                implementation("com.google.ai.edge.litert:litert:1.4.2")
                // The Support API without a runtime of its own (the runtime is the line above).
                // litert-support would add a second library with the namespace org.tensorflow.lite.support,
                // which Android Gradle Plugin 9 rejects in the app.
                implementation("com.google.ai.edge.litert:litert-support-api:1.4.2")
                // 16.1.5 ships 4 KB aligned native libraries; 16.1.7 is built for 16 KB pages.
                implementation("com.google.mlkit:face-detection:16.1.7")
                implementation("io.ktor:ktor-client-okhttp:3.2.3")
            }
        }
        iosMain {
            dependencies {
                implementation("io.ktor:ktor-client-darwin:3.2.3")
            }
        }
    }
}

android {
    namespace = "net.iriscan.sdk"
    sourceSets["main"].manifest.srcFile("src/androidMain/AndroidManifest.xml")
    compileSdk = 35

    defaultConfig {
        minSdk = 23
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

tasks.register("printVersion") {
    doLast {
        println("${project.version}")
    }
}

// Coverage of the JVM and Android unit tests. `./gradlew koverLog` prints line coverage per
// package; CI puts it into the job summary, and the HTML report is a CI artifact.
kover {
    reports {
        total {
            log {
                onCheck.set(false)
                groupBy.set(GroupingEntityType.PACKAGE)
                coverageUnits.set(CoverageUnit.LINE)
                aggregationForGroup.set(AggregationType.COVERED_PERCENTAGE)
                format.set("<entity>: <value>%")
            }
        }
    }
}
