// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTopPillarSpecTest {
    @Test
    fun desktopPillarsExposeFiveCanonicalEntriesWithWindowsSettingsLabel() {
        val pillars = SettingsTopPillarSpec.desktopPillars
        assertEquals(5, pillars.size)
        assertEquals("Windows Settings", pillars.first().label)
        assertEquals(DesktopSettingsPillarId.UPDATES, pillars[3].id)
        assertTrue(pillars[3].defaultHiddenInLauncher)
        assertEquals(8, pillars[2].moduleIds.size)
        assertEquals(DesktopSettingsPillarId.ABOUT, pillars.last().id)
    }

    @Test
    fun unifiedDesktopGroupsExposeFiveUniversalEntries() {
        val groups = SettingsTopPillarSpec.unifiedDesktopGroups
        assertEquals(
            listOf("General", "Appearance", "Connections", "Plugins & Updates", "Advanced"),
            groups.map { it.label },
        )
        assertEquals(DesktopSettingsPillarId.PLUGINS_UPDATES, groups[3].id)
        assertTrue(groups[3].supportsBadge)
        assertEquals(8, groups[2].moduleIds.size)
    }
}
