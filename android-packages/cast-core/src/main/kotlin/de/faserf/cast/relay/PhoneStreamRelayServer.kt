// SPDX-License-Identifier: MIT
package de.faserf.cast.relay

import de.faserf.cast.crypto.CastCrypto
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Handle returned when a Phone-authenticated stream is registered for local LAN relay. */
data class RelayStreamHandle(
    val streamId: String,
    val relayUrl: String,
    val bearerToken: String,
    val expiresAtEpochMs: Long,
)

/** Upstream media URL and private auth headers kept strictly on the Phone sender. */
data class RelayUpstreamSource(
    val upstreamUrl: String,
    val upstreamHeaders: Map<String, String> = emptyMap(),
    val contentType: String = "application/octet-stream",
    val ttlMs: Long = DEFAULT_TTL_MS,
) {
    companion object {
        const val DEFAULT_TTL_MS: Long = 3_600_000L
    }
}

/**
 * Pure-JVM, LAN-only authenticated HTTP range-request proxy allowing a Phone to relay
 * provider-authenticated audio/video streams to a paired TV without mirroring credentials
 * or cookies to the TV or any server.
 *
 * Security invariants:
 * - Requires constant-time `Authorization: Bearer <ephemeral-256-bit-token>`.
 * - Drops clients outside loopback / RFC1918 / link-local / CGNAT / ULA IPv6 ranges.
 * - Never exposes upstream auth headers or cookies in relay URLs or response headers.
 */
class PhoneStreamRelayServer(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val allowAllLanSubnets: Boolean = false,
) : Closeable {
    private val running = AtomicBoolean(false)
    private val streams = ConcurrentHashMap<String, RelayUpstreamSource>()
    private val expiries = ConcurrentHashMap<String, Long>()
    private var serverSocket: ServerSocket? = null
    private var executor: ExecutorService? = null
    @Volatile private var boundPort: Int = -1
    @Volatile private var sessionToken: String = ""
    @Volatile private var sessionTokenBytes: ByteArray = ByteArray(0)

    val port: Int get() = boundPort
    val bearerToken: String get() = sessionToken

    fun start(bindAddress: InetAddress = InetAddress.getLoopbackAddress(), port: Int = 0): Int {
        if (running.compareAndSet(false, true)) {
            val tokenBytes = CastCrypto.randomBytes(32)
            val token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes)
            sessionToken = token
            sessionTokenBytes = token.toByteArray(StandardCharsets.UTF_8)
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(bindAddress, port))
            serverSocket = ss
            boundPort = ss.localPort
            val pool = Executors.newCachedThreadPool { r ->
                Thread(r, "faserf-lan-relay").apply { isDaemon = true }
            }
            executor = pool
            pool.execute { acceptLoop(ss, pool) }
        }
        return boundPort
    }

    fun registerStream(
        source: RelayUpstreamSource,
        advertisedHost: String = serverSocket?.inetAddress?.hostAddress ?: "127.0.0.1",
    ): RelayStreamHandle {
        check(running.get() && boundPort > 0) { "PhoneStreamRelayServer must be started before registering streams" }
        val streamId = Base64.getUrlEncoder().withoutPadding().encodeToString(CastCrypto.randomBytes(16))
        val expiresAt = clockMs() + source.ttlMs.coerceAtLeast(1_000L)
        streams[streamId] = source
        expiries[streamId] = expiresAt
        val hostFmt = if (advertisedHost.contains(':') && !advertisedHost.startsWith("[")) "[$advertisedHost]" else advertisedHost
        return RelayStreamHandle(
            streamId = streamId,
            relayUrl = "http://$hostFmt:$boundPort/relay/$streamId",
            bearerToken = sessionToken,
            expiresAtEpochMs = expiresAt,
        )
    }

    fun revokeStream(streamId: String) {
        streams.remove(streamId)
        expiries.remove(streamId)
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        streams.clear()
        expiries.clear()
        sessionToken = ""
        sessionTokenBytes = ByteArray(0)
        runCatching { serverSocket?.close() }
        serverSocket = null
        boundPort = -1
        executor?.shutdownNow()
        executor = null
    }

    override fun close() = stop()

    private fun acceptLoop(ss: ServerSocket, pool: ExecutorService) {
        while (running.get() && !ss.isClosed) {
            val client = runCatching { ss.accept() }.getOrNull() ?: break
            pool.execute { client.use(::handleClient) }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.soTimeout = 15_000
        val remote = socket.inetAddress
        val out = BufferedOutputStream(socket.getOutputStream())
        if (remote == null || (!allowAllLanSubnets && !isPrivateOrLocalAddress(remote))) {
            writeStatus(out, 403, "Forbidden", "LAN only")
            return
        }
        val reader = BufferedInputStream(socket.getInputStream())
        val requestLine = readAsciiLine(reader) ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 2) {
            writeStatus(out, 400, "Bad Request", "Malformed request line")
            return
        }
        val method = parts[0].uppercase()
        val rawPath = parts[1].substringBefore('?')
        val headers = HashMap<String, String>()
        while (true) {
            val line = readAsciiLine(reader) ?: break
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
        }
        if (method != "GET" && method != "HEAD") {
            writeStatus(out, 405, "Method Not Allowed", "Only GET and HEAD supported")
            return
        }
        if (!isAuthorized(headers["authorization"])) {
            writeStatus(out, 401, "Unauthorized", "Missing or invalid relay bearer token")
            return
        }
        val streamId = rawPath.removePrefix("/relay/").takeIf { rawPath.startsWith("/relay/") && it.isNotBlank() }
        val source = streamId?.let(streams::get)
        if (streamId == null || source == null) {
            writeStatus(out, 404, "Not Found", "Unknown stream")
            return
        }
        val expiry = expiries[streamId] ?: 0L
        if (clockMs() >= expiry) {
            revokeStream(streamId)
            writeStatus(out, 410, "Gone", "Stream handle expired")
            return
        }
        proxyUpstream(method, source, headers["range"], out)
    }

    private fun proxyUpstream(
        method: String,
        source: RelayUpstreamSource,
        rangeHeader: String?,
        clientOut: BufferedOutputStream,
    ) {
        val conn = runCatching {
            (URI(source.upstreamUrl).toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 8_000
                readTimeout = 20_000
                requestMethod = method
                source.upstreamHeaders.forEach { (k, v) ->
                    if (k.isNotBlank() && v.isNotBlank()) setRequestProperty(k, v)
                }
                if (!rangeHeader.isNullOrBlank()) setRequestProperty("Range", rangeHeader)
            }
        }.getOrElse {
            writeStatus(clientOut, 502, "Bad Gateway", "Upstream connection failed")
            return
        }
        try {
            val code = conn.responseCode
            val statusMsg = conn.responseMessage?.takeIf { it.isNotBlank() } ?: defaultReason(code)
            val contentType = conn.contentType?.takeIf { it.isNotBlank() } ?: source.contentType
            val contentLength = conn.contentLengthLong
            val contentRange = conn.getHeaderField("Content-Range")
            val acceptRanges = conn.getHeaderField("Accept-Ranges") ?: "bytes"
            val hdr = buildString {
                append("HTTP/1.1 ").append(code).append(' ').append(statusMsg).append("\r\n")
                append("Content-Type: ").append(contentType).append("\r\n")
                append("Accept-Ranges: ").append(acceptRanges).append("\r\n")
                if (!contentRange.isNullOrBlank()) append("Content-Range: ").append(contentRange).append("\r\n")
                if (contentLength >= 0L) append("Content-Length: ").append(contentLength).append("\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }
            clientOut.write(hdr.toByteArray(StandardCharsets.ISO_8859_1))
            if (method != "HEAD") {
                val upstreamStream = if (code in 200..299) conn.inputStream else conn.errorStream
                upstreamStream?.use { input ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        clientOut.write(buf, 0, read)
                    }
                }
            }
            clientOut.flush()
        } catch (_: Exception) {
            // Client closed early (e.g., seek abort) — safe to drop socket cleanly.
        } finally {
            conn.disconnect()
        }
    }

    private fun isAuthorized(authHeader: String?): Boolean {
        val raw = authHeader?.trim().orEmpty()
        if (!raw.startsWith("Bearer ", ignoreCase = true)) return false
        val provided = raw.substring(7).trim().toByteArray(StandardCharsets.UTF_8)
        val expected = sessionTokenBytes
        return expected.isNotEmpty() && MessageDigest.isEqual(expected, provided)
    }

    private fun writeStatus(out: BufferedOutputStream, code: Int, reason: String, body: String) {
        val payload = body.toByteArray(StandardCharsets.UTF_8)
        val header = "HTTP/1.1 $code $reason\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
        out.write(header.toByteArray(StandardCharsets.ISO_8859_1))
        out.write(payload)
        out.flush()
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > 8192) return null
        }
        return sb.toString()
    }

    private fun defaultReason(code: Int): String = when (code) {
        200 -> "OK"
        206 -> "Partial Content"
        404 -> "Not Found"
        else -> "Status"
    }

    companion object {
        fun isPrivateOrLocalAddress(addr: InetAddress): Boolean {
            if (addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isSiteLocalAddress) return true
            val bytes = addr.address
            if (bytes.size == 4) {
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                if (b0 == 100 && b1 in 64..127) return true // CGNAT / Tailscale
            } else if (bytes.size == 16) {
                val b0 = bytes[0].toInt() and 0xFF
                if ((b0 and 0xFE) == 0xFC) return true // IPv6 ULA fc00::/7
            }
            return false
        }
    }
}
