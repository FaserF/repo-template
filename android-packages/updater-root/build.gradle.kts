// SPDX-License-Identifier: MIT
plugins {
    id("faserf.android.library")
}

android {
    namespace = "de.faserf.updater.root"
}

dependencies {
    api(project(":updater-core"))
}
