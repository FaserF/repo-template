// SPDX-License-Identifier: MIT
plugins {
    id("faserf.jvm.library")
}

dependencies {
    api(project(":ai-transport-core"))
    implementation(libs.rhino)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
}
