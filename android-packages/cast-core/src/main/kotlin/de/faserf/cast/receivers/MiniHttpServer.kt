// SPDX-License-Identifier: MIT
package de.faserf.cast.receivers

import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicBoolean

/** Minimal HTTP/1.1 exchange backed purely by `java.net.Socket` (Android & JVM compatible). */
internal class MiniHttpExchange(
    val method: String,
    val path: String,
    private val headers: Map<String, String>,
    val body: ByteArray,
    private val out: OutputStream,
) {
    fun header(name: String): String = headers[name.lowercase()].orEmpty()

    fun send(
        status: Int,
        contentType: String? = null,
        body: ByteArray = ByteArray(0),
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        val reason = when (status) {
            200 -> "OK"
            201 -> "Created"
            400 -> "Bad Request"
            404 -> "Not Found"
            else -> "OK"
        }
        val sb = StringBuilder(256)
        sb.append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
        if (contentType != null) sb.append("Content-Type: ").append(contentType).append("\r\n")
        for ((k, v) in extraHeaders) sb.append(k).append(": ").append(v).append("\r\n")
        sb.append("Content-Length: ").append(body.size).append("\r\n")
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(StandardCharsets.ISO_8859_1))
        if (body.isNotEmpty()) out.write(body)
        out.flush()
    }
}

/** Tiny zero-dependency HTTP/1.1 server avoiding desktop-only `com.sun.net.httpserver.*`. */
internal class MiniHttpServer(
    port: Int,
    private val executor: ExecutorService,
) {
    private val running = AtomicBoolean(false)
    private val contexts = ConcurrentHashMap<String, (MiniHttpExchange) -> Unit>()
    private val serverSocket = ServerSocket(port, 32, InetAddress.getByName("0.0.0.0"))

    val localPort: Int get() = serverSocket.localPort

    fun createContext(path: String, handler: (MiniHttpExchange) -> Unit) {
        contexts[path] = handler
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        executor.execute {
            while (running.get()) {
                val client = try {
                    serverSocket.accept()
                } catch (_: Exception) {
                    break
                }
                executor.execute { handleClient(client) }
            }
        }
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket.close() }
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 10_000
            val input = BufferedInputStream(socket.getInputStream())
            val out = socket.getOutputStream()
            val headerBytes = readUntilHeaderEnd(input) ?: return
            val headerLines = headerBytes.toString(StandardCharsets.ISO_8859_1).split("\r\n")
            val requestParts = headerLines.firstOrNull()?.split(' ') ?: return
            if (requestParts.size < 2) return
            val method = requestParts[0].trim().uppercase()
            val path = requestParts[1].substringBefore('?')
            val headers = LinkedHashMap<String, String>()
            for (i in 1 until headerLines.size) {
                val line = headerLines[i]
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
            val contentLength = (headers["content-length"]?.toIntOrNull() ?: 0).coerceIn(0, MAX_BODY_BYTES)
            val body = ByteArray(contentLength)
            var readTotal = 0
            while (readTotal < contentLength) {
                val n = input.read(body, readTotal, contentLength - readTotal)
                if (n <= 0) break
                readTotal += n
            }
            val finalBody = if (readTotal == contentLength) body else body.copyOf(readTotal)
            val handler = contexts[path]
                ?: contexts.entries.filter { path.startsWith(it.key) }.maxByOrNull { it.key.length }?.value
            val exchange = MiniHttpExchange(method, path, headers, finalBody, out)
            if (handler != null) {
                handler(exchange)
            } else {
                exchange.send(404, "text/plain; charset=utf-8", "Not Found".toByteArray(StandardCharsets.UTF_8))
            }
        } catch (_: Exception) {
            // Connection closed or malformed request
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun readUntilHeaderEnd(input: BufferedInputStream): ByteArray? {
        val buf = java.io.ByteArrayOutputStream(512)
        var state = 0
        while (buf.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b < 0) return if (buf.size() > 0) buf.toByteArray() else null
            buf.write(b)
            state = when {
                state == 0 && b == '\r'.code -> 1
                state == 1 && b == '\n'.code -> 2
                state == 2 && b == '\r'.code -> 3
                state == 3 && b == '\n'.code -> return buf.toByteArray()
                b == '\r'.code -> 1
                else -> 0
            }
        }
        return buf.toByteArray()
    }

    companion object {
        private const val MAX_HEADER_BYTES = 16 * 1024
        private const val MAX_BODY_BYTES = 1024 * 1024
    }
}
