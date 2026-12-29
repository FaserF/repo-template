pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "faserf-desktop-packages"
include(":desktop-shell-core", ":desktop-windows-core", ":desktop-linux-core", ":desktop-remote-agent", ":desktop-updater-core", ":tv-ui-core")

includeBuild("../android-packages") {
    dependencySubstitution {
        substitute(module("de.faserf:app-control-core")).using(project(":app-control-core"))
        substitute(module("de.faserf:design-tokens")).using(project(":design-tokens"))
        substitute(module("de.faserf:notify-core")).using(project(":notify-core"))
        substitute(module("de.faserf:remote-settings-core")).using(project(":remote-settings-core"))
        substitute(module("de.faserf:device-mesh-core")).using(project(":device-mesh-core"))
        substitute(module("de.faserf:config-backup-core")).using(project(":config-backup-core"))
        substitute(module("de.faserf:switchcraft-core")).using(project(":switchcraft-core"))
        substitute(module("de.faserf:tv-shell-core")).using(project(":tv-shell-core"))
        substitute(module("de.faserf:wallpaper-style-core")).using(project(":wallpaper-style-core"))
        substitute(module("de.faserf:plugin-core")).using(project(":plugin-core"))
        substitute(module("de.faserf:settings-ui")).using(project(":settings-ui"))
        substitute(module("de.faserf:updater-core")).using(project(":updater-core"))
        substitute(module("de.faserf:plugin-hub-ui")).using(project(":plugin-hub-ui"))
    }
}
