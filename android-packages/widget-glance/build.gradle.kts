// SPDX-License-Identifier: MIT
plugins {
    id("faserf.android.compose")
}

android {
    namespace = "de.faserf.widgetglance"
}

dependencies {
    api(project(":design-tokens"))
    api(project(":faserf-common"))
    api(libs.androidx.glance.appwidget)
    api(libs.androidx.glance.material3)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.core.ktx)
    testImplementation(libs.junit)
}
