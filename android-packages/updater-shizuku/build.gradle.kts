// SPDX-License-Identifier: MIT
plugins {
    id("faserf.android.library")
}

android {
    namespace = "de.faserf.updater.shizuku"
}

dependencies {
    api(project(":updater-core"))
    api(libs.shizuku.api)
    implementation(libs.shizuku.provider)
}
