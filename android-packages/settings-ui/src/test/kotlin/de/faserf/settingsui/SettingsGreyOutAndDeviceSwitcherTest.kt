// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsGreyOutAndDeviceSwitcherTest {
    @Test
    fun unavailableSectionsAndEntriesSortToBottom() {
        val schema = SettingsSchema(
            sections = listOf(
                SettingsSection(id = "missing", title = "Missing", groups = emptyList(), order = 0, available = false, unavailableReason = "Not installed"),
                SettingsSection(id = "ok", title = "Available", groups = emptyList(), order = 1, available = true),
            ),
            deviceSwitcher = SettingsDeviceSwitcher(
                devices = listOf(
                    SettingsDeviceTarget("local", "Pixel", isLocal = true),
                    SettingsDeviceTarget("tv", "Living Room TV"),
                ),
                selectedDeviceId = "local",
                onSelectDevice = {},
            ),
        )
        assertEquals(listOf("ok", "missing"), schema.orderedForPhone().map { it.id })
        assertEquals(listOf("ok", "missing"), schema.orderedForTv().map { it.id })

        val ordered = SettingsSchema.orderEntriesByAvailability(
            listOf(
                SettingsEntry.Action("a", "Uninstalled", available = false, unavailableReason = "Not installed"),
                SettingsEntry.Action("b", "Installed", available = true),
            ),
        )
        assertEquals(listOf("b", "a"), ordered.map { it.id })
    }
}
