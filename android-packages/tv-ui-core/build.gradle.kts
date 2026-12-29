// SPDX-License-Identifier: MIT
plugins {
    id("faserf.android.compose")
}

android {
    namespace = "de.faserf.tvui"
    sourceSets["main"].kotlin.srcDir("../../shared/tv-ui-core/src/commonMain/kotlin")
}

dependencies {
    api(project(":design-tokens"))
    api(project(":wallpaper-style-core"))
    api(project(":tv-shell-core"))
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.material3)
    api(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.unit)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.runtime)
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
