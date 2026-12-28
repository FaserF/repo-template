// SPDX-License-Identifier: MIT
plugins {
    id("faserf.android.compose")
}

android {
    namespace = "de.faserf.widgetui"
}

dependencies {
    api(project(":design-tokens"))
    api(project(":faserf-common"))
    api(project(":compose-designsystem"))
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.material3)
    api(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.unit)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.runtime)
    implementation(libs.haze)
    implementation(libs.haze.blur)
    implementation(libs.androidx.core.ktx)
    testImplementation(libs.junit)
}
