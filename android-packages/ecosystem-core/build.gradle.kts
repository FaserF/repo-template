// SPDX-License-Identifier: MIT
plugins {
    id("faserf.android.library")
}

android {
    namespace = "de.faserf.ecosystem"
}

dependencies {
    api(project(":network-core"))
    api(project(":hermes-domain-core"))
    api(project(":automation-core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.security.crypto)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.org.json)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
}
