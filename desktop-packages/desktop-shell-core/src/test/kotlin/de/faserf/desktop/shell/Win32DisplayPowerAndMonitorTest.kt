// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Win32DisplayPowerAndMonitorTest {
    private val primary = MonitorRect(0, 0, 1920, 1080, isPrimary = true)
    private val secondary = MonitorRect(1920, 0, 3840, 1080, isPrimary = false)
    private val tvDisplay = MonitorRect(-3840, 0, 0, 2160, isPrimary = false)

    @Test
    fun `resolveTargetMonitorPosition handles current primary and remembered`() {
        assertNull(Win32MonitorSelector.resolveTargetMonitorPosition(MonitorTargetMode.CURRENT, primary, secondary, tvDisplay))
        assertEquals(0 to 0, Win32MonitorSelector.resolveTargetMonitorPosition(MonitorTargetMode.PRIMARY, primary, secondary, tvDisplay))
        assertEquals(-3840 to 0, Win32MonitorSelector.resolveTargetMonitorPosition(MonitorTargetMode.REMEMBERED, primary, secondary, tvDisplay))
        assertEquals(0 to 0, Win32MonitorSelector.resolveTargetMonitorPosition(MonitorTargetMode.REMEMBERED, primary, secondary, null))
        assertEquals(1920 to 0, Win32MonitorSelector.resolveTargetMonitorPosition(MonitorTargetMode.REMEMBERED, null, secondary, null))
    }

    @Test
    fun `packPoint encodes signed coordinates into Win32 POINT`() {
        val packed = Win32MonitorSelector.packPoint(-1920, 40)
        val x = (packed and 0xFFFFFFFFL).toInt()
        val y = (packed ushr 32).toInt()
        assertEquals(-1920, x)
        assertEquals(40, y)
    }

    @Test
    fun `monitor target mode parses aliases safely`() {
        assertEquals(MonitorTargetMode.CURRENT, MonitorTargetMode.fromWire(null))
        assertEquals(MonitorTargetMode.PRIMARY, MonitorTargetMode.fromWire("main"))
        assertEquals(MonitorTargetMode.REMEMBERED, MonitorTargetMode.fromWire("saved"))
    }

    @Test
    fun `display awake safely tracks request and no-ops off windows`() {
        val changed = Win32DisplayAwake.setKeepDisplayAwake(true)
        assertTrue(Win32DisplayAwake.isAwakeRequested())
        val cleared = Win32DisplayAwake.setKeepDisplayAwake(false)
        assertFalse(Win32DisplayAwake.isAwakeRequested())
        if (!Win32Ffm.isWindowsOs()) {
            assertFalse(changed)
            assertFalse(cleared)
        }
    }
}
