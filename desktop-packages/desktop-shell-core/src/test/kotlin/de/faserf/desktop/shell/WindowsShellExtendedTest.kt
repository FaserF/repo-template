// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import org.junit.Assert.assertEquals
import org.junit.Test

class WindowsShellExtendedTest {
    @Test
    fun resolvesSnapLayoutsHitTestRegions() {
        val spec = WindowHitTestSpec(
            titleBarHeightPx = 38,
            captionButtonWidthPx = 46,
            interactiveExcludeLeftPx = 180,
            interactiveExcludeRightPx = 120,
        )
        assertEquals(Win32HitTestCodes.HTCLOSE, spec.resolveHitTest(1260, 10, 1280))
        assertEquals(Win32HitTestCodes.HTMAXBUTTON, spec.resolveHitTest(1210, 10, 1280))
        assertEquals(Win32HitTestCodes.HTMINBUTTON, spec.resolveHitTest(1160, 10, 1280))
        assertEquals(Win32HitTestCodes.HTCLIENT, spec.resolveHitTest(100, 10, 1280))
        assertEquals(Win32HitTestCodes.HTCLIENT, spec.resolveHitTest(1080, 10, 1280))
        assertEquals(Win32HitTestCodes.HTCAPTION, spec.resolveHitTest(500, 10, 1280))
        assertEquals(Win32HitTestCodes.HTCLIENT, spec.resolveHitTest(500, 80, 1280))
    }

    @Test
    fun convertsAbgrDwordToArgb() {
        // ABGR 0xFF_66_33_11 -> ARGB 0xFF_11_33_66
        assertEquals(0xFF113366L, WindowsThemeAndA11ySync.abgrDwordToArgb(0xFF663311L))
    }

    @Test
    fun splitsShortcutKeycapsForDisplay() {
        assertEquals(listOf("Ctrl", "Alt", "Space"), splitShortcutKeycaps("CTRL+ALT+SPACE"))
        assertEquals(listOf("Shift", "←"), splitShortcutKeycaps("shift+left"))
    }
}
