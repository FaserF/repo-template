// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsUxPrimitivesTest {
    @Test
    fun `scrollbar style adapts to dark and light palettes and brightens on hover`() {
        val darkStyle = faserfScrollbarStyle(FaserfDesktopPalette.MidnightDark)
        val lightStyle = faserfScrollbarStyle(FaserfDesktopPalette.Daylight)

        assertEquals(6.dp, darkStyle.thickness)
        assertEquals(28.dp, darkStyle.minimalHeight)
        assertTrue("Dark thumb should brighten on hover", darkStyle.hoverColor.alpha > darkStyle.unhoverColor.alpha)
        assertTrue("Light thumb should brighten on hover", lightStyle.hoverColor.alpha > lightStyle.unhoverColor.alpha)
        assertEquals(FaserfDesktopPalette.MidnightDark.text.red, darkStyle.unhoverColor.red, 0.001f)
        assertEquals(FaserfDesktopPalette.Daylight.text.red, lightStyle.unhoverColor.red, 0.001f)
    }

    @Test
    fun `tooltip surface colors remain high contrast in dark and light modes`() {
        val (darkBg, darkFg) = faserfTooltipSurfaceColors(FaserfDesktopPalette.MidnightDark)
        val (lightBg, lightFg) = faserfTooltipSurfaceColors(FaserfDesktopPalette.Daylight)

        assertTrue(darkBg.alpha > 0.9f)
        assertTrue(darkFg.red > 0.7f)
        assertTrue(lightBg.red < 0.2f)
        assertTrue(lightFg.red > 0.8f)
    }
}
