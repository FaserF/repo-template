// SPDX-License-Identifier: MIT
import java.io.File

plugins {
    id("org.jetbrains.kotlin.jvm")
    `maven-publish`
}

val repoVersion: String = File(rootDir, "../VERSION")
    .takeIf { it.exists() }
    ?.readText(Charsets.UTF_8)
    ?.trim()
    .orEmpty()
    .ifEmpty { "11.1.0" }

group = "de.faserf"
version = repoVersion

kotlin {
    jvmToolchain(25)
}

java {
    withSourcesJar()
}

dependencies {
    api("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}

publishing {
    publications {
        create<MavenPublication>("release") {
            from(components["java"])
            groupId = "de.faserf"
            artifactId = "desktop-remote-agent"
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
