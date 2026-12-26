// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import de.faserf.remotesettings.RemoteDevicePlatform
import de.faserf.remotesettings.RemoteSettingsPillar
import de.faserf.remotesettings.RemoteSettingsSchema
import de.faserf.remotesettings.RemoteSettingsSection
import org.junit.Assert.assertEquals
import org.junit.Test

class DesktopRemoteSettingsTest {
    @Test
    fun groupsSectionsByCanonicalPillar() {
        val schema = RemoteSettingsSchema(
            deviceId = "tv-1",
            deviceName = "Living Room TV",
            platform = RemoteDevicePlatform.ANDROID_TV,
            sections = listOf(
                RemoteSettingsSection(id = "os", title = "Android TV", pillar = RemoteSettingsPillar.OS_SETTINGS),
                RemoteSettingsSection(id = "ln", title = "Launcher", pillar = RemoteSettingsPillar.LAUNCHER_SETTINGS),
                RemoteSettingsSection(id = "ab", title = "About", pillar = RemoteSettingsPillar.ABOUT),
            ),
        )
        val grouped = groupRemoteSectionsByPillar(schema)
        assertEquals(3, grouped.size)
        assertEquals("Android TV", grouped[RemoteSettingsPillar.OS_SETTINGS]?.first()?.title)
        assertEquals("Launcher", grouped[RemoteSettingsPillar.LAUNCHER_SETTINGS]?.first()?.title)
    }
}
