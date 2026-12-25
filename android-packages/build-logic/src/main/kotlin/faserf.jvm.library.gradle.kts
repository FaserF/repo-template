// SPDX-License-Identifier: MIT
import org.gradle.api.JavaVersion
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("faserf.maven.publish")
}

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

tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = TestExceptionFormat.FULL
        showCauses = true
        showStackTraces = true
    }
}

// Aliases so android-packages CI (`testDebugUnitTest assembleRelease`) covers JVM modules seamlessly.
tasks.register("testDebugUnitTest") {
    dependsOn(tasks.named("test"))
}

tasks.register("assembleRelease") {
    dependsOn(tasks.named("assemble"))
}
