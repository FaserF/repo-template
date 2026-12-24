// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsNavigationAndCategoryTest {
    @Test
    fun sectionSupportsOptionalBadgeAndPushPopRestoresFocus() {
        val section = SettingsSection(
            id = "system_updates",
            title = "System & Updates",
            subtitle = "OTA & Android settings",
            badge = SettingsBadge("Update", SettingsTone.PRIMARY),
            groups = listOf(
                SettingsCardGroup(
                    id = "ota",
                    title = "Updates",
                    entries = listOf(SettingsEntry.Action(id = "check_ota", title = "Check")),
                ),
            ),
            order = 1,
        )
        assertEquals("Update", section.badge?.label)
        val stack = SettingsNavigationStack().pushSection(section)
        assertFalse(stack.isAtRoot)
        assertEquals("system_updates", stack.current?.id)
        val (popped, restoreId) = stack.pop()
        assertTrue(popped.isAtRoot)
        assertEquals("system_updates", restoreId)
        assertNull(popped.current)
    }

    @Test
    fun phoneCategoryVisibilityFiltersTvOnlySections() {
        val tvOnly = SettingsSection(
            id = "tv_only",
            title = "TV Only",
            groups = listOf(
                SettingsCardGroup(
                    id = "g1",
                    entries = listOf(
                        SettingsEntry.Action(
                            id = "a1",
                            title = "Ambilight",
                            visibleOn = setOf(SettingsFormFactor.TV),
                        ),
                    ),
                ),
            ),
        )
        val phoneVisible = tvOnly.groups.any { g -> g.entries.any { it.isVisibleOn(SettingsFormFactor.PHONE) } }
        val tvVisible = tvOnly.groups.any { g -> g.entries.any { it.isVisibleOn(SettingsFormFactor.TV) } }
        assertFalse(phoneVisible)
        assertTrue(tvVisible)
    }
}
