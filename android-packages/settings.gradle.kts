// SPDX-License-Identifier: MIT
pluginManagement {
    includeBuild("build-logic")
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "faserf-android-packages"
include(
    ":design-tokens",
    ":network-core",
    ":ai-transport-core",
    ":compose-designsystem",
    ":media-core",
    ":hermes-domain-core",
    ":ecosystem-core",
    ":automation-core",
    ":updater-core",
    ":updater-ui",
    ":updater-shizuku",
    ":updater-root",
    ":virtual-apps-model",
    ":virtual-apps-core",
    ":settings-ui",
    ":tv-remote-core",
    ":tv-shell-core",
    ":tv-ui-core",
    ":hermes-virtual-apps",
    ":cast-core",
    ":cinema-protocol-core",
    ":plugin-core",
    ":agy-core",
    ":video-bridge-core",
    ":integration-core",
    ":integration-android-ui",
    ":privatedns-core",
    ":pixel-ai-core",
    ":universal-search-engine",
    ":universal-search-core",
    ":streaming-hub-core",
    ":messaging-hub-core",
    ":app-store-core",
    ":google-home-core",
    ":recommendation-core",
    ":wallpaper-style-core",
    ":notify-core",
    ":notify-android",
    ":app-control-core",
    ":issue-reporter-core",
    ":pwa-engine-core",
    ":wellbeing-core",
    ":shorts-core",
    ":mini-os-kernel",
    ":nexscore-core",
    ":switchcraft-core",
    ":remote-control-core",
    ":remote-settings-core",
    ":device-mesh-core",
    ":config-backup-core",
)
