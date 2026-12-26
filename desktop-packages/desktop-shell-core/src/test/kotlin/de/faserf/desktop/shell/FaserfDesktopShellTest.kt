// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.ui.graphics.luminance
import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FaserfDesktopShellTest {
    @Test
    fun `dark palettes guarantee high contrast foreground over background`() {
        for (palette in listOf(FaserfDesktopPalette.MidnightDark, FaserfDesktopPalette.OledDark)) {
            assertTrue(palette.isDark)
            assertTrue("Dark background should have low luminance", palette.background.luminance() < 0.1f)
            assertTrue("Dark text should have high luminance", palette.text.luminance() > 0.7f)
            val scheme = palette.toMaterialColorScheme()
            assertEquals(palette.text, scheme.onBackground)
            assertEquals(palette.text, scheme.onSurface)
            assertNotEquals(scheme.background, scheme.onBackground)
        }
    }

    @Test
    fun `daylight palette has light surface and dark foreground`() {
        val light = FaserfDesktopPalette.Daylight
        assertFalse(light.isDark)
        assertTrue(light.background.luminance() > 0.8f)
        assertTrue(light.text.luminance() < 0.1f)
    }

    @Test
    fun `navigation metrics scale cleanly for 10ft tv mode`() {
        val desktop = FaserfDesktopMetrics.forMode(tvMode = false)
        val tv = FaserfDesktopMetrics.forMode(tvMode = true)
        assertEquals(228f, desktop.sidebarExpandedWidth.value, 0.01f)
        assertEquals(68f, desktop.sidebarCollapsedWidth.value, 0.01f)
        assertTrue(tv.sidebarExpandedWidth > desktop.sidebarExpandedWidth)
        assertTrue(tv.navItemHeight > desktop.navItemHeight)
        assertTrue(tv.isTvMode)
        assertFalse(desktop.isTvMode)
    }

    @Test
    fun `navigation section and item models hold expected values`() {
        val section = FaserfNavSection(
            id = "primary",
            title = "Home",
            items = listOf(
                FaserfNavItem("home", "Home", Icons.Rounded.Home, testTag = "route/home"),
                FaserfNavItem("settings", "Settings", Icons.Rounded.Settings, badgeCount = 2),
            ),
        )
        assertEquals(2, section.items.size)
        assertEquals("route/home", section.items[0].testTag)
        assertEquals(2, section.items[1].badgeCount)
    }

    @Test
    fun `win32 chrome safely no-ops for zero hwnd or missing icon`() {
        assertFalse(Win32DesktopChrome.setImmersiveDarkMode(0L, true))
        assertFalse(Win32DesktopChrome.setWindowCornerPreference(0L, Win32WindowCorner.ROUND))
        assertFalse(Win32DesktopChrome.setSystemBackdrop(0L, Win32BackdropType.MICA))
        assertFalse(Win32DesktopChrome.applyWindows11Chrome(0L))
        assertFalse(Win32DesktopChrome.setWindowIconFromIco(0L, Path.of("nonexistent.ico")))
    }

    @Test
    fun `win32 ffm os detection distinguishes windows and unix`() {
        assertTrue(Win32Ffm.isWindowsOs("Windows 11"))
        assertFalse(Win32Ffm.isWindowsOs("Linux"))
        assertFalse(Win32Ffm.isWindowsOs("Mac OS X"))
    }

    @Test
    fun `win32 system tray safely no-ops for missing ico and updates dynamic menu labels`() {
        val tray = Win32SystemTray.create(
            tooltip = "FaserF Test",
            icoPath = Path.of("does-not-exist-tray.ico"),
            menuItems = listOf(
                TrayMenuItem(1, "Open"),
                TrayMenuItem.separator(),
                TrayMenuItem(2, "Quit"),
            ),
        )
        assertFalse(tray.isActive)
        assertFalse(tray.updateTooltip("Updated"))
        assertTrue(tray.updateMenuItemLabel(1, "Restore Window", enabled = false))
        assertFalse(tray.updateMenuItemLabel(99, "Missing"))
        val updated = tray.currentMenuItems().first { it.id == 1 }
        assertEquals("Restore Window", updated.label)
        assertFalse(updated.enabled)
        tray.close()
        tray.close()
    }

    @Test
    fun `material color scheme populates surface containers outline and app accent`() {
        val dark = FaserfDesktopPalette.MidnightDark
        val darkScheme = dark.toMaterialColorScheme()
        assertEquals(dark.background, darkScheme.surfaceContainerLowest)
        assertEquals(dark.surface, darkScheme.surfaceContainerLow)
        assertEquals(dark.surfaceElevated, darkScheme.surfaceContainer)
        assertEquals(dark.surfaceContainerHigh, darkScheme.surfaceContainerHigh)
        assertEquals(dark.surfaceContainerHighest, darkScheme.surfaceContainerHighest)
        assertEquals(dark.outlineStrong, darkScheme.outline)
        assertEquals(dark.hairline, darkScheme.outlineVariant)
        assertEquals(dark.tertiary, darkScheme.tertiary)
        assertEquals(dark.onTertiary, darkScheme.onTertiary)
        assertEquals(dark.scrim, darkScheme.scrim)
        assertEquals(
            androidx.compose.ui.graphics.Color(de.faserf.tokens.FaserfEcoAccents.App.accentTextDark),
            dark.accent,
        )
        assertEquals(
            androidx.compose.ui.graphics.Color(de.faserf.tokens.FaserfEcoAccents.App.focusRingDark),
            dark.focusRing,
        )
        assertEquals(
            androidx.compose.ui.graphics.Color(de.faserf.tokens.FaserfEcoAccents.App.focusRingLight),
            FaserfDesktopPalette.Daylight.focusRing,
        )
    }
}
