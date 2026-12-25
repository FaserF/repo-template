// SPDX-License-Identifier: MIT
package de.faserf.desktop

import de.faserf.desktop.control.DesktopControlCli
import de.faserf.desktop.control.DesktopControlServer
import de.faserf.desktop.secrets.InMemorySecretStore
import de.faserf.desktop.secrets.WindowsDpapiSecretStore
import de.faserf.desktop.updates.Appcast
import de.faserf.desktop.updates.UpdateSignature
import de.faserf.desktop.windows.DisplayRecovery
import de.faserf.desktop.windows.FirewallRuleSpec
import de.faserf.desktop.windows.GamepadButton
import de.faserf.desktop.windows.GamepadEvents
import de.faserf.desktop.windows.GamepadMediaCommand
import de.faserf.desktop.windows.PlacementMonitor
import de.faserf.desktop.windows.PlacementRect
import de.faserf.desktop.windows.WindowPlacement
import de.faserf.desktop.windows.WindowPlacementMode
import de.faserf.desktop.windows.WindowsDisplay
import de.faserf.desktop.windows.WindowsPermissionsInspector
import de.faserf.desktop.windows.WindowsToastBridge
import de.faserf.desktop.windows.XInputGamepads
import de.faserf.desktop.windows.XInputState
import de.faserf.desktop.windows.changesFrom
import de.faserf.desktop.windows.showsFullscreen
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files

class DesktopWindowsCoreTest {
    @get:Rule
    val tempDir = TemporaryFolder()

    @Test
    fun `window placement encodes decodes and handles aero snap`() {
        val orig = WindowPlacement(0, WindowPlacement.SW_SHOWMAXIMIZED, -1, -1, -1, -1, PlacementRect(100, 100, 1380, 820))
        val decoded = WindowPlacement.decode(orig.encode())
        assertEquals(orig, decoded)
        assertTrue(orig.maximized)
        assertEquals(WindowPlacementMode.Maximized, orig.snapshot().mode)
        assertTrue(showsFullscreen(WindowPlacementMode.Minimized, WindowPlacementMode.Fullscreen))

        val monitor = PlacementMonitor(PlacementRect(0, 0, 1920, 1080), PlacementRect(0, 40, 1920, 1080))
        val snapped = WindowPlacement.arranged(orig, PlacementRect(0, 40, 960, 1080), monitor)
        assertEquals(0, snapped.normal.top)
    }

    @Test
    fun `display refreshOf converts NTSC floors accurately`() {
        assertEquals(23.976, WindowsDisplay.refreshOf(23), 0.001)
        assertEquals(59.940, WindowsDisplay.refreshOf(59), 0.001)
        assertEquals(120.0, WindowsDisplay.refreshOf(120), 0.001)
    }

    @Test
    fun `toast bridge escapes xml and respects muted apps and focus assist`() {
        val xml = WindowsToastBridge.buildToastXml(
            title = "A & B <Test>",
            body = "Hello \"World\"",
            notificationKey = "n1",
            hasInlineReply = true,
            appLabel = "Demo",
            urlScheme = "demo-app",
        )
        assertTrue(xml.contains("A &amp; B &lt;Test&gt;"))
        assertTrue(xml.contains("demo-app://notif/reply?key=n1"))
        assertTrue(WindowsToastBridge.shouldSuppress("com.chat", setOf("com.chat"), respectFocusAssist = false))
        assertTrue(WindowsToastBridge.shouldSuppress("", emptySet(), respectFocusAssist = true, isFocusAssistBusy = true))
    }

    @Test
    fun `permissions inspector generates parameterized firewall script`() {
        val inspector = WindowsPermissionsInspector(
            appName = "DemoApp",
            exeName = "DemoApp.exe",
            firewallRules = listOf(FirewallRuleSpec("Demo API", "TCP", 9000)),
        )
        val script = inspector.buildFirewallScript()
        assertTrue(script.contains("Demo API"))
        assertTrue(script.contains("localport=9000"))
    }

    @Test
    fun `xinput state transitions emit button and stick events`() {
        val pressed = mutableListOf<GamepadButton>()
        var stickVal = 0f to 0f
        val events = object : GamepadEvents {
            override fun button(button: GamepadButton, down: Boolean) { if (down) pressed += button }
            override fun stick(x: Float, y: Float) { stickVal = x to y }
            override fun disconnected() {}
        }
        val before = XInputState(0, 0, 0)
        val after = XInputState(0x1000, 32767, 32767)
        after.changesFrom(before, events)
        assertEquals(listOf(GamepadButton.A), pressed)
        assertEquals(1f, stickVal.first, 0.01f)
        assertEquals(-1f, stickVal.second, 0.01f)
        assertEquals(GamepadMediaCommand.SELECT, XInputGamepads.toMediaCommand(GamepadButton.A))
    }

    @Test
    fun `dpapi and in-memory secret stores round-trip and deleteAll`() = runTest {
        val dpapi = WindowsDpapiSecretStore(
            directory = tempDir.root.toPath(),
            protect = { it.reversedArray() },
            unprotect = { it.reversedArray() },
        )
        dpapi.put("svc/token", "secret123".toByteArray())
        dpapi.put("svc/other", "abc".toByteArray())
        assertArrayEquals("secret123".toByteArray(), dpapi.get("svc/token"))
        dpapi.deleteAll("svc/")
        assertNull(dpapi.get("svc/token"))
        assertNull(dpapi.get("svc/other"))

        val mem = InMemorySecretStore()
        mem.put("k1", byteArrayOf(1, 2, 3))
        assertArrayEquals(byteArrayOf(1, 2, 3), mem.get("k1"))
        mem.delete("k1")
        assertNull(mem.get("k1"))
    }

    @Test
    fun `appcast parses sparkle feed and update signature verifies sha256`() {
        val xml = """
            <rss version="2.0" xmlns:sparkle="http://www.andymatuschak.org/xml-namespaces/sparkle">
              <channel><item>
                <sparkle:version>42</sparkle:version>
                <sparkle:shortVersionString>1.2.3</sparkle:shortVersionString>
                <enclosure url="https://example.com/app.exe" length="1024" sparkle:os="windows" sparkle:edSignature="AAAA"/>
              </item></channel>
            </rss>
        """.trimIndent()
        val items = Appcast.parse(xml, "windows")
        assertEquals(1, items.size)
        assertEquals(42L, items[0].build)
        assertEquals("1.2.3", items[0].version)

        val f = tempDir.newFile("sample.bin").toPath()
        Files.writeString(f, "hello")
        val hex = UpdateSignature.sha256Hex(f)
        assertTrue(UpdateSignature.verifySha256(f, "sha256:$hex"))
        val parsed = UpdateSignature.parseSha256Sums("$hex  sample.bin\n")
        assertEquals(hex, parsed["sample.bin"])
    }

    @Test
    fun `display recovery state machine prepares and completes`() {
        val dwords = mutableMapOf<String, Long>()
        val strings = mutableMapOf<String, String>()
        val backend = object : DisplayRecovery.Backend {
            override fun recordExists() = dwords.isNotEmpty() || strings.isNotEmpty()
            override fun readDword(name: String) = dwords[name]
            override fun readString(name: String) = strings[name]
            override fun writeDword(name: String, value: Long) = true.also { dwords[name] = value }
            override fun writeString(name: String, value: String) = true.also { strings[name] = value }
            override fun isDevicePresent(device: String) = true
            override fun restoreMode(device: String, width: Long, height: Long, refreshRate: Long) = true
            override fun restoreHdr(device: String, enabled: Boolean) = true
            override fun clearMarker(name: String) = true.also { dwords[name] = 0L }
            override fun deleteRecord() = true.also { dwords.clear(); strings.clear() }
        }
        assertTrue(DisplayRecovery.prepareMode(backend, "\\\\.\\DISPLAY1", 1920, 1080, 60))
        assertTrue(DisplayRecovery.recover(backend))
        assertFalse(backend.recordExists())
    }

    @Test
    fun `control server enforces bearer auth and responds to cli`() {
        val dataDir = tempDir.newFolder("ctrl").toPath()
        DesktopControlServer(dataDir = dataDir, appVersion = "1.0.0") { req ->
            val obj = JSONObject(req)
            JSONObject().put("id", obj.optString("id")).put("ok", true).put("echo", obj.optString("cmd")).toString()
        }.use { server ->
            val port = server.start()
            assertTrue(port > 0)
            assertTrue(Files.isRegularFile(server.controlFile))

            val client = HttpClient.newHttpClient()
            val unauth = client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/control"))
                    .POST(HttpRequest.BodyPublishers.ofString("""{"id":"1","cmd":"ping"}""")).build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(401, unauth.statusCode())

            val exit = DesktopControlCli.execute("ping", dataDir)
            assertEquals(0, exit)
            assertNotNull(DesktopControlServer.isEnabledByEnv("MY_TEST_ENV") { "1" })
        }
    }
}
