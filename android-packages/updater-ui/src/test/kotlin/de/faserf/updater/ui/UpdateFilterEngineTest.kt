// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

import de.faserf.updater.DetectionState
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.UpdateCategoryIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateFilterEngineTest {
    @Test
    fun partitionsUndetectedToBottomHidesUpToDateHaAndDiscoversCategories() {
        val items = listOf(
            ManagedUpdateItem("a", "dev1", "Pixel", title = "Launcher", providerId = "update-source-launcher-ota", hasUpdate = true),
            ManagedUpdateItem("b", "dev1", "Pixel", title = "SmartTube", providerId = "update-source-apps", detectionState = DetectionState.NOT_DETECTED),
            ManagedUpdateItem("c", "ha", "Home Assistant", title = "HA Core", providerId = "update-source-homeassistant", categoryId = UpdateCategoryIds.HOME_ASSISTANT, hasUpdate = true),
            ManagedUpdateItem("d", "ha", "Home Assistant", title = "Sensor X", providerId = "update-source-homeassistant", categoryId = UpdateCategoryIds.HOME_ASSISTANT, hasUpdate = false),
            ManagedUpdateItem("e", "dev1", "Pixel", title = "Custom Item", providerId = "my-custom", categoryId = "my_custom_cat", categoryLabel = "My Custom", hasUpdate = true),
        )
        val res = UpdateFilterEngine.filterAndPartition(
            items = items,
            localDeviceId = "dev1",
            filter = UpdateFilterState(selectedDeviceId = UpdateFilterState.DEVICE_ALL),
        )
        assertEquals(3, res.active.size)
        assertEquals(1, res.undetected.size)
        assertEquals("SmartTube", res.undetected.first().title)
        assertEquals(1, res.hiddenHaUpToDateCount)
        assertEquals(3, res.availableCount)
        assertTrue(res.categories.any { it.id == "my_custom_cat" && it.label == "My Custom" })
        assertTrue(res.providers.any { it.first == "update-source-homeassistant" })

        val byProvider = UpdateFilterEngine.filterAndPartition(
            items = items,
            localDeviceId = "dev1",
            filter = UpdateFilterState(selectedDeviceId = UpdateFilterState.DEVICE_ALL, selectedProviderId = "my-custom"),
        )
        assertEquals(1, byProvider.active.size)
        assertEquals("Custom Item", byProvider.active.first().title)

        val expanded = UpdateFilterEngine.filterAndPartition(
            items = items,
            localDeviceId = "dev1",
            filter = UpdateFilterState(selectedDeviceId = UpdateFilterState.DEVICE_ALL, showAllHaUpToDate = true),
        )
        assertEquals(4, expanded.active.size)
    }
}
