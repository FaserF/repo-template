// SPDX-License-Identifier: MIT
package de.faserf.desktop.remote

import com.sun.net.httpserver.HttpExchange
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64

/**
 * Companion v2 REST route dispatcher (`/api/v1/remote/...`, `/api/v1/system/{action}`)
 * delegating directly to [RemoteToolExecutor] and [RemotePolicyEngine], plus a lightweight
 * RFC 6455 WebSocket upgrade and frame helper for `/ws/remote`.
 */
class RemoteCompanionBridge(
    val executor: RemoteToolExecutor,
    private val telegramApprovalVerifier: (HttpExchange, JSONObject) -> Boolean = { _, _ -> false },
) {
    val policyEngine: RemotePolicyEngine get() = executor.policyEngine

    /**
     * Dispatches Companion v2 REST paths. Returns `true` if the path matched and a response was sent.
     */
    fun handleHttpExchange(exchange: HttpExchange): Boolean {
        val path = exchange.requestURI.path.orEmpty().trimEnd('/')
        val method = exchange.requestMethod.uppercase()
        val caller = exchange.requestHeaders.getFirst("X-Remote-Caller")?.takeIf { it.isNotBlank() } ?: "companion-v2"

        if (path.startsWith(SYSTEM_PREFIX)) {
            val action = path.removePrefix(SYSTEM_PREFIX).trim('/')
            val body = if (method == "POST" || method == "PUT") readJsonBody(exchange) else JSONObject()
            val args = JSONObject(body.toString()).put("action", action)
            val result = executor.execute("System-Control-Tool", args, caller, telegramApprovalVerifier(exchange, args))
            sendResult(exchange, "system", result)
            return true
        }

        if (!path.startsWith(REMOTE_PREFIX)) return false
        val subPath = path.removePrefix(REMOTE_PREFIX).trim('/')
        val body = if (method == "POST" || method == "PUT" || method == "DELETE") readJsonBody(exchange) else readQueryParams(exchange)
        val approved = telegramApprovalVerifier(exchange, body)

        when (subPath) {
            "screenshot" -> sendResult(exchange, "screenshot", executor.execute("Screenshot-Tool", body, caller, approved))
            "windows" -> {
                val args = JSONObject(body.toString())
                if (!args.has("action")) args.put("action", if (method == "GET") "list" else "focus")
                sendResult(exchange, "windows", executor.execute("Window-Tool", args, caller, approved))
            }
            "processes" -> {
                val tool = if (method == "DELETE") "Process-Kill-Tool" else "Process-List-Tool"
                sendResult(exchange, "processes", executor.execute(tool, body, caller, approved))
            }
            "files" -> {
                val op = body.optString("op", if (method == "GET") "list" else if (method == "DELETE") "delete" else "write")
                val tool = when (op.lowercase()) {
                    "read" -> "File-Read-Tool"
                    "write" -> "File-Write-Tool"
                    "delete" -> "File-Delete-Tool"
                    else -> "File-List-Tool"
                }
                sendResult(exchange, "files", executor.execute(tool, body, caller, approved))
            }
            "shell" -> {
                val shell = body.optString("shell", "shell").lowercase()
                val tool = if (shell == "powershell") "Powershell-Tool" else "Shell-Tool"
                sendResult(exchange, "shell", executor.execute(tool, body, caller, approved))
            }
            "clipboard" -> {
                val args = JSONObject(body.toString())
                if (!args.has("action")) args.put("action", if (method == "GET") "get" else "set")
                sendResult(exchange, "clipboard", executor.execute("Clipboard-Tool", args, caller, approved))
            }
            "notify" -> sendResult(exchange, "notify", executor.execute("Notify-Tool", body, caller, approved))
            "input" -> {
                val tool = mapInputTool(body.optString("kind", ""))
                if (tool == null) {
                    sendJson(exchange, 400, envelope("input", false, error = "unsupported_input_kind").toString())
                } else {
                    sendResult(exchange, "input", executor.execute(tool, body, caller, approved))
                }
            }
            "policy" -> handlePolicy(exchange, method, body)
            "audit" -> {
                val arr = JSONArray()
                policyEngine.auditLog().forEach { arr.put(it.toJson()) }
                sendJson(exchange, 200, JSONObject().put("channel", "audit").put("ok", true).put("payload", arr).toString())
            }
            else -> return false
        }
        return true
    }

    private fun handlePolicy(exchange: HttpExchange, method: String, body: JSONObject) {
        if (method == "GET") {
            sendJson(exchange, 200, envelope("policy", true, policyEngine.config.toJson()).toString())
            return
        }
        if (method == "PUT" || method == "POST") {
            val updated = RemotePolicyConfig.fromJson(body, policyEngine.config)
            policyEngine.updateConfig(updated)
            sendJson(exchange, 200, envelope("policy", true, updated.toJson()).toString())
            return
        }
        sendJson(exchange, 405, envelope("policy", false, error = "method_not_allowed").toString())
    }

    /**
     * Handles a raw RFC 6455 WebSocket upgrade on `/ws/remote` for JSON input commands
     * and JPEG base64 frame pushes.
     */
    fun handleWsUpgrade(
        socket: Socket,
        headers: Map<String, String>,
        caller: String = "ws-remote",
        telegramApproved: Boolean = false,
        framePushProvider: (() -> ByteArray?)? = null,
    ) {
        val wsKey = headers.entries.firstOrNull { it.key.equals("Sec-WebSocket-Key", ignoreCase = true) }?.value?.trim()
            ?: return
        val accept = computeWsAcceptKey(wsKey)
        val out = socket.getOutputStream()
        val handshake = "HTTP/1.1 101 Switching Protocols\r\n" +
            "Upgrade: websocket\r\n" +
            "Connection: Upgrade\r\n" +
            "Sec-WebSocket-Accept: $accept\r\n\r\n"
        out.write(handshake.toByteArray(StandardCharsets.US_ASCII))
        out.flush()

        framePushProvider?.invoke()?.let { jpeg ->
            writeWsText(out, buildFrameMessage(jpeg, "jpeg").toString())
        }

        val input = socket.getInputStream()
        while (!socket.isClosed) {
            val msgText = readWsTextFrame(input) ?: break
            val msg = runCatching { JSONObject(msgText) }.getOrNull() ?: continue
            when (msg.optString("type", "")) {
                "ping" -> writeWsText(out, JSONObject().put("type", "pong").put("timestampIso", Instant.now().toString()).toString())
                "input" -> {
                    val cmd = msg.optJSONObject("command") ?: msg
                    val tool = mapInputTool(cmd.optString("kind", ""))
                    if (tool == null) {
                        writeWsText(out, JSONObject().put("type", "error").put("error", "unsupported_input_kind").toString())
                    } else {
                        val res = executor.execute(tool, cmd, caller, telegramApproved)
                        if (!res.ok) {
                            writeWsText(out, JSONObject().put("type", "error").put("error", res.error ?: "failed").toString())
                        } else {
                            framePushProvider?.invoke()?.let { jpeg ->
                                writeWsText(out, buildFrameMessage(jpeg, "jpeg").toString())
                            }
                        }
                    }
                }
                else -> writeWsText(out, JSONObject().put("type", "error").put("error", "unknown_ws_message_type").toString())
            }
        }
    }

    private fun mapInputTool(kind: String): String? = when (kind.lowercase()) {
        "click" -> "Click-Tool"
        "move" -> "Move-Tool"
        "drag" -> "Drag-Tool"
        "scroll" -> "Scroll-Tool"
        "type" -> "Type-Tool"
        "shortcut" -> "Shortcut-Tool"
        "key" -> "Key-Tool"
        else -> null
    }

    private fun sendResult(exchange: HttpExchange, channel: String, result: RemoteToolResult) {
        val status = when {
            result.ok -> 200
            result.error?.startsWith("policy_denied") == true -> 403
            else -> 400
        }
        sendJson(exchange, status, envelope(channel, result.ok, result.data, result.error).toString())
    }

    private fun envelope(channel: String, ok: Boolean, payload: JSONObject? = null, error: String? = null): JSONObject {
        val obj = JSONObject().put("channel", channel).put("ok", ok)
        if (payload != null) obj.put("payload", payload)
        if (!error.isNullOrBlank()) obj.put("error", error)
        return obj
    }

    private fun readQueryParams(exchange: HttpExchange): JSONObject {
        val rawQuery = exchange.requestURI.rawQuery.orEmpty()
        val obj = JSONObject()
        if (rawQuery.isBlank()) return obj
        for (pair in rawQuery.split('&')) {
            if (pair.isBlank()) continue
            val eq = pair.indexOf('=')
            val key = if (eq >= 0) pair.substring(0, eq) else pair
            val value = if (eq >= 0) pair.substring(eq + 1) else ""
            val decodedKey = URLDecoder.decode(key, StandardCharsets.UTF_8)
            val decodedValue = URLDecoder.decode(value, StandardCharsets.UTF_8)
            if (decodedKey.isNotBlank()) obj.put(decodedKey, decodedValue)
        }
        return obj
    }

    private fun readJsonBody(exchange: HttpExchange): JSONObject {
        val raw = runCatching {
            exchange.requestBody.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        }.getOrDefault("")
        if (raw.isBlank()) return JSONObject()
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun sendJson(exchange: HttpExchange, status: Int, json: String) {
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        exchange.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    companion object {
        const val REMOTE_PREFIX = "/api/v1/remote/"
        const val SYSTEM_PREFIX = "/api/v1/system/"
        private const val WS_MAGIC_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        fun computeWsAcceptKey(clientKey: String): String {
            val digest = MessageDigest.getInstance("SHA-1")
                .digest((clientKey + WS_MAGIC_GUID).toByteArray(StandardCharsets.US_ASCII))
            return Base64.getEncoder().encodeToString(digest)
        }

        fun buildFrameMessage(bytes: ByteArray, format: String = "jpeg"): JSONObject =
            JSONObject()
                .put("type", "frame")
                .put("format", format)
                .put("dataBase64", Base64.getEncoder().encodeToString(bytes))
                .put("timestampIso", Instant.now().toString())

        fun buildWsTextFrame(text: String): ByteArray {
            val payload = text.toByteArray(StandardCharsets.UTF_8)
            val out = ByteArrayOutputStream()
            out.write(0x81) // FIN + text frame
            when {
                payload.size < 126 -> out.write(payload.size)
                payload.size <= 0xFFFF -> {
                    out.write(126)
                    out.write((payload.size ushr 8) and 0xFF)
                    out.write(payload.size and 0xFF)
                }
                else -> {
                    out.write(127)
                    val len = payload.size.toLong()
                    for (shift in 56 downTo 0 step 8) {
                        out.write(((len ushr shift) and 0xFFL).toInt())
                    }
                }
            }
            out.write(payload)
            return out.toByteArray()
        }

        fun readWsTextFrame(input: InputStream): String? {
            val b0 = input.read()
            if (b0 < 0) return null
            val opcode = b0 and 0x0F
            if (opcode == 0x08) return null // close frame
            val b1 = input.read()
            if (b1 < 0) return null
            val masked = (b1 and 0x80) != 0
            var length = (b1 and 0x7F).toLong()
            if (length == 126L) {
                val hi = input.read()
                val lo = input.read()
                if (hi < 0 || lo < 0) return null
                length = ((hi shl 8) or lo).toLong()
            } else if (length == 127L) {
                length = 0L
                repeat(8) {
                    val b = input.read()
                    if (b < 0) return null
                    length = (length shl 8) or b.toLong()
                }
            }
            if (length < 0L || length > 16 * 1024 * 1024L) return null
            val mask = if (masked) ByteArray(4).also { if (!readFully(input, it)) return null } else null
            val payload = ByteArray(length.toInt())
            if (!readFully(input, payload)) return null
            if (mask != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                }
            }
            return String(payload, StandardCharsets.UTF_8)
        }

        private fun writeWsText(out: OutputStream, text: String) {
            out.write(buildWsTextFrame(text))
            out.flush()
        }

        private fun readFully(input: InputStream, dest: ByteArray): Boolean {
            var offset = 0
            while (offset < dest.size) {
                val read = input.read(dest, offset, dest.size - offset)
                if (read < 0) return false
                offset += read
            }
            return true
        }
    }
}
