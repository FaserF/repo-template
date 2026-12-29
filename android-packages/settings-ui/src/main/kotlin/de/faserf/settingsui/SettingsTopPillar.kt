// SPDX-License-Identifier: MIT
package de.faserf.settingsui

/**
 * Canonical 5-pillar top-level settings hierarchy synchronized with
 * `shared/settings-spec/settings-top-menu-spec.json`.
 */
enum class SettingsTopPillarId(
    val wireId: String,
    val defaultSectionId: String,
    val order: Int,
) {
    OS_SETTINGS("os_settings", "os_settings", 0),
    LAUNCHER_SETTINGS("launcher_settings", "launcher_settings", 1),
    IN_APP_SETTINGS("in_app_settings", "in_app_settings", 2),
    UPDATES("updates", "updates", 3),
    ABOUT("about", "about", 4),
    GENERAL("general", "general", 1),
    APPEARANCE("appearance", "appearance", 2),
    CONNECTIONS("connections", "connections", 3),
    PLUGINS_UPDATES("plugins_updates", "plugins_updates", 4),
    ADVANCED("advanced", "advanced", 5),
}

enum class SettingsPlatform(val wireId: String) {
    ANDROID_TV("android_tv"),
    ANDROID_PHONE("android_phone"),
    WINDOWS_DESKTOP("windows_desktop"),
    WEB_PWA("web_pwa"),
}

data class SettingsTopPillarSpec(
    val id: SettingsTopPillarId,
    val label: String,
    val iconKey: String,
    val sectionId: String = id.defaultSectionId,
    val moduleIds: List<String> = emptyList(),
    val defaultHiddenInLauncher: Boolean = false,
)

/**
 * Focused App About payload displaying only this app's version, release metadata,
 * installed-version changelog, repo/docs links, and open-source credits.
 */
data class SettingsAboutInfo(
    val appName: String,
    val versionName: String,
    val releaseDate: String? = null,
    val buildChannel: String = "stable",
    val commitShort: String? = null,
    val installedChangelogMarkdown: String = "",
    val repoUrl: String? = null,
    val docsUrl: String? = null,
    val creditsLabel: String = "Open-Source Credits",
    val onOpenRepo: (() -> Unit)? = null,
    val onOpenDocs: (() -> Unit)? = null,
    val onOpenCredits: (() -> Unit)? = null,
)

object SettingsTopPillars {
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

    fun canonicalFor(platform: SettingsPlatform): List<SettingsTopPillarSpec> = buildList {
        when (platform) {
            SettingsPlatform.ANDROID_TV, SettingsPlatform.ANDROID_PHONE -> add(
                SettingsTopPillarSpec(
                    id = SettingsTopPillarId.OS_SETTINGS,
                    label = "Android Settings",
                    iconKey = "android_settings",
                ),
            )
            SettingsPlatform.WINDOWS_DESKTOP -> add(
                SettingsTopPillarSpec(
                    id = SettingsTopPillarId.OS_SETTINGS,
                    label = "Windows Settings",
                    iconKey = "android_settings",
                ),
            )
            SettingsPlatform.WEB_PWA -> Unit // Web/PWA omits OS settings pillar
        }
        add(
            SettingsTopPillarSpec(
                id = SettingsTopPillarId.LAUNCHER_SETTINGS,
                label = "Launcher Settings",
                iconKey = "launcher",
            ),
        )
        add(
            SettingsTopPillarSpec(
                id = SettingsTopPillarId.IN_APP_SETTINGS,
                label = "In-App Settings",
                iconKey = "apps",
                moduleIds = inAppModuleIds,
            ),
        )
        add(
            SettingsTopPillarSpec(
                id = SettingsTopPillarId.UPDATES,
                label = "Updates",
                iconKey = "updates",
                defaultHiddenInLauncher = true,
            ),
        )
        add(
            SettingsTopPillarSpec(
                id = SettingsTopPillarId.ABOUT,
                label = "About",
                iconKey = "about",
            ),
        )
    }

    /** Universal 5-group settings layout (+ optional OS Settings shortcut). */
    fun unifiedFor(platform: SettingsPlatform): List<SettingsTopPillarSpec> = buildList {
        when (platform) {
            SettingsPlatform.ANDROID_TV, SettingsPlatform.ANDROID_PHONE -> add(
                SettingsTopPillarSpec(
                    id = SettingsTopPillarId.OS_SETTINGS,
                    label = "System Settings",
                    iconKey = "android_settings",
                ),
            )
            SettingsPlatform.WINDOWS_DESKTOP -> add(
                SettingsTopPillarSpec(
                    id = SettingsTopPillarId.OS_SETTINGS,
                    label = "System Settings",
                    iconKey = "android_settings",
                ),
            )
            SettingsPlatform.WEB_PWA -> Unit
        }
        add(SettingsTopPillarSpec(id = SettingsTopPillarId.GENERAL, label = "General", iconKey = "general"))
        add(SettingsTopPillarSpec(id = SettingsTopPillarId.APPEARANCE, label = "Appearance", iconKey = "appearance"))
        add(
            SettingsTopPillarSpec(
                id = SettingsTopPillarId.CONNECTIONS,
                label = "Connections",
                iconKey = "connections",
                moduleIds = inAppModuleIds,
            ),
        )
        add(
            SettingsTopPillarSpec(
                id = SettingsTopPillarId.PLUGINS_UPDATES,
                label = "Plugins & Updates",
                iconKey = "plugins_updates",
            ),
        )
        add(SettingsTopPillarSpec(id = SettingsTopPillarId.ADVANCED, label = "Advanced", iconKey = "advanced"))
    }

    /** Maps canonical and legacy section IDs into their corresponding unified 5-group pillar. */
    fun classifyUnifiedGroup(sectionId: String): SettingsTopPillarId? = when (sectionId.lowercase()) {
        "os_settings", "android_os_settings", "windows_os_settings", "os" ->
            SettingsTopPillarId.OS_SETTINGS
        "general", "launcher_settings", "launcher" ->
            SettingsTopPillarId.GENERAL
        "appearance", "in_app_settings", "theme", "look" ->
            SettingsTopPillarId.APPEARANCE
        "connections", "tv_remote", "media_hub", "hermes_virtual_apps", "apps" ->
            SettingsTopPillarId.CONNECTIONS
        "plugins", "updates", "store_plugins", "plugins_extensions", "plugins_updates" ->
            SettingsTopPillarId.PLUGINS_UPDATES
        "advanced", "updates_about", "about", "diagnostics" ->
            SettingsTopPillarId.ADVANCED
        else -> null
    }

    /** Maps canonical and legacy section IDs into their corresponding top-level pillar. */
    fun classifySectionId(sectionId: String): SettingsTopPillarId? = when (sectionId.lowercase()) {
        "os_settings", "android_os_settings", "windows_os_settings", "os" ->
            SettingsTopPillarId.OS_SETTINGS
        "general" ->
            SettingsTopPillarId.GENERAL
        "appearance" ->
            SettingsTopPillarId.APPEARANCE
        "connections" ->
            SettingsTopPillarId.CONNECTIONS
        "plugins_updates", "plugins", "store_plugins" ->
            SettingsTopPillarId.PLUGINS_UPDATES
        "advanced" ->
            SettingsTopPillarId.ADVANCED
        "launcher_settings", "launcher" ->
            SettingsTopPillarId.LAUNCHER_SETTINGS
        "in_app_settings", "tv_remote", "media_hub", "hermes_virtual_apps", "apps", "plugins_extensions" ->
            SettingsTopPillarId.IN_APP_SETTINGS
        "updates", "updates_about" ->
            SettingsTopPillarId.UPDATES
        "about" ->
            SettingsTopPillarId.ABOUT
        else -> null
    }
}
