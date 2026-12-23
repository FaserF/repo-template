// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentedShapeAndNavigationTest {
    @Test
    fun `segmented card corners match 28dp outer and 4dp inner spec`() {
        val single = SettingsSegmentedShapeSpec.cornersFor(index = 0, count = 1)
        assertEquals(28f, single.topStart, 0.001f)
        assertEquals(28f, single.bottomEnd, 0.001f)

        val first = SettingsSegmentedShapeSpec.cornersFor(index = 0, count = 3)
        assertEquals(28f, first.topStart, 0.001f)
        assertEquals(28f, first.topEnd, 0.001f)
        assertEquals(4f, first.bottomStart, 0.001f)
        assertEquals(4f, first.bottomEnd, 0.001f)

        val middle = SettingsSegmentedShapeSpec.cornersFor(index = 1, count = 3)
        assertEquals(4f, middle.topStart, 0.001f)
        assertEquals(4f, middle.bottomEnd, 0.001f)

        val last = SettingsSegmentedShapeSpec.cornersFor(index = 2, count = 3)
        assertEquals(4f, last.topStart, 0.001f)
        assertEquals(28f, last.bottomStart, 0.001f)
        assertEquals(28f, last.bottomEnd, 0.001f)
    }

    @Test
    fun `tv schema enforces exact canonical 6-item top-level order`() {
        val unordered = SettingsSchema(
            sections = listOf(
                SettingsSection(id = SettingsSchema.SECTION_UPDATES_ABOUT, title = "Updates & About", groups = emptyList()),
                SettingsSection(id = SettingsSchema.SECTION_HERMES_VIRTUAL_APPS, title = "Hermes & Virtual Apps", groups = emptyList()),
                SettingsSection(id = SettingsSchema.SECTION_MEDIA_HUB, title = "Media Hub (Revera)", groups = emptyList()),
                SettingsSection(id = SettingsSchema.SECTION_TV_REMOTE, title = "Remote Control (Tellyscope)", groups = emptyList()),
                SettingsSection(id = SettingsSchema.SECTION_LAUNCHER, title = "Launcher", groups = emptyList()),
                SettingsSection(id = SettingsSchema.SECTION_ANDROID_OS, title = "Android OS Settings", groups = emptyList()),
            ),
        )
        assertEquals(
            listOf(
                "android_os_settings",
                "launcher",
                "tv_remote",
                "media_hub",
                "hermes_virtual_apps",
                "updates_about",
            ),
            unordered.orderedForTv().map { it.id },
        )
    }

    @Test
    fun `navigation stack restores invoking entry focus deterministically`() {
        val subPage = SettingsEntry.SubPage(id = "sub_glass", title = "Glass", groups = emptyList())
        val section = SettingsSection(id = "launcher", title = "Launcher", groups = emptyList())

        var stack = SettingsNavigationStack()
        assertTrue(stack.isAtRoot)

        stack = stack.pushSection(section, returnFocusId = "launcher")
        stack = stack.pushSubPage(subPage, returnFocusId = "sub_glass")
        assertEquals(listOf("Launcher", "Glass"), stack.breadcrumbs)

        val (afterPop1, restore1) = stack.pop()
        assertEquals("sub_glass", restore1)
        assertEquals(listOf("Launcher"), afterPop1.breadcrumbs)

        val (afterPop2, restore2) = afterPop1.pop()
        assertEquals("launcher", restore2)
        assertTrue(afterPop2.isAtRoot)

        val (stillRoot, restore3) = afterPop2.pop()
        assertNull(restore3)
        assertTrue(stillRoot.isAtRoot)
    }
}
