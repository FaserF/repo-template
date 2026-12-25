// SPDX-License-Identifier: MIT
package de.faserf.designsystem

import de.faserf.designsystem.components.RoutineStepRole
import de.faserf.designsystem.components.RoutineStepTokens
import de.faserf.designsystem.shell.shouldUseScrollablePillTabs
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.designsystem.tokens.FaserfLightColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellAndRoutinePrimitivesTest {
    @Test
    fun `scrollable pill tabs trigger on narrow phones or 6+ tabs`() {
        assertFalse(shouldUseScrollablePillTabs(screenWidthDp = 412, tabCount = 3))
        assertFalse(shouldUseScrollablePillTabs(screenWidthDp = 412, tabCount = 4))
        assertFalse(shouldUseScrollablePillTabs(screenWidthDp = 360, tabCount = 4))
        assertFalse(shouldUseScrollablePillTabs(screenWidthDp = 412, tabCount = 5))
        assertTrue(shouldUseScrollablePillTabs(screenWidthDp = 320, tabCount = 5))
        assertTrue(shouldUseScrollablePillTabs(screenWidthDp = 412, tabCount = 6))
        assertTrue(shouldUseScrollablePillTabs(screenWidthDp = 412, tabCount = 2, forceScrollable = true))
    }

    @Test
    fun `routine step tokens resolve from design system palette without hardcoded hexes`() {
        assertEquals(FaserfEcoAccents.Ha.accent, RoutineStepTokens.accentFor(RoutineStepRole.TRIGGER, darkTheme = true))
        assertEquals(FaserfDarkColors.Warn, RoutineStepTokens.accentFor(RoutineStepRole.CONDITION, darkTheme = true))
        assertEquals(FaserfLightColors.Warn, RoutineStepTokens.accentFor(RoutineStepRole.CONDITION, darkTheme = false))
        assertEquals(FaserfEcoAccents.Nexscore.accent, RoutineStepTokens.accentFor(RoutineStepRole.ACTION, darkTheme = true))
        assertEquals(FaserfEcoAccents.Jellyfin.accent, RoutineStepTokens.accentFor(RoutineStepRole.EXIT_ACTION, darkTheme = true))
        assertEquals(FaserfDarkColors.Ok, RoutineStepTokens.statusAccent(active = true, darkTheme = true))
        assertEquals(FaserfLightColors.Ok, RoutineStepTokens.statusAccent(active = true, darkTheme = false))
        assertEquals(FaserfDarkColors.OkSoft, RoutineStepTokens.statusContainer(active = true, darkTheme = true))
    }
}
