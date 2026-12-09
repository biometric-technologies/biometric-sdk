import java.util.*

plugins {
    `maven-publish`
    signing
}

// Stub secrets to let the project sync and build without the publication values set up
ext["sign"] = System.getenv("SIGN_JAR_AND_AAR")?.toBoolean() ?: false
ext["signing.keyId"] = null
ext["signing.password"] = null
ext["signing.secretKeyRingFile"] = null
ext["ossrhUsername"] = null
ext["ossrhPassword"] = null

// Grabbing secrets from local.properties file or from environment variables, which could be used on CI
val secretPropsFile = project.rootProject.file("local.properties")
if (secretPropsFile.exists()) {
    secretPropsFile.reader().use {
        Properties().apply {
            load(it)
        }
    }.onEach { (name, value) ->
        ext[name.toString()] = value
    }
} else {
    ext["signing.keyId"] = System.getenv("SIGNING_KEY_ID")
    ext["signing.password"] = System.getenv("SIGNING_PASSWORD")
    ext["signing.secretKeyRingFile"] = System.getenv("SIGNING_SECRET_KEY_RING_FILE")
    ext["ossrhUsername"] = System.getenv("OSSRH_USERNAME")
    ext["ossrhPassword"] = System.getenv("OSSRH_PASSWORD")
}

val javadocJar by tasks.registering(Jar::class) {
    archiveClassifier.set("javadoc")
}

fun getExtraString(name: String) = ext[name]?.toString()

publishing {

    // Configure all publications
    publications.withType<MavenPublication> {

        // Stub javadoc.jar artifact
        artifact(javadocJar.get())

        // Provide artifacts information requited by Maven Central
        pom {
            name.set("Biometric SDK library")
            description.set("Biometric SDK Kotlin Multiplatform library (android + ios)")
            url.set("https://github.com/biometric-technologies/biometric-sdk")

            licenses {
                license {
                    name.set("GPL-3.0")
                    url.set("https://github.com/biometric-technologies/biometric-sdk/blob/master/LICENSE.md")
                }
            }
            developers {
                developer {
                    id.set("sgornostal")
                    name.set("Slava Gornostal")
                    email.set("info@iriscan.com")
                }
            }
            scm {
                url.set("https://github.com/biometric-technologies/biometric-sdk.git")
            }

        }
    }
}

// Signing artifacts. Signing.* extra properties values will be used

signing {
    sign(publishing.publications)
}

tasks.withType<Sign>().configureEach {
    onlyIf {
        ext["sign"] as Boolean
    }
}

// Every publication carries the same javadoc JAR, so every Sign task writes the same
// javadoc.jar.asc. Gradle 8 refuses to run a publish task that reads that file before all
// Sign tasks have run: make every publish task wait for all of them.
tasks.withType<AbstractPublishToMaven>().configureEach {
    dependsOn(tasks.withType<Sign>())
}
