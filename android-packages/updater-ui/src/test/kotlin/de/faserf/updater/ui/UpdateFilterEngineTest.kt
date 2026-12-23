// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

import de.faserf.updater.DetectionState
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.UpdateCategory
import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateFilterEngineTest {
    @Test
    fun partitionsUndetectedToBottomAndHidesUpToDateHa() {
        val items = listOf(
            ManagedUpdateItem("a", "dev1", "Pixel", title = "Launcher", hasUpdate = true),
            ManagedUpdateItem("b", "dev1", "Pixel", title = "SmartTube", detectionState = DetectionState.NOT_DETECTED),
            ManagedUpdateItem("c", "ha", "Home Assistant", title = "HA Core", category = UpdateCategory.FLEET_HA, hasUpdate = true),
            ManagedUpdateItem("d", "ha", "Home Assistant", title = "Sensor X", category = UpdateCategory.FLEET_HA, hasUpdate = false),
        )
        val res = UpdateFilterEngine.filterAndPartition(
            items = items,
            localDeviceId = "dev1",
            filter = UpdateFilterState(selectedDeviceId = UpdateFilterState.DEVICE_ALL),
        )
        assertEquals(2, res.active.size)
        assertEquals(1, res.undetected.size)
        assertEquals("SmartTube", res.undetected.first().title)
        assertEquals(1, res.hiddenHaUpToDateCount)
        assertEquals(2, res.availableCount)

        val expanded = UpdateFilterEngine.filterAndPartition(
            items = items,
            localDeviceId = "dev1",
            filter = UpdateFilterState(selectedDeviceId = UpdateFilterState.DEVICE_ALL, showAllHaUpToDate = true),
        )
        assertEquals(3, expanded.active.size)
    }
}
