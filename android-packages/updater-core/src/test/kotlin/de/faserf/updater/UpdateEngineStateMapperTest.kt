// SPDX-License-Identifier: MIT
package de.faserf.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateEngineStateMapperTest {
    @Test
    fun mapsPinnedHeroAndRowsIntoCanonicalUpdateCenterState() {
        val hero = ManagedUpdateItem(
            id = BuiltInUpdateCatalog.ID_LAUNCHER,
            deviceId = "tv-1",
            deviceName = "TV",
            title = "Smart Home Launcher",
            providerId = LauncherSelfOtaProvider.PROVIDER_ID,
            categoryId = LauncherSelfOtaProvider.CATEGORY_ID,
            sourceLabel = "GitHub Releases",
            installedVersion = "1.4.0",
            latestVersion = "1.5.0",
            hasUpdate = true,
            phase = InstallPhase.DOWNLOADING,
            progressPct = 42,
            sha256 = "0123456789abcdef9999",
            assetSizeBytes = 10L * 1024L * 1024L,
            changelogMarkdown = "- Faster startup",
            metadata = mapOf(
                LauncherSelfOtaProvider.METADATA_PINNED_HERO to "true",
                LauncherSelfOtaProvider.METADATA_CHANNEL to "dev",
                LauncherSelfOtaProvider.METADATA_AUTO_POLICY to "background_download",
            ),
        )
        val pluginItem = ManagedUpdateItem(
            id = "plugin:weather",
            deviceId = "tv-1",
            deviceName = "TV",
            title = "Weather",
            providerId = PluginCatalogUpdateProvider.PROVIDER_ID,
            kind = UpdateTargetKind.LAUNCHER_PLUGINS,
            categoryId = UpdateCategoryIds.PLUGINS,
            installedVersion = "1.0.0",
            latestVersion = "1.1.0",
            hasUpdate = true,
            releaseUrl = "https://github.com/example/weather/releases",
        )
        val skippedItem = ManagedUpdateItem(
            id = "app:demo",
            deviceId = "tv-1",
            deviceName = "TV",
            title = "Demo",
            installedVersion = "1.0.0",
            latestVersion = "1.2.0",
            skippedVersion = "v1.2.0",
            hasUpdate = true,
        )

        val state = UpdateEngineStateMapper.fromManagedItems(
            items = listOf(hero, pluginItem, skippedItem),
            appTitle = "SmartHome Updates",
        )

        assertEquals("1.4.0", state.installedVersion)
        assertEquals("1.5.0", state.availableVersion)
        assertEquals(UpdateCenterPhase.DOWNLOADING, state.phase)
        assertEquals(42, state.progressPercent)
        assertEquals(UpdateChannel.DEV, state.channel)
        assertEquals(UpdateAutoPolicy.BACKGROUND_DOWNLOAD, state.settings.autoPolicy)
        assertEquals("0123456789ab", state.sha256Short)
        assertEquals("10.0 MB", state.downloadSizeLabel)
        assertEquals("- Faster startup", state.changelogMarkdown)
        assertEquals(2, state.items.size)
        assertEquals(1, state.pendingItems.size)
        assertEquals("plugin:weather", state.pendingItems.single().id)
        assertTrue(state.pendingItems.single().supportsOpenUrl)
        assertTrue(state.items.first { it.id == "app:demo" }.isSkipped)
        assertFalse(state.items.any { it.id == BuiltInUpdateCatalog.ID_LAUNCHER })
    }

    @Test
    fun mapsCheckingStateWhenNoHeroPresent() {
        val state = UpdateEngineStateMapper.toCenterState(
            items = emptyList(),
            isCheckingItems = true,
        )
        assertEquals(UpdateCenterPhase.CHECKING, state.phase)
        assertTrue(state.isCheckingItems)
    }
}
