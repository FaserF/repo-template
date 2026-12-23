pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "faserf-android-packages"
include(
    ":compose-designsystem",
    ":media-core",
    ":ecosystem-core",
    ":updater-core",
    ":updater-ui",
    ":updater-shizuku",
    ":updater-root",
)
