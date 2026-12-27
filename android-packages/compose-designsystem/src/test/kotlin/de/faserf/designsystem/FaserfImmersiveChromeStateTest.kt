// SPDX-License-Identifier: MIT
package de.faserf.designsystem

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import de.faserf.designsystem.shell.FaserfBottomBarStage
import de.faserf.designsystem.shell.FaserfImmersiveChromeState
import de.faserf.designsystem.shell.FloatingPillMinimizePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FaserfImmersiveChromeStateTest {
    @Test
    fun `two-stage policy transitions expanded to compact to hidden to expanded`() {
        assertEquals(
            FaserfBottomBarStage.EXPANDED,
            FloatingPillMinimizePolicy.nextStage(FaserfBottomBarStage.EXPANDED, 20f, 0f),
        )
        assertEquals(
            FaserfBottomBarStage.COMPACT,
            FloatingPillMinimizePolicy.nextStage(FaserfBottomBarStage.EXPANDED, 36f, 0f),
        )
        assertEquals(
            FaserfBottomBarStage.COMPACT,
            FloatingPillMinimizePolicy.nextStage(FaserfBottomBarStage.COMPACT, 100f, 0f),
        )
        assertEquals(
            FaserfBottomBarStage.HIDDEN,
            FloatingPillMinimizePolicy.nextStage(FaserfBottomBarStage.COMPACT, 140f, 0f),
        )
        assertEquals(
            FaserfBottomBarStage.EXPANDED,
            FloatingPillMinimizePolicy.nextStage(FaserfBottomBarStage.HIDDEN, 0f, 18f),
        )
        assertEquals(
            FaserfBottomBarStage.EXPANDED,
            FloatingPillMinimizePolicy.nextStage(FaserfBottomBarStage.COMPACT, 0f, 18f),
        )
        assertEquals(
            FaserfBottomBarStage.EXPANDED,
            FloatingPillMinimizePolicy.nextStage(FaserfBottomBarStage.HIDDEN, 200f, 0f, forceExpanded = true),
        )
    }

    @Test
    fun `nestedScrollConnection drives two-stage fade and keeps backwards compat flags`() {
        val state = FaserfImmersiveChromeState(initialEnabled = true)
        state.updateDensity(1f)
        val conn = state.nestedScrollConnection

        conn.onPostScroll(Offset(0f, -40f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(FaserfBottomBarStage.COMPACT, state.stage)
        assertTrue(state.isCompact)
        assertTrue(state.minimized)
        assertFalse(state.isHidden)

        conn.onPostScroll(Offset(0f, -60f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(FaserfBottomBarStage.COMPACT, state.stage)

        conn.onPostScroll(Offset(0f, -50f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(FaserfBottomBarStage.HIDDEN, state.stage)
        assertTrue(state.isHidden)
        assertTrue(state.minimized)

        conn.onPostScroll(Offset(0f, 20f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(FaserfBottomBarStage.EXPANDED, state.stage)
        assertFalse(state.minimized)
    }

    @Test
    fun `non-scrollable content, overscroll reveal, and horizontal drags behave safely`() {
        val state = FaserfImmersiveChromeState(initialEnabled = true)
        state.updateDensity(1f)
        val conn = state.nestedScrollConnection

        // Non-scrollable content with tiny downward overscroll stays expanded
        conn.onPostScroll(Offset.Zero, Offset(0f, -6f), NestedScrollSource.UserInput)
        assertEquals(FaserfBottomBarStage.EXPANDED, state.stage)

        // Hide then ignore horizontal drag
        state.hide()
        conn.onPostScroll(Offset(80f, 5f), Offset(40f, 0f), NestedScrollSource.UserInput)
        assertEquals(FaserfBottomBarStage.HIDDEN, state.stage)

        // Bottom-reached overscroll reveals
        conn.onPostScroll(Offset.Zero, Offset(0f, -15f), NestedScrollSource.UserInput)
        assertEquals(FaserfBottomBarStage.EXPANDED, state.stage)

        // Top overscroll reveals
        state.hide()
        conn.onPostScroll(Offset.Zero, Offset(0f, 10f), NestedScrollSource.UserInput)
        assertEquals(FaserfBottomBarStage.EXPANDED, state.stage)
    }

    @Test
    fun `disabling state forces expanded and density scales thresholds`() {
        val state = FaserfImmersiveChromeState(initialEnabled = true)
        state.updateDensity(3f)
        val conn = state.nestedScrollConnection

        // At density 3f, 60px down is below compact threshold (108px)
        conn.onPostScroll(Offset(0f, -60f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(FaserfBottomBarStage.EXPANDED, state.stage)

        // 120px total crosses compact threshold (108px)
        conn.onPostScroll(Offset(0f, -60f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(FaserfBottomBarStage.COMPACT, state.stage)

        // 420px total crosses hide threshold (420px)
        conn.onPostScroll(Offset(0f, -300f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(FaserfBottomBarStage.HIDDEN, state.stage)

        // Setting enabled=false reveals immediately and blocks further hiding
        state.enabled = false
        assertEquals(FaserfBottomBarStage.EXPANDED, state.stage)
        conn.onPostScroll(Offset(0f, -600f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(FaserfBottomBarStage.EXPANDED, state.stage)
    }
}
