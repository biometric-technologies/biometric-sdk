import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Server-side verification of the SDK's liveness results. A plain JVM library with no runtime dependency
// besides the Kotlin standard library, built separately from the multiplatform SDK.
plugins {
    kotlin("jvm") version "2.3.0"
    `java-library`
}

group = "net.iriscan"
version = "0.1.0"

repositories {
    mavenCentral()
}

kotlin {
    explicitApi()
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

dependencies {
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}
