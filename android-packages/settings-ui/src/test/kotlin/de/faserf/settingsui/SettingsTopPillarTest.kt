// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTopPillarTest {
    @Test
    fun canonicalPillarsMatchAllFourPlatforms() {
        val tv = SettingsTopPillars.canonicalFor(SettingsPlatform.ANDROID_TV)
        assertEquals(5, tv.size)
        assertEquals("Android Settings", tv[0].label)
        assertEquals(SettingsTopPillarId.UPDATES, tv[3].id)
        assertTrue(tv[3].defaultHiddenInLauncher)
        assertEquals(SettingsTopPillarId.ABOUT, tv[4].id)

        val phone = SettingsTopPillars.canonicalFor(SettingsPlatform.ANDROID_PHONE)
        assertEquals(5, phone.size)
        assertEquals("Android Settings", phone[0].label)
        assertEquals(phone.map { it.id }, tv.map { it.id })

        val win = SettingsTopPillars.canonicalFor(SettingsPlatform.WINDOWS_DESKTOP)
        assertEquals(5, win.size)
        assertEquals("Windows Settings", win[0].label)

        val web = SettingsTopPillars.canonicalFor(SettingsPlatform.WEB_PWA)
        assertEquals(4, web.size)
        assertFalse(web.any { it.id == SettingsTopPillarId.OS_SETTINGS })
        assertEquals(
            listOf(
                SettingsTopPillarId.LAUNCHER_SETTINGS,
                SettingsTopPillarId.IN_APP_SETTINGS,
                SettingsTopPillarId.UPDATES,
                SettingsTopPillarId.ABOUT,
            ),
            web.map { it.id },
        )
    }

    @Test
    fun inAppModulesMatchSpecOrder() {
        assertEquals(
            listOf(
                "media_cinema",
                "music_player",
                "video_hub",
                "streaming_hub",
                "hermes_agents",
                "remote_cast_handoff",
                "automations_messaging",
                "plugins_extensions",
            ),
            SettingsTopPillars.inAppModuleIds,
        )
    }

    @Test
    fun orderedForTvEnforcesFivePillarOrderAndMapsLegacyIds() {
        val schema = SettingsSchema(
            sections = listOf(
                SettingsSection(id = SettingsSchema.SECTION_ABOUT, title = "About", groups = emptyList()),
                SettingsSection(id = SettingsSchema.SECTION_UPDATES, title = "Updates", groups = emptyList()),
                SettingsSection(id = SettingsSchema.SECTION_MEDIA_HUB, title = "Media", groups = emptyList()),
                SettingsSection(id = SettingsSchema.SECTION_TV_REMOTE, title = "Remote", groups = emptyList()),
                SettingsSection(id = SettingsSchema.SECTION_LAUNCHER_SETTINGS, title = "Launcher", groups = emptyList()),
                SettingsSection(id = SettingsSchema.SECTION_ANDROID_OS, title = "Android", groups = emptyList()),
                SettingsSection(
                    id = SettingsSchema.SECTION_HERMES_VIRTUAL_APPS,
                    title = "Hermes",
                    groups = emptyList(),
                    available = false,
                ),
            ),
        )
        assertEquals(
            listOf(
                SettingsSchema.SECTION_ANDROID_OS,
                SettingsSchema.SECTION_LAUNCHER_SETTINGS,
                SettingsSchema.SECTION_TV_REMOTE,
                SettingsSchema.SECTION_MEDIA_HUB,
                SettingsSchema.SECTION_UPDATES,
                SettingsSchema.SECTION_ABOUT,
                SettingsSchema.SECTION_HERMES_VIRTUAL_APPS,
            ),
            schema.orderedForTv().map { it.id },
        )
    }

    @Test
    fun aboutInfoHoldsFocusedAppMetadata() {
        val info = SettingsAboutInfo(
            appName = "SmartHome Launcher",
            versionName = "1.2.3",
            releaseDate = "2026-12-25",
            buildChannel = "stable",
            commitShort = "abc1234",
            installedChangelogMarkdown = "- Added calming soundscapes",
            repoUrl = "https://github.com/FaserF/repo-template",
            docsUrl = "https://github.com/FaserF/repo-template#readme",
        )
        assertEquals("SmartHome Launcher", info.appName)
        assertEquals("1.2.3", info.versionName)
        assertEquals("2026-12-25", info.releaseDate)
    }

    @Test
    fun unifiedFiveGroupLayoutCoversAllPlatformsAndLegacyIds() {
        val web = SettingsTopPillars.unifiedFor(SettingsPlatform.WEB_PWA)
        assertEquals(
            listOf(
                SettingsTopPillarId.GENERAL,
                SettingsTopPillarId.APPEARANCE,
                SettingsTopPillarId.CONNECTIONS,
                SettingsTopPillarId.PLUGINS_UPDATES,
                SettingsTopPillarId.ADVANCED,
            ),
            web.map { it.id },
        )
        val tv = SettingsTopPillars.unifiedFor(SettingsPlatform.ANDROID_TV)
        assertEquals(6, tv.size)
        assertEquals("System Settings", tv[0].label)
        assertEquals(SettingsTopPillarId.GENERAL, SettingsTopPillars.classifyUnifiedGroup("launcher_settings"))
        assertEquals(SettingsTopPillarId.APPEARANCE, SettingsTopPillars.classifyUnifiedGroup("in_app_settings"))
        assertEquals(SettingsTopPillarId.PLUGINS_UPDATES, SettingsTopPillars.classifyUnifiedGroup("updates"))
        assertEquals(SettingsTopPillarId.PLUGINS_UPDATES, SettingsTopPillars.classifyUnifiedGroup("plugins"))
        assertEquals(SettingsTopPillarId.PLUGINS_UPDATES, SettingsTopPillars.classifyUnifiedGroup("store_plugins"))
        assertEquals(SettingsTopPillarId.PLUGINS_UPDATES, SettingsTopPillars.classifyUnifiedGroup("plugins_extensions"))
        assertEquals(SettingsTopPillarId.ADVANCED, SettingsTopPillars.classifyUnifiedGroup("about"))
        assertEquals(SettingsTopPillarId.CONNECTIONS, SettingsTopPillars.classifyUnifiedGroup("media_hub"))
    }
}
