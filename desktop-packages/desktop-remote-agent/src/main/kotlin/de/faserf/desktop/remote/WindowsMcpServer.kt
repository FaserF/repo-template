// SPDX-License-Identifier: MIT
package de.faserf.desktop.remote

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Streamable-HTTP MCP 2025-03-26 JSON-RPC 2.0 server (`windows-mcp` compatible).
 * Exposes [handleHttpExchange] so Companion servers (e.g. `:8765/mcp`) can mount it on one port.
 */
class WindowsMcpServer(
    val executor: RemoteToolExecutor,
    private val bearerToken: String,
    private val host: String = "0.0.0.0",
    private val port: Int = RemotePolicyConfig.DEFAULT_MCP_PORT,
    private val allowUnauthenticatedLoopback: Boolean = false,
    private val serverName: String = SERVICE_NAME,
    private val serverVersion: String = "1.0.0",
    private val telegramApprovalVerifier: (HttpExchange, JSONObject) -> Boolean = { _, _ -> false },
) : Closeable {
    private val expectedTokenBytes = bearerToken.toByteArray(StandardCharsets.UTF_8)
    private var server: HttpServer? = null
    private var pool: ExecutorService? = null

    @Volatile
    var boundPort: Int = -1
        private set

    fun start(): Int {
        if (server != null) return boundPort
        val httpServer = HttpServer.create(InetSocketAddress(host, port), 0)
        val exec = Executors.newFixedThreadPool(4) { r ->
            Thread(r, "faserf-windows-mcp").apply { isDaemon = true }
        }
        httpServer.executor = exec
        httpServer.createContext("/") { exchange -> handleHttpExchange(exchange) }
        httpServer.start()
        server = httpServer
        pool = exec
        boundPort = httpServer.address.port
        return boundPort
    }

    /** Reusable handler for standalone port (`:8000`) or mounted `/mcp` path on Companion server. */
    fun handleHttpExchange(exchange: HttpExchange) {
        addCorsHeaders(exchange)
        exchange.responseHeaders.set("MCP-Protocol-Version", PROTOCOL_VERSION)
        val method = exchange.requestMethod.uppercase()
        val path = exchange.requestURI.path.orEmpty()

        if (method == "OPTIONS") {
            exchange.sendResponseHeaders(204, -1L)
            exchange.responseBody.close()
            return
        }
        if (method == "GET" && (path == "/health" || path.endsWith("/health"))) {
            val health = JSONObject()
                .put("ok", true)
                .put("service", serverName)
                .put("protocol", PROTOCOL_VERSION)
                .put("tool_count", executor.tools.size)
            sendJson(exchange, 200, health.toString())
            return
        }
        if (!isAuthorized(exchange)) {
            sendJson(exchange, 401, jsonRpcError(JSONObject.NULL, -32001, "Unauthorized").toString())
            return
        }
        if (method == "DELETE") {
            exchange.sendResponseHeaders(204, -1L)
            exchange.responseBody.close()
            return
        }
        if (method != "POST") {
            sendJson(exchange, 405, jsonRpcError(JSONObject.NULL, -32600, "Use POST for MCP JSON-RPC").toString())
            return
        }

        val body = runCatching {
            exchange.requestBody.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        }.getOrElse {
            sendJson(exchange, 400, jsonRpcError(JSONObject.NULL, -32700, "Could not read request body").toString())
            return
        }

        val req = runCatching { JSONObject(body) }.getOrElse {
            sendJson(exchange, 400, jsonRpcError(JSONObject.NULL, -32700, "Parse error").toString())
            return
        }

        val rpcMethod = req.optString("method", "")
        val id = if (req.has("id")) req.opt("id") else JSONObject.NULL
        val isNotification = !req.has("id") || rpcMethod.startsWith("notifications/")

        val incomingSessionId = exchange.requestHeaders.getFirst("Mcp-Session-Id")?.takeIf { it.isNotBlank() }
        val sessionId = if (rpcMethod == "initialize" && incomingSessionId == null) {
            UUID.randomUUID().toString()
        } else {
            incomingSessionId
        }
        if (sessionId != null) exchange.responseHeaders.set("Mcp-Session-Id", sessionId)

        if (isNotification && (rpcMethod == "notifications/initialized" || rpcMethod.startsWith("notifications/"))) {
            exchange.sendResponseHeaders(202, -1L)
            exchange.responseBody.close()
            return
        }

        val response = dispatchRpc(exchange, rpcMethod, id, req.optJSONObject("params") ?: JSONObject())
        sendJson(exchange, 200, response.toString())
    }

    private fun dispatchRpc(exchange: HttpExchange, method: String, id: Any?, params: JSONObject): JSONObject {
        return when (method) {
            "initialize" -> jsonRpcResult(
                id,
                JSONObject()
                    .put("protocolVersion", PROTOCOL_VERSION)
                    .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
                    .put("serverInfo", JSONObject().put("name", serverName).put("version", serverVersion)),
            )
            "ping" -> jsonRpcResult(id, JSONObject())
            "tools/list" -> {
                val toolsArr = JSONArray()
                executor.tools.forEach { toolsArr.put(it.toMcpJson()) }
                jsonRpcResult(id, JSONObject().put("tools", toolsArr))
            }
            "tools/call" -> {
                val name = params.optString("name", "")
                if (name.isBlank()) return jsonRpcError(id, -32602, "Missing params.name")
                val args = params.optJSONObject("arguments") ?: JSONObject()
                val caller = exchange.requestHeaders.getFirst("X-Remote-Caller")?.takeIf { it.isNotBlank() } ?: "mcp"
                val telegramApproved = telegramApprovalVerifier(exchange, args)
                val result = executor.execute(
                    toolName = name,
                    args = args,
                    caller = caller,
                    telegramApproved = telegramApproved,
                )
                jsonRpcResult(id, result.toMcpContent())
            }
            else -> jsonRpcError(id, -32601, "Method not found: $method")
        }
    }

    private fun isAuthorized(exchange: HttpExchange): Boolean {
        if (allowUnauthenticatedLoopback && isLoopback(exchange)) return true
        val header = exchange.requestHeaders.getFirst("Authorization") ?: return false
        if (!header.startsWith("Bearer ", ignoreCase = false)) return false
        val provided = header.removePrefix("Bearer ").trim().toByteArray(StandardCharsets.UTF_8)
        return expectedTokenBytes.isNotEmpty() && MessageDigest.isEqual(expectedTokenBytes, provided)
    }

    private fun isLoopback(exchange: HttpExchange): Boolean =
        exchange.remoteAddress?.address?.isLoopbackAddress == true

    private fun addCorsHeaders(exchange: HttpExchange) {
        exchange.responseHeaders.set("Access-Control-Allow-Origin", "*")
        exchange.responseHeaders.set("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS")
        exchange.responseHeaders.set(
            "Access-Control-Allow-Headers",
            "Authorization, Content-Type, Mcp-Session-Id, MCP-Protocol-Version, X-Remote-Caller",
        )
        exchange.responseHeaders.set("Access-Control-Expose-Headers", "Mcp-Session-Id, MCP-Protocol-Version")
    }

    private fun sendJson(exchange: HttpExchange, status: Int, json: String) {
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        exchange.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    override fun close() {
        server?.stop(0)
        server = null
        pool?.shutdownNow()
        pool = null
        boundPort = -1
    }

    companion object {
        const val SERVICE_NAME = "faserf-windows-mcp"
        const val PROTOCOL_VERSION = "2025-03-26"

        private fun jsonRpcResult(id: Any?, result: JSONObject): JSONObject =
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", id ?: JSONObject.NULL)
                .put("result", result)

        private fun jsonRpcError(id: Any?, code: Int, message: String): JSONObject =
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", id ?: JSONObject.NULL)
                .put("error", JSONObject().put("code", code).put("message", message))
    }
}
