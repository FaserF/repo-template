// SPDX-License-Identifier: MIT
package de.faserf.remotecontrol

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RemoteDeviceClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: RemoteDeviceClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val endpoint = RemoteDeviceEndpoint(
            host = server.hostName,
            port = server.port,
            mcpPort = 8123,
            useTls = false,
            bearerToken = "initial-token",
            deviceId = "dev-1",
            deviceName = "Workstation",
        )
        client = RemoteDeviceClient(endpoint, OkHttpClient())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun urlHelpersBuildHttpWsAndMcpEndpoints() {
        assertEquals("ws://${server.hostName}:${server.port}/ws/remote", client.wsRemoteUrl())
        assertEquals(
            "ws://${server.hostName}:${server.port}/ws/remote?token=initial-token",
            client.wsRemoteUrl(includeTokenQuery = true),
        )
        assertEquals("http://${server.hostName}:8123/mcp", client.mcpUrl())

        val tlsEndpoint = RemoteDeviceEndpoint(host = "::1", port = 9443, mcpPort = 8443, useTls = true)
        assertEquals("wss://[::1]:9443/ws/remote", tlsEndpoint.wsRemoteUrl())
        assertEquals("https://[::1]:8443/mcp", tlsEndpoint.mcpUrl())
    }

    @Test
    fun fetchInfoAndPairUpdateBearerToken() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"device_id":"pc-1","device_name":"Lab PC","device_class":"windows_desktop","protocol_version":2,"capabilities":["remote","files"]}""",
            ),
        )
        val info = client.fetchInfo().getOrThrow()
        assertEquals("pc-1", info.deviceId)
        assertEquals(2, info.protocolVersion)
        assertEquals(listOf("remote", "files"), info.capabilities)
        assertNull(server.takeRequest().getHeader("Authorization"))

        server.enqueue(MockResponse().setBody("""{"ok":true,"token":"paired-xyz"}"""))
        val token = client.pair("123456").getOrThrow()
        assertEquals("paired-xyz", token)
        assertEquals("paired-xyz", client.currentToken())
        val pairReq = server.takeRequest()
        assertEquals("/api/v1/pair", pairReq.path)
        assertEquals("123456", JSONObject(pairReq.body.readUtf8()).getString("pin"))
    }

    @Test
    fun fetchVitalsAndScreenshotReturnParsedDataAndBytes() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"ram_percent":42.5,"os_vitals":{"battery_percent":88,"ac_online":true,"total_ram_mb":16384,"used_ram_mb":6963,"active_window_title":"Editor"}}""",
            ),
        )
        val vitals = client.fetchVitals().getOrThrow()
        assertEquals(88, vitals.batteryPercent)
        assertEquals("Editor", vitals.activeWindowTitle)
        assertEquals("Bearer initial-token", server.takeRequest().getHeader("Authorization"))

        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        server.enqueue(
            MockResponse()
                .addHeader("Content-Type", "image/jpeg")
                .setBody(Buffer().write(jpeg)),
        )
        val frame = client.fetchScreenshotJpeg(telegramApproved = true).getOrThrow()
        assertArrayEquals(jpeg, frame)
        assertEquals("/api/v1/remote/frame?approved=1", server.takeRequest().path)
    }

    @Test
    fun sendInputWindowsAndProcessesWork() = runTest {
        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        val inputRes = client.sendInput(
            RemoteInputEvent.shortcut("CTRL", "C"),
            telegramApproved = true,
        ).getOrThrow()
        assertTrue(inputRes.ok)
        val inputBody = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("shortcut", inputBody.getString("action"))
        assertTrue(inputBody.getBoolean("telegram_approved"))
        assertEquals(2, inputBody.getJSONObject("params").getJSONArray("keys").length())

        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"windows":[{"handle":"0x10","title":"Terminal","pid":424,"is_active":true}]}""",
            ),
        )
        val windows = client.listWindows().getOrThrow()
        assertEquals(1, windows.size)
        assertEquals("Terminal", windows.first().title)
        server.takeRequest()

        server.enqueue(MockResponse().setBody("""{"ok":true,"status":"moved"}"""))
        val winAct = client.windowAction("move", "0x10", x = 10, y = 20, width = 800, height = 600).getOrThrow()
        assertEquals("moved", winAct.status)
        val winBody = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals(800, winBody.getInt("width"))

        server.enqueue(
            MockResponse().setBody("""{"ok":true,"processes":[{"pid":999,"name":"demo.exe","memory_mb":64.5}]}"""),
        )
        val procs = client.listProcesses().getOrThrow()
        assertEquals(999, procs.first().pid)
        server.takeRequest()

        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        assertTrue(client.killProcess(999, force = true, telegramApproved = true).getOrThrow().ok)
        val killBody = JSONObject(server.takeRequest().body.readUtf8())
        assertTrue(killBody.getBoolean("force"))
    }

    @Test
    fun filesShellClipboardNotifyAndAppsWork() = runTest {
        server.enqueue(
            MockResponse().setBody("""{"ok":true,"entries":[{"name":"a.txt","path":"C:/a.txt","is_dir":false,"size":12}]}"""),
        )
        val files = client.listFiles("C:/").getOrThrow()
        assertEquals("a.txt", files.first().name)
        assertTrue(server.takeRequest().path!!.startsWith("/api/v1/files?path="))

        server.enqueue(MockResponse().setBody("""{"ok":true,"content":"hello"}"""))
        assertEquals("hello", client.readFile("C:/a.txt").getOrThrow())
        server.takeRequest()

        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        assertTrue(client.writeFile("C:/a.txt", "world", overwrite = true, telegramApproved = true).getOrThrow().ok)
        assertEquals("world", JSONObject(server.takeRequest().body.readUtf8()).getString("content"))

        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        assertTrue(client.deleteFile("C:/a.txt", telegramApproved = true).getOrThrow().ok)
        assertEquals("DELETE", server.takeRequest().method)

        server.enqueue(
            MockResponse().setBody("""{"ok":true,"exit_code":0,"stdout":"hi\n","stderr":"","duration_ms":15}"""),
        )
        val shellRes = client.runShell("echo hi", shell = "pwsh", timeoutSeconds = 10, telegramApproved = true).getOrThrow()
        assertEquals(0, shellRes.exitCode)
        assertEquals("hi\n", shellRes.stdout)
        server.takeRequest()

        server.enqueue(MockResponse().setBody("""{"ok":true,"text":"clip"}"""))
        assertEquals("clip", client.getClipboard().getOrThrow())
        server.takeRequest()

        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        assertTrue(client.setClipboard("next", telegramApproved = true).getOrThrow().ok)
        server.takeRequest()

        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        assertTrue(client.sendNotification("Title", "Body").getOrThrow().ok)
        server.takeRequest()

        server.enqueue(MockResponse().setBody("""{"ok":true,"status":"locked"}"""))
        assertEquals("locked", client.systemAction("lock", telegramApproved = true).getOrThrow().status)
        assertEquals("/api/v1/system/lock", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"ok":true,"apps":["notepad",{"id":"calc","title":"Calculator"}]}"""))
        assertEquals(listOf("notepad", "calc"), client.listApps().getOrThrow())
        server.takeRequest()

        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        assertTrue(client.launchApp("calc", telegramApproved = true).getOrThrow().ok)
        assertEquals("/api/v1/apps/launch", server.takeRequest().path)
    }

    @Test
    fun policyAuditAndErrorMappingWork() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"policy":{"kill_switch_active":false,"default_approval_mode":"telegram_approval","tier_modes":{"tier_0_read":"paired_token","tier_2_privileged":"telegram_approval"},"telegram_approval_required":true,"allow_shell":true,"allow_files":true,"allow_input":false,"allow_screen_capture":true}}""",
            ),
        )
        val policy = client.fetchPolicy().getOrThrow()
        assertEquals(ApprovalMode.PAIRED_TOKEN, policy.tierModes[RemoteTier.TIER_0_READ])
        assertTrue(policy.allowShell)
        server.takeRequest()

        server.enqueue(
            MockResponse().setBody("""{"ok":true,"kill_switch_active":true,"default_approval_mode":"disabled"}"""),
        )
        assertTrue(client.updatePolicy(JSONObject().put("kill_switch_active", true)).getOrThrow().killSwitchActive)
        server.takeRequest()

        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"entries":[{"id":"e1","timestamp":"2026-01-01T00:00:00Z","action":"shell_exec","tier":"tier_2_privileged","decision":"allowed"}]}""",
            ),
        )
        val audit = client.fetchAuditLog(limit = 50).getOrThrow()
        assertEquals(RemoteTier.TIER_2_PRIVILEGED, audit.first().tier)
        assertEquals("/api/v1/audit?limit=50", server.takeRequest().path)

        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"ok":false,"error":"Invalid token"}"""))
        val unauth = client.fetchVitals().exceptionOrNull()
        assertTrue(unauth is RemoteError.Unauthorized)

        server.enqueue(
            MockResponse().setResponseCode(403).setBody(
                """{"ok":false,"blocked":true,"telegram_approval_required":true,"tier":"tier_2_privileged","status":"TELEGRAM_APPROVAL_REQUIRED"}""",
            ),
        )
        val tgErr = client.runShell("whoami").exceptionOrNull() as RemoteError.ApprovalRequired
        assertEquals(ApprovalMode.TELEGRAM_APPROVAL, tgErr.mode)
        assertEquals(RemoteTier.TIER_2_PRIVILEGED, tgErr.tier)

        server.enqueue(
            MockResponse().setResponseCode(403).setBody(
                """{"ok":false,"blocked":true,"local_approval_denied":true,"tier":"tier_1_interactive"}""",
            ),
        )
        val localErr = client.sendInput(RemoteInputEvent.tapPercent(0.5, 0.5)).exceptionOrNull() as RemoteError.ApprovalRequired
        assertEquals(ApprovalMode.LOCAL_PROMPT, localErr.mode)

        server.enqueue(
            MockResponse().setResponseCode(403).setBody(
                """{"ok":false,"kill_switch_active":true,"tier":"tier_1_interactive"}""",
            ),
        )
        val ksErr = client.sendInput(RemoteInputEvent.keyPress("ENTER")).exceptionOrNull()
        assertTrue(ksErr is RemoteError.KillSwitchActive)
    }
}
