// SPDX-License-Identifier: MIT
package de.faserf.desktop

import de.faserf.desktop.windows.PlacementRect
import de.faserf.desktop.windows.WindowsAccessibility
import de.faserf.desktop.windows.WindowsToastBridge
import de.faserf.desktop.windows.clampBoundsToMonitors
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsUxHardeningTest {
    @Test
    fun `clampBoundsToMonitors keeps window on-screen across multi-monitor disconnects`() {
        val primary = PlacementRect(0, 0, 1920, 1040)
        val secondary = PlacementRect(1920, 0, 3840, 1040)

        val offScreen = clampBoundsToMonitors(x = 4200, y = -200, width = 1280, height = 800, monitors = listOf(primary))
        assertEquals(640, offScreen.left)
        assertEquals(0, offScreen.top)
        assertEquals(1280, offScreen.width)
        assertEquals(800, offScreen.height)

        val onSecondary = clampBoundsToMonitors(
            x = 2100,
            y = 100,
            width = 1200,
            height = 720,
            monitors = listOf(primary, secondary),
        )
        assertEquals(2100, onSecondary.left)
        assertEquals(100, onSecondary.top)
        assertEquals(1200, onSecondary.width)
        assertEquals(720, onSecondary.height)
    }

    @Test
    fun `clampBoundsToMonitors enforces min size and caps to smaller displays`() {
        val large = PlacementRect(0, 0, 1920, 1080)
        val enlarged = clampBoundsToMonitors(x = 100, y = 100, width = 400, height = 300, monitors = listOf(large), minWidth = 960, minHeight = 640)
        assertEquals(960, enlarged.width)
        assertEquals(640, enlarged.height)

        val small = PlacementRect(0, 0, 800, 600)
        val capped = clampBoundsToMonitors(x = 50, y = 50, width = 1280, height = 900, monitors = listOf(small), minWidth = 960, minHeight = 640)
        assertEquals(0, capped.left)
        assertEquals(0, capped.top)
        assertEquals(800, capped.width)
        assertEquals(600, capped.height)

        val headlessFallback = clampBoundsToMonitors(x = 10, y = 20, width = 500, height = 400, monitors = emptyList())
        assertEquals(960, headlessFallback.width)
        assertEquals(640, headlessFallback.height)
    }

    @Test
    fun `toast bridge escapes xml control characters and supports action labels`() {
        val escaped = WindowsToastBridge.escapeXml("Hi\u0000 <A&B> \"C\" 'D'\u0007")
        assertEquals("Hi &lt;A&amp;B&gt; &quot;C&quot; &apos;D&apos;", escaped)

        val xml = WindowsToastBridge.buildToastXml(
            title = "Alert & Update",
            body = "Ready <now>",
            notificationKey = "k1",
            appLabel = "App \"One\"",
            urlScheme = "demo-app",
            actionLabel = "Open",
        )
        assertTrue(xml.contains("Alert &amp; Update"))
        assertTrue(xml.contains("Ready &lt;now&gt;"))
        assertTrue(xml.contains("App &quot;One&quot;"))
        assertTrue(xml.contains("""<action content="Open" activationType="protocol" arguments="demo-app://notif/action?key=k1"/>"""))

        assertTrue(WindowsToastBridge.isValidAppUserModelId("FaserF.DesktopApp"))
        assertFalse(WindowsToastBridge.isValidAppUserModelId("../bad"))
        assertEquals("Software\\Classes\\AppUserModelId\\FaserF.DesktopApp", WindowsToastBridge.aumidRegistryKey("FaserF.DesktopApp"))

        var invoked = false
        WindowsToastBridge.showToast(
            title = "Test",
            body = "Body",
            notificationKey = "act-1",
            respectFocusAssist = false,
            actionLabel = "Open",
            onAction = { invoked = true },
        )
        assertTrue(WindowsToastBridge.dispatchAction("act-1"))
        assertTrue(invoked)
        assertFalse(WindowsToastBridge.dispatchAction("act-1"))
    }

    @Test
    fun `accessibility ui tree falls back to valid empty json off windows and sanitizes output`() {
        val fallback = WindowsAccessibility.captureUiTreeJson(maxNodes = 120)
        val parsed = JSONObject(fallback)
        assertEquals("", parsed.getString("window_title"))
        assertEquals(0, parsed.getJSONArray("elements").length())

        val sanitizedInvalid = JSONObject(WindowsAccessibility.sanitizeUiTreeJson("{not-json"))
        assertEquals("", sanitizedInvalid.getString("window_title"))
        assertEquals(0, sanitizedInvalid.getJSONArray("elements").length())

        val validSample = """{"window_title":"Settings","elements":[{"name":"Save","control_type":"Button","automation_id":"btnSave","rect":{"x":10,"y":20,"w":80,"h":32},"is_enabled":true,"is_offscreen":false}]}"""
        val sanitizedValid = JSONObject(WindowsAccessibility.sanitizeUiTreeJson(validSample))
        assertEquals("Settings", sanitizedValid.getString("window_title"))
        assertEquals(1, sanitizedValid.getJSONArray("elements").length())

        val script = WindowsAccessibility.buildUiTreeScript(maxNodes = 9999)
        assertTrue(script.contains("UIAutomationClient"))
        assertTrue(script.contains("-lt 500"))
    }
}
