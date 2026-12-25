// SPDX-License-Identifier: MIT
plugins {
    id("faserf.jvm.library")
}

dependencies {
    api(project(":network-core"))
    implementation(project(":ai-transport-core"))
    implementation(libs.org.json)
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
}
