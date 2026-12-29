// SPDX-License-Identifier: MIT
package de.faserf.pluginhub

import de.faserf.updater.UpdateCenterPhase
import de.faserf.updater.UpdateCenterState
import de.faserf.updater.UpdateRowItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PluginHubModelsTest {
    @Test
    fun `fromWire parses canonical tab ids case insensitively`() {
        assertEquals(PluginHubTab.UPDATES, PluginHubTab.fromWire("updates"))
        assertEquals(PluginHubTab.INSTALLED, PluginHubTab.fromWire(" INSTALLED "))
        assertEquals(PluginHubTab.MARKETPLACE, PluginHubTab.fromWire("MarketPlace"))
        assertNull(PluginHubTab.fromWire("unknown"))
        assertNull(PluginHubTab.fromWire(null))
    }

    @Test
    fun `pendingUpdateCount sums hero, rows, and deduplicates plugin updates`() {
        val state = PluginHubUiState(
            updateCenterState = UpdateCenterState(
                phase = UpdateCenterPhase.AVAILABLE,
                items = listOf(
                    UpdateRowItem(id = "app:one", title = "App One", hasUpdate = true),
                    UpdateRowItem(id = "plugin:jellyfin", title = "Jellyfin", hasUpdate = true),
                    UpdateRowItem(id = "app:current", title = "Current App", hasUpdate = false),
                ),
            ),
            installedPlugins = listOf(
                PluginHubPluginEntry(slug = "jellyfin", name = "Jellyfin", description = "", version = "1.0", hasUpdate = true, latestVersion = "1.1"),
                PluginHubPluginEntry(slug = "weather", name = "Weather", description = "", version = "1.0", hasUpdate = true, latestVersion = "2.0"),
                PluginHubPluginEntry(slug = "clock", name = "Clock", description = "", version = "1.0", hasUpdate = false),
            ),
        )
        // 1 hero + 2 pending rows + 1 non-duplicated plugin update (weather)
        assertEquals(4, state.pendingUpdateCount)
    }

    @Test
    fun `filterPlugins filters by category and case insensitive query`() {
        val entries = listOf(
            PluginHubPluginEntry(slug = "ha", name = "Home Assistant", description = "Smart home", version = "1.0", category = "smart_home", author = "FaserF"),
            PluginHubPluginEntry(slug = "jf", name = "Jellyfin", description = "Media server", version = "1.0", category = "media", author = "Community"),
            PluginHubPluginEntry(slug = "music", name = "Music Flow", description = "Audio hub", version = "1.0", category = "media", author = "FaserF"),
        )
        assertEquals(listOf("media", "smart_home"), PluginHubFilters.categoriesOf(entries))
        assertEquals(listOf("jf"), PluginHubFilters.filterPlugins(entries, "jelly", "media").map { it.slug })
        assertEquals(listOf("ha", "music"), PluginHubFilters.filterPlugins(entries, "faserf", "all").map { it.slug })
        assertEquals("Smart Home", PluginHubFilters.categoryLabel("smart_home"))
    }

    @Test
    fun `filterUpdateRows matches category and text fields`() {
        val rows = listOf(
            UpdateRowItem(id = "1", title = "Jellyfin", categoryId = "media", sourceLabel = "GitHub"),
            UpdateRowItem(id = "2", title = "Home Assistant", categoryId = "ha", deviceLabel = "Living Room"),
        )
        assertEquals(listOf("1"), PluginHubFilters.filterUpdateRows(rows, "github", "all").map { it.id })
        assertEquals(listOf("2"), PluginHubFilters.filterUpdateRows(rows, "", "ha").map { it.id })
    }
}
