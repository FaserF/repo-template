// SPDX-License-Identifier: MIT
plugins {
    id("faserf.android.library")
}

android {
    namespace = "de.faserf.privatedns"
}

dependencies {
    api(project(":ecosystem-core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.org.json)
    compileOnly(libs.shizuku.api)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
