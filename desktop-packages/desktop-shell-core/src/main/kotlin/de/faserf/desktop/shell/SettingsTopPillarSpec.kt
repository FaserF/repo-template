// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

/**
 * Canonical 5-pillar top-level settings specification for Desktop (Windows / JVM),
 * aligned with `shared/settings-spec/settings-top-menu-spec.json`.
 */
enum class DesktopSettingsPillarId(val wireId: String, val order: Int) {
    OS_SETTINGS("os_settings", 0),
    LAUNCHER_SETTINGS("launcher_settings", 1),
    IN_APP_SETTINGS("in_app_settings", 2),
    UPDATES("updates", 3),
    ABOUT("about", 4),
}

data class DesktopSettingsPillar(
    val id: DesktopSettingsPillarId,
    val label: String,
    val iconKey: String,
    val moduleIds: List<String> = emptyList(),
    val defaultHiddenInLauncher: Boolean = false,
)

data class DesktopAboutInfo(
    val appName: String,
    val versionName: String,
    val releaseDate: String? = null,
    val buildChannel: String = "stable",
    val commitShort: String? = null,
    val installedChangelogMarkdown: String = "",
    val repoUrl: String? = null,
    val docsUrl: String? = null,
)

object SettingsTopPillarSpec {
    val inAppModuleIds: List<String> = listOf(
        "media_cinema",
        "music_player",
        "video_hub",
        "streaming_hub",
        "hermes_agents",
        "remote_cast_handoff",
        "automations_messaging",
        "plugins_extensions",
    )

    /** Five canonical Desktop settings pillars with `"Windows Settings"` as pillar #1. */
    val desktopPillars: List<DesktopSettingsPillar> = listOf(
        DesktopSettingsPillar(
            id = DesktopSettingsPillarId.OS_SETTINGS,
            label = "Windows Settings",
            iconKey = "android_settings",
        ),
        DesktopSettingsPillar(
            id = DesktopSettingsPillarId.LAUNCHER_SETTINGS,
            label = "Launcher Settings",
            iconKey = "launcher",
        ),
        DesktopSettingsPillar(
            id = DesktopSettingsPillarId.IN_APP_SETTINGS,
            label = "In-App Settings",
            iconKey = "apps",
            moduleIds = inAppModuleIds,
        ),
        DesktopSettingsPillar(
            id = DesktopSettingsPillarId.UPDATES,
            label = "Updates",
            iconKey = "updates",
            defaultHiddenInLauncher = true,
        ),
        DesktopSettingsPillar(
            id = DesktopSettingsPillarId.ABOUT,
            label = "About",
            iconKey = "about",
        ),
    )
}
