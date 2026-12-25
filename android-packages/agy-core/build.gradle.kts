// SPDX-License-Identifier: MIT
import java.io.File
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    `maven-publish`
}

val repoVersion: String = File(rootDir, "../VERSION")
    .takeIf { it.exists() }
    ?.readText()
    ?.trim()
    .orEmpty()
    .ifEmpty { "9.1.0" }

group = "de.faserf"
version = repoVersion

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    withSourcesJar()
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    api("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}

tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showCauses = true
        showStackTraces = true
    }
}

// Aliases so android-packages CI (`testDebugUnitTest assembleRelease`) covers this JVM module seamlessly.
tasks.register("testDebugUnitTest") {
    dependsOn(tasks.named("test"))
}

tasks.register("assembleRelease") {
    dependsOn(tasks.named("assemble"))
}

publishing {
    publications {
        create<MavenPublication>("release") {
            from(components["java"])
            groupId = "de.faserf"
            artifactId = "agy-core"
            version = repoVersion
        }
    }
    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/FaserF/repo-template")
            credentials {
                username = providers.gradleProperty("gpr.user")
                    .orElse(providers.environmentVariable("GITHUB_ACTOR"))
                    .getOrElse("")
                password = providers.gradleProperty("gpr.key")
                    .orElse(providers.environmentVariable("GITHUB_TOKEN"))
                    .getOrElse("")
            }
        }
    }
}
