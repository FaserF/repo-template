// SPDX-License-Identifier: MIT
import java.io.File

plugins {
    id("faserf.android.library")
}

android {
    namespace = "de.faserf.updater"
    sourceSets {
        getByName("main").kotlin.srcDir(File(rootDir, "../shared/updater-core/src/commonMain/kotlin"))
        getByName("test").resources.srcDir(File(rootDir, "../shared/ecosystem/update-conformance"))
    }
}

dependencies {
    api(project(":notify-android"))
    api(project(":plugin-core"))
    implementation(project(":network-core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.org.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
