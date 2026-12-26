// SPDX-License-Identifier: MIT
import java.io.File

plugins {
    id("org.jetbrains.kotlin.jvm")
    `maven-publish`
}

val repoVersion: String = File(rootDir, "../VERSION")
    .takeIf { it.exists() }
    ?.readText()
    ?.trim()
    .orEmpty()
    .ifEmpty { "10.1.0" }

group = "de.faserf"
version = repoVersion

kotlin {
    jvmToolchain(25)
}

java {
    withSourcesJar()
}

dependencies {
    api("de.faserf:app-control-core:$repoVersion")
    api("de.faserf:notify-core:$repoVersion")
    api("de.faserf:switchcraft-core:$repoVersion")
    api("org.json:json:20240303")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}

tasks.withType<Test>().configureEach {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

publishing {
    publications {
        create<MavenPublication>("release") {
            from(components["java"])
            groupId = "de.faserf"
            artifactId = "desktop-windows-core"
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
