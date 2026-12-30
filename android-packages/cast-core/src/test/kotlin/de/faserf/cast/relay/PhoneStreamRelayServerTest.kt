// SPDX-License-Identifier: MIT
package de.faserf.cast.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

class PhoneStreamRelayServerTest {
    @Test
    fun relaysAuthenticatedRangeStreamWithoutLeakingUpstreamHeaders() {
        val payload = "0123456789ABCDEF".toByteArray(StandardCharsets.UTF_8)
        val seenUpstreamAuth = AtomicReference("")
        val upstreamSocket = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        val pool = Executors.newCachedThreadPool()
        pool.execute {
            while (!upstreamSocket.isClosed) {
                val sock = runCatching { upstreamSocket.accept() }.getOrNull() ?: break
                sock.use { s ->
                    val reader = BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1))
                    val reqLine = reader.readLine() ?: return@use
                    var range: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("X-Upstream-Secret:", ignoreCase = true)) {
                            seenUpstreamAuth.set(line.substringAfter(':').trim())
                        } else if (line.startsWith("Range:", ignoreCase = true)) {
                            range = line.substringAfter(':').trim()
                        }
                    }
                    val out = s.getOutputStream()
                    if (range != null && range.startsWith("bytes=")) {
                        val (startStr, endStr) = range.removePrefix("bytes=").split('-')
                        val start = startStr.toInt()
                        val end = endStr.toInt()
                        val slice = payload.copyOfRange(start, end + 1)
                        val hdr = "HTTP/1.1 206 Partial Content\r\nContent-Type: audio/mpeg\r\nContent-Range: bytes $start-$end/${payload.size}\r\nContent-Length: ${slice.size}\r\n\r\n"
                        out.write(hdr.toByteArray(StandardCharsets.ISO_8859_1))
                        out.write(slice)
                    } else if (reqLine.startsWith("GET ")) {
                        val hdr = "HTTP/1.1 200 OK\r\nContent-Type: audio/mpeg\r\nContent-Length: ${payload.size}\r\n\r\n"
                        out.write(hdr.toByteArray(StandardCharsets.ISO_8859_1))
                        out.write(payload)
                    }
                    out.flush()
                }
            }
        }

        var nowMs = 10_000L
        val relay = PhoneStreamRelayServer(clockMs = { nowMs })
        try {
            val relayPort = relay.start()
            assertTrue(relayPort > 0)
            val handle = relay.registerStream(
                RelayUpstreamSource(
                    upstreamUrl = "http://127.0.0.1:${upstreamSocket.localPort}/track.mp3",
                    upstreamHeaders = mapOf("X-Upstream-Secret" to "private-upstream-token"),
                    contentType = "audio/mpeg",
                    ttlMs = 5_000L,
                ),
            )

            // 1. Missing bearer -> 401
            val unauth = (URI(handle.relayUrl).toURL().openConnection() as HttpURLConnection).apply {
                connectTimeout = 3_000; readTimeout = 3_000
            }
            assertEquals(401, unauth.responseCode)
            unauth.disconnect()

            // 2. Wrong bearer -> 401
            val wrong = (URI(handle.relayUrl).toURL().openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer wrong-token")
            }
            assertEquals(401, wrong.responseCode)
            wrong.disconnect()

            // 3. Valid bearer + full GET
            val ok = (URI(handle.relayUrl).toURL().openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer ${handle.bearerToken}")
            }
            assertEquals(200, ok.responseCode)
            assertEquals("0123456789ABCDEF", ok.inputStream.bufferedReader().readText())
            assertEquals("private-upstream-token", seenUpstreamAuth.get())
            assertFalse(handle.relayUrl.contains("private-upstream-token"))
            assertFalse(ok.headerFields.values.flatten().any { it.contains("private-upstream-token") })
            ok.disconnect()

            // 4. Valid bearer + Range -> 206
            val partial = (URI(handle.relayUrl).toURL().openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer ${handle.bearerToken}")
                setRequestProperty("Range", "bytes=4-9")
            }
            assertEquals(206, partial.responseCode)
            assertEquals("456789", partial.inputStream.bufferedReader().readText())
            partial.disconnect()

            // 5. Expired -> 410
            nowMs = 20_000L
            val expired = (URI(handle.relayUrl).toURL().openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer ${handle.bearerToken}")
            }
            assertEquals(410, expired.responseCode)
            expired.disconnect()

            // 6. Revoked -> 404
            val handle2 = relay.registerStream(
                RelayUpstreamSource("http://127.0.0.1:${upstreamSocket.localPort}/track.mp3"),
            )
            relay.revokeStream(handle2.streamId)
            val revoked = (URI(handle2.relayUrl).toURL().openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer ${handle2.bearerToken}")
            }
            assertEquals(404, revoked.responseCode)
            revoked.disconnect()
        } finally {
            relay.stop()
            upstreamSocket.close()
            pool.shutdownNow()
        }
    }
}
