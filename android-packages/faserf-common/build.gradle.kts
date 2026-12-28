// SPDX-License-Identifier: MIT
plugins {
    id("faserf.android.library")
}

android {
    namespace = "de.faserf.common"
}

dependencies {
    api(project(":cast-core"))
    api(project(":tv-shell-core"))
    api(project(":cinema-protocol-core"))
    api(project(":design-tokens"))
    api(project(":compose-designsystem"))
    api(project(":ecosystem-core"))
    api(project(":recommendation-core"))
    api(project(":wallpaper-style-core"))
    api(project(":notify-core"))
    api(project(":plugin-core"))
    implementation(project(":ai-transport-core"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.unit)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.paho.mqtt)
    implementation(libs.org.json)
    implementation(libs.androidx.security.crypto)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
