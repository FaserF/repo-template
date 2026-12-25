// SPDX-License-Identifier: MIT
plugins {
    id("faserf.jvm.library")
}

dependencies {
    api(project(":ai-transport-core"))
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
}
