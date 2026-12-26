// SPDX-License-Identifier: MIT
package de.faserf.desktop.remote

import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

class WindowsRemoteAgentTest {
    @get:Rule
    val tempDir = TemporaryFolder()

    private val client: HttpClient = HttpClient.newHttpClient()

    private fun newExecutor(
        policy: RemotePolicyConfig = RemotePolicyConfig(),
        hooks: RemotePlatformHooks = RemotePlatformHooks(),
    ): RemoteToolExecutor = RemoteToolExecutor(RemotePolicyEngine(policy), hooks)

    @Test
    fun `policy engine enforces kill switch tier toggles approval modes and audit ring buffer`() {
        val now = Instant.parse("2026-12-26T00:00:00Z")
        val engine = RemotePolicyEngine(
            initialConfig = RemotePolicyConfig(
                enabled = true,
                tier0 = TierPolicy(enabled = true, approvalMode = ApprovalMode.PAIRED_TOKEN),
                tier1 = TierPolicy(enabled = true, approvalMode = ApprovalMode.LOCAL_PROMPT),
                tier2 = TierPolicy(enabled = true, approvalMode = ApprovalMode.TELEGRAM_APPROVAL),
            ),
            clock = { now },
            maxAuditEntries = 3,
        )

        assertTrue(engine.evaluate("alice", RemoteTier.TIER_0_READ, "Process-List-Tool").allowed)
        assertFalse(engine.evaluate("alice", RemoteTier.TIER_1_INTERACTIVE, "Click-Tool").allowed)
        assertTrue(
            engine.evaluate("alice", RemoteTier.TIER_1_INTERACTIVE, "Click-Tool") { _, _, _ -> true }.allowed,
        )
        assertFalse(
            engine.evaluate("alice", RemoteTier.TIER_1_INTERACTIVE, "Click-Tool") { _, _, _ -> false }.allowed,
        )
        val t2Denied = engine.evaluate("alice", RemoteTier.TIER_2_PRIVILEGED, "Shell-Tool", telegramApproved = false)
        assertFalse(t2Denied.allowed)
        assertEquals("telegram_approval_required", t2Denied.reason)
        assertTrue(engine.evaluate("alice", RemoteTier.TIER_2_PRIVILEGED, "Shell-Tool", telegramApproved = true).allowed)

        // Ring buffer caps at maxAuditEntries (3)
        assertEquals(3, engine.auditLog().size)
        assertEquals("Shell-Tool", engine.auditLog().last().action)

        // Master kill-switch blocks everything
        engine.updateConfig(engine.config.copy(enabled = false))
        val killDenied = engine.evaluate("alice", RemoteTier.TIER_0_READ, "State-Tool")
        assertFalse(killDenied.allowed)
        assertEquals("kill_switch_disabled", killDenied.reason)

        // Tier disabled and DISABLED approval mode
        engine.updateConfig(
            engine.config.copy(
                enabled = true,
                tier0 = TierPolicy(enabled = false, approvalMode = ApprovalMode.PAIRED_TOKEN),
                tier1 = TierPolicy(enabled = true, approvalMode = ApprovalMode.DISABLED),
            ),
        )
        assertEquals("tier_disabled", engine.evaluate("alice", RemoteTier.TIER_0_READ, "State-Tool").reason)
        assertEquals("approval_mode_disabled", engine.evaluate("alice", RemoteTier.TIER_1_INTERACTIVE, "Type-Tool").reason)
    }

    @Test
    fun `mcp server handles health cors auth initialize ping tools list and tools call`() {
        val executor = newExecutor(
            RemotePolicyConfig(
                tier0 = TierPolicy(true, ApprovalMode.PAIRED_TOKEN),
                tier2 = TierPolicy(true, ApprovalMode.TELEGRAM_APPROVAL),
            ),
        )
        val token = "test-secret-token"
        WindowsMcpServer(executor, bearerToken = token, host = "127.0.0.1", port = 0).use { server ->
            val port = server.start()
            val baseUrl = "http://127.0.0.1:$port"

            // Health liveness (unauthenticated)
            val healthResp = client.send(
                HttpRequest.newBuilder(URI.create("$baseUrl/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8),
            )
            assertEquals(200, healthResp.statusCode())
            val healthJson = JSONObject(healthResp.body())
            assertTrue(healthJson.getBoolean("ok"))
            assertEquals(WindowsMcpServer.SERVICE_NAME, healthJson.getString("service"))
            assertEquals(WindowsMcpServer.PROTOCOL_VERSION, healthJson.getString("protocol"))
            assertEquals(23, healthJson.getInt("tool_count"))

            // OPTIONS CORS preflight
            val optResp = client.send(
                HttpRequest.newBuilder(URI.create("$baseUrl/mcp")).method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8),
            )
            assertEquals(204, optResp.statusCode())
            assertEquals("*", optResp.headers().firstValue("Access-Control-Allow-Origin").orElse(""))

            // Unauthorized without Bearer token
            val unauthResp = postJson("$baseUrl/mcp", """{"jsonrpc":"2.0","id":1,"method":"ping"}""", null)
            assertEquals(401, unauthResp.statusCode())

            // Wrong token
            val wrongResp = postJson("$baseUrl/mcp", """{"jsonrpc":"2.0","id":1,"method":"ping"}""", "wrong")
            assertEquals(401, wrongResp.statusCode())

            // Initialize
            val initResp = postJson("$baseUrl/mcp", """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}""", token)
            assertEquals(200, initResp.statusCode())
            assertEquals(WindowsMcpServer.PROTOCOL_VERSION, initResp.headers().firstValue("MCP-Protocol-Version").orElse(""))
            assertTrue(initResp.headers().firstValue("Mcp-Session-Id").orElse("").isNotBlank())
            assertEquals(
                WindowsMcpServer.PROTOCOL_VERSION,
                JSONObject(initResp.body()).getJSONObject("result").getString("protocolVersion"),
            )

            // notifications/initialized
            val notifResp = postJson("$baseUrl/mcp", """{"jsonrpc":"2.0","method":"notifications/initialized"}""", token)
            assertEquals(202, notifResp.statusCode())

            // ping
            val pingResp = postJson("$baseUrl/mcp", """{"jsonrpc":"2.0","id":2,"method":"ping"}""", token)
            assertEquals(200, pingResp.statusCode())
            assertNotNull(JSONObject(pingResp.body()).getJSONObject("result"))

            // tools/list
            val listResp = postJson("$baseUrl/mcp", """{"jsonrpc":"2.0","id":3,"method":"tools/list"}""", token)
            assertEquals(200, listResp.statusCode())
            val toolsArr = JSONObject(listResp.body()).getJSONObject("result").getJSONArray("tools")
            assertEquals(23, toolsArr.length())

            // tools/call Wait-Tool
            val callBody = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 4)
                .put("method", "tools/call")
                .put("params", JSONObject().put("name", "Wait-Tool").put("arguments", JSONObject().put("duration_ms", 10)))
            val callResp = postJson("$baseUrl/mcp", callBody.toString(), token)
            assertEquals(200, callResp.statusCode())
            val callResult = JSONObject(callResp.body()).getJSONObject("result")
            assertFalse(callResult.getBoolean("isError"))
            val textJson = JSONObject(callResult.getJSONArray("content").getJSONObject(0).getString("text"))
            assertTrue(textJson.getBoolean("ok"))
            assertEquals(10L, textJson.getLong("waitedMs"))

            // tools/call denied Tier 2 without Telegram approval
            val t2Body = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", 5)
                .put("method", "tools/call")
                .put("params", JSONObject().put("name", "Shell-Tool").put("arguments", JSONObject().put("command", "echo hi")))
            val t2Resp = postJson("$baseUrl/mcp", t2Body.toString(), token)
            assertEquals(200, t2Resp.statusCode())
            assertTrue(JSONObject(t2Resp.body()).getJSONObject("result").getBoolean("isError"))
        }
    }

    @Test
    fun `file tools support full roundtrip and block traversal outside allowed roots`() {
        val root = tempDir.newFolder("allowed").toPath().toAbsolutePath().normalize()
        val outside = tempDir.newFile("outside.txt").toPath().toAbsolutePath().normalize()
        val executor = newExecutor(
            RemotePolicyConfig(
                tier0 = TierPolicy(true, ApprovalMode.PAIRED_TOKEN),
                tier2 = TierPolicy(true, ApprovalMode.PAIRED_TOKEN),
                allowedPaths = listOf(root.toString()),
            ),
        )
        val target = root.resolve("sub/note.txt")

        val writeRes = executor.execute(
            "File-Write-Tool",
            JSONObject().put("path", target.toString()).put("content", "hello utf8"),
        )
        assertTrue(writeRes.ok)
        assertTrue(Files.exists(target))

        val readRes = executor.execute("File-Read-Tool", JSONObject().put("path", target.toString()))
        assertTrue(readRes.ok)
        assertEquals("hello utf8", readRes.data.getString("content"))

        val listRes = executor.execute("File-List-Tool", JSONObject().put("path", target.parent.toString()))
        assertTrue(listRes.ok)
        assertEquals(1, listRes.data.getJSONArray("entries").length())

        val escapePath = root.resolve("../outside.txt").toString()
        val escapeRes = executor.execute("File-Read-Tool", JSONObject().put("path", escapePath))
        assertFalse(escapeRes.ok)
        assertTrue(escapeRes.error.orEmpty().contains("outside allowed roots"))
        assertFalse(executor.execute("File-Read-Tool", JSONObject().put("path", outside.toString())).ok)

        val delRes = executor.execute("File-Delete-Tool", JSONObject().put("path", target.toString()))
        assertTrue(delRes.ok)
        assertFalse(Files.exists(target))
    }

    @Test
    fun `shell tool reports exit code stdout and enforces timeout`() {
        val executor = newExecutor(
            RemotePolicyConfig(
                tier2 = TierPolicy(true, ApprovalMode.PAIRED_TOKEN),
                maxShellTimeoutSeconds = 10,
            ),
        )
        val okRes = executor.execute("Shell-Tool", JSONObject().put("command", "echo remote-ok"))
        assertTrue(okRes.ok)
        assertEquals(0, okRes.data.getInt("exitCode"))
        assertTrue(okRes.data.getString("stdout").contains("remote-ok"))

        val failCmd = if (RemoteRuntime.isWindows) "exit /b 7" else "exit 7"
        val failRes = executor.execute("Shell-Tool", JSONObject().put("command", failCmd))
        assertFalse(failRes.ok)
        assertEquals(7, failRes.data.getInt("exitCode"))

        val sleepCmd = if (RemoteRuntime.isWindows) "ping -n 6 127.0.0.1 >nul" else "sleep 5"
        val timeoutRes = executor.execute(
            "Shell-Tool",
            JSONObject().put("command", sleepCmd).put("timeoutSeconds", 1),
        )
        assertFalse(timeoutRes.ok)
        assertTrue(timeoutRes.data.getBoolean("timedOut"))
        assertEquals("timeout", timeoutRes.error)
    }

    @Test
    fun `hooks for clipboard toast and system vitals work cleanly`() {
        val clip = AtomicReference("initial")
        val notified = AtomicReference("")
        val executor = newExecutor(
            RemotePolicyConfig(tier2 = TierPolicy(true, ApprovalMode.PAIRED_TOKEN)),
            RemotePlatformHooks(
                clipboardGetter = { clip.get() },
                clipboardSetter = { text -> clip.set(text); true },
                toastNotifier = { title, body, _ -> notified.set("$title:$body"); true },
            ),
        )
        assertTrue(executor.execute("Clipboard-Tool", JSONObject().put("action", "set").put("text", "updated")).ok)
        val getClip = executor.execute("Clipboard-Tool", JSONObject().put("action", "get"))
        assertEquals("updated", getClip.data.getString("text"))

        assertTrue(executor.execute("Notify-Tool", JSONObject().put("title", "Hi").put("body", "World")).ok)
        assertEquals("Hi:World", notified.get())

        val vitals = executor.execute("System-Control-Tool", JSONObject().put("action", "vitals"))
        assertTrue(vitals.ok)
        assertTrue(vitals.data.getInt("availableProcessors") >= 1)
    }

    @Test
    fun `companion bridge routes rest endpoints and ws framing roundtrips`() {
        val clip = AtomicReference("bridge")
        val executor = newExecutor(
            RemotePolicyConfig(
                tier0 = TierPolicy(true, ApprovalMode.PAIRED_TOKEN),
                tier1 = TierPolicy(true, ApprovalMode.PAIRED_TOKEN),
                tier2 = TierPolicy(true, ApprovalMode.TELEGRAM_APPROVAL),
            ),
            RemotePlatformHooks(clipboardGetter = { clip.get() }),
        )
        val bridge = RemoteCompanionBridge(executor)
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        http.createContext("/") { ex ->
            if (!bridge.handleHttpExchange(ex)) {
                ex.sendResponseHeaders(404, -1L)
                ex.responseBody.close()
            }
        }
        http.start()
        try {
            val base = "http://127.0.0.1:${http.address.port}"
            val clipResp = client.send(
                HttpRequest.newBuilder(URI.create("$base/api/v1/remote/clipboard")).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8),
            )
            assertEquals(200, clipResp.statusCode())
            assertEquals("bridge", JSONObject(clipResp.body()).getJSONObject("payload").getString("text"))

            val shellDenied = postJson("$base/api/v1/remote/shell", """{"command":"echo hi"}""", null)
            assertEquals(403, shellDenied.statusCode())

            val policyResp = client.send(
                HttpRequest.newBuilder(URI.create("$base/api/v1/remote/policy")).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8),
            )
            assertEquals(200, policyResp.statusCode())

            val auditResp = client.send(
                HttpRequest.newBuilder(URI.create("$base/api/v1/remote/audit")).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8),
            )
            assertEquals(200, auditResp.statusCode())
            val auditArr: JSONArray = JSONObject(auditResp.body()).getJSONArray("payload")
            assertTrue(auditArr.length() >= 2)

            val vitalsDenied = client.send(
                HttpRequest.newBuilder(URI.create("$base/api/v1/system/vitals")).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8),
            )
            assertEquals(403, vitalsDenied.statusCode())
        } finally {
            http.stop(0)
        }

        // RFC 6455 accept key test vector
        assertEquals(
            "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=",
            RemoteCompanionBridge.computeWsAcceptKey("dGhlIHNhbXBsZSBub25jZQ=="),
        )
        val frame = RemoteCompanionBridge.buildWsTextFrame("""{"type":"ping"}""")
        val decoded = RemoteCompanionBridge.readWsTextFrame(ByteArrayInputStream(frame))
        assertEquals("""{"type":"ping"}""", decoded)
    }

    private fun postJson(url: String, body: String, token: String?): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create(url))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
        if (token != null) builder.header("Authorization", "Bearer $token")
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
    }
}
