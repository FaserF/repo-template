// SPDX-License-Identifier: MIT
plugins {
    id("faserf.jvm.library")
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
