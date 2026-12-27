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
    .ifEmpty { "12.0.4" }

group = "de.faserf"
version = repoVersion

kotlin {
    jvmToolchain(25)
}

java {
    withSourcesJar()
}

sourceSets["main"].kotlin.srcDir("../../shared/tv-ui-core/src/commonMain/kotlin")

dependencies {
    api("de.faserf:design-tokens:$repoVersion")
    api("de.faserf:wallpaper-style-core:$repoVersion")
    api("de.faserf:tv-shell-core:$repoVersion")
    api("org.jetbrains.compose.runtime:runtime:1.13.0")
    api("org.jetbrains.compose.foundation:foundation:1.13.0")
    api("org.jetbrains.compose.ui:ui:1.13.0")
    api("org.jetbrains.compose.material3:material3:1.13.0")
    api("org.jetbrains.compose.material:material-icons-extended:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    testImplementation("junit:junit:4.13.2")
}

publishing {
    publications {
        create<MavenPublication>("release") {
            from(components["java"])
            groupId = "de.faserf"
            artifactId = "tv-ui-core-desktop"
            version = repoVersion
        }
    }
}
