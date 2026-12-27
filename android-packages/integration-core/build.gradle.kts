// SPDX-License-Identifier: MIT
plugins {
    id("faserf.jvm.library")
}

dependencies {
    api(project(":hermes-domain-core"))
    api(project(":network-core"))
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.org.json)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
}
