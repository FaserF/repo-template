// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import de.faserf.remotesettings.RemoteDevicePlatform
import de.faserf.remotesettings.RemoteSettingsChoiceOption
import de.faserf.remotesettings.RemoteSettingsEntry
import de.faserf.remotesettings.RemoteSettingsEntryKind
import de.faserf.remotesettings.RemoteSettingsGroup
import de.faserf.remotesettings.RemoteSettingsMutationRequest
import de.faserf.remotesettings.RemoteSettingsPillar
import de.faserf.remotesettings.RemoteSettingsSchema
import de.faserf.remotesettings.RemoteSettingsSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSettingsSchemaAdapterTest {
    @Test
    fun adaptsAllRemoteEntryKindsAndLabelsOpenOnDevice() {
        val captured = mutableListOf<RemoteSettingsMutationRequest>()
        val remote = RemoteSettingsSchema(
            deviceId = "win-1",
            deviceName = "Notebook",
            platform = RemoteDevicePlatform.WINDOWS_DESKTOP,
            revision = 3L,
            sections = listOf(
                RemoteSettingsSection(
                    id = "os",
                    title = "Windows Settings",
                    pillar = RemoteSettingsPillar.OS_SETTINGS,
                    groups = listOf(
                        RemoteSettingsGroup(
                            id = "g1",
                            title = "Controls",
                            entries = listOf(
                                RemoteSettingsEntry(
                                    id = "mute",
                                    kind = RemoteSettingsEntryKind.TOGGLE,
                                    title = "Mute",
                                    checked = false,
                                ),
                                RemoteSettingsEntry(
                                    id = "vol",
                                    kind = RemoteSettingsEntryKind.SLIDER,
                                    title = "Volume",
                                    value = 50f,
                                    min = 0f,
                                    max = 100f,
                                    unit = "%",
                                ),
                                RemoteSettingsEntry(
                                    id = "power",
                                    kind = RemoteSettingsEntryKind.SINGLE_CHOICE,
                                    title = "Power Mode",
                                    selectedId = "bal",
                                    options = listOf(RemoteSettingsChoiceOption("bal", "Balanced")),
                                ),
                                RemoteSettingsEntry(
                                    id = "ms_display",
                                    kind = RemoteSettingsEntryKind.OS_ACTION,
                                    title = "Display",
                                    summary = "Windows display page",
                                    opensOnTargetDevice = true,
                                ),
                                RemoteSettingsEntry(
                                    id = "host",
                                    kind = RemoteSettingsEntryKind.TEXT_INPUT,
                                    title = "Host",
                                    textValue = "example.local",
                                ),
                                RemoteSettingsEntry(
                                    id = "token",
                                    kind = RemoteSettingsEntryKind.SECRET_INPUT,
                                    title = "Token",
                                    textValue = "masked",
                                ),
                                RemoteSettingsEntry(
                                    id = "tags",
                                    kind = RemoteSettingsEntryKind.LIST_INPUT,
                                    title = "Tags",
                                    textValue = "a,b",
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val adapted = RemoteSettingsSchemaAdapter.toSettingsSchema(remote) { captured.add(it) }
        assertEquals(1, adapted.sections.size)
        val entries = adapted.sections.first().groups.first().entries
        assertEquals(7, entries.size)
        val toggle = entries[0] as SettingsEntry.Toggle
        toggle.onCheckedChange(true)
        assertEquals(true, captured.last().boolValue)
        val osAction = entries[3] as SettingsEntry.OsSystemEntry
        assertTrue(osAction.summary.orEmpty().contains("Opens on Notebook"))
        val text = entries[4] as SettingsEntry.TextInput
        assertEquals("example.local", text.value)
        text.onValueChange("next.local")
        assertEquals("next.local", captured.last().stringValue)
        val secret = entries[5] as SettingsEntry.SecretInput
        assertTrue(secret.isConfigured)
        val list = entries[6] as SettingsEntry.ListInput
        assertEquals(listOf("a", "b"), list.values)
        list.onValuesChange(listOf("a", "c"))
        assertEquals("a,c", captured.last().stringValue)
    }

    @Test
    fun sortSettingsDevicesPlacesLocalAndOnlineBeforeOffline() {
        val sorted = sortSettingsDevices(
            listOf(
                SettingsDeviceTarget("off", "Old PC", "windows_desktop", online = false),
                SettingsDeviceTarget("on", "TV", "android_tv", online = true),
                SettingsDeviceTarget("me", "Phone", "android_phone", online = true, isLocal = true),
            ),
        )
        assertEquals(listOf("me", "on", "off"), sorted.map { it.id })
    }
}
