// SPDX-License-Identifier: MIT
plugins {
    id("faserf.android.library")
}

android {
    namespace = "de.faserf.automation"
}

dependencies {
    api(project(":ecosystem-core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.org.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
