// SPDX-License-Identifier: MIT
import java.io.File

plugins {
    id("faserf.android.compose")
}

android {
    namespace = "de.faserf.updater.ui"
    sourceSets["main"].kotlin.srcDir(File(rootDir, "../shared/updater-ui/src/commonMain/kotlin"))
}

dependencies {
    api(project(":updater-core"))
    api(project(":automation-core"))
    implementation(project(":settings-ui"))
    implementation(project(":compose-designsystem"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.markdown.renderer.m3)
    testImplementation(libs.junit)
}
