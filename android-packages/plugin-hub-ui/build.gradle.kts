// SPDX-License-Identifier: MIT
import java.io.File

plugins {
    id("faserf.android.compose")
}

android {
    namespace = "de.faserf.pluginhub"
    sourceSets["main"].kotlin.srcDir(File(rootDir, "../shared/plugin-hub-ui/src/commonMain/kotlin"))
}

dependencies {
    api(project(":plugin-core"))
    api(project(":updater-core"))
    api(project(":updater-ui"))
    implementation(project(":settings-ui"))
    implementation(project(":compose-designsystem"))
    implementation(project(":design-tokens"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.lifecycle.runtime.compose)
    testImplementation(libs.junit)
}
