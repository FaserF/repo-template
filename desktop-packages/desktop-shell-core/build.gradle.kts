// SPDX-License-Identifier: MIT
import java.io.File

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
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
    api("de.faserf:design-tokens:$repoVersion")
    api("de.faserf:remote-settings-core:$repoVersion")
    api("de.faserf:device-mesh-core:$repoVersion")
    api("org.jetbrains.compose.runtime:runtime:1.13.0")
    api("org.jetbrains.compose.foundation:foundation:1.13.0")
    api("org.jetbrains.compose.ui:ui:1.13.0")
    api("org.jetbrains.compose.material3:material3:1.13.0")
    api("org.jetbrains.compose.material:material-icons-extended:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")

    testImplementation("junit:junit:4.13.2")
}

tasks.withType<Test>().configureEach {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

publishing {
    publications {
        create<MavenPublication>("release") {
            from(components["java"])
            groupId = "de.faserf"
            artifactId = "desktop-shell-core"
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
