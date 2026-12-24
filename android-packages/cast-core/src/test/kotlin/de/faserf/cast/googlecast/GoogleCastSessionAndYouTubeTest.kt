package de.faserf.cast.googlecast

import com.sun.net.httpserver.HttpServer
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleCastSessionAndYouTubeTest {
    private fun writeFrame(out: OutputStream, dest: String, ns: String, json: JSONObject) {
        out.write(GoogleCastCodec.encodeFrame(GoogleCastCodec.CastMessageFrame("receiver-0", dest, ns, json.toString())))
        out.flush()
    }

    private fun readFrame(input: DataInputStream): GoogleCastCodec.CastMessageFrame {
        val len = input.readInt()
        val body = ByteArray(len)
        input.readFully(body)
        return GoogleCastCodec.decodeBody(body)
    }

    @Test
    fun googleCastSessionConfirmsMediaStatusDetectsLoadFailedAndHandlesControls() {
        val server = ServerSocket(0)
        val received = Collections.synchronizedList(mutableListOf<GoogleCastCodec.CastMessageFrame>())
        val pongSeen = AtomicBoolean(false)
        val exec = Executors.newSingleThreadExecutor()
        exec.execute {
            server.accept().use { sock ->
                val input = DataInputStream(sock.inputStream)
                val out = sock.outputStream
                while (!sock.isClosed) {
                    val frame = runCatching { readFrame(input) }.getOrNull() ?: break
                    received.add(frame)
                    if (frame.namespace == GoogleCastCodec.NS_HEARTBEAT && frame.payloadUtf8.contains("\"PONG\"")) {
                        pongSeen.set(true)
                        continue
                    }
                    if (frame.namespace == GoogleCastCodec.NS_RECEIVER) {
                        val json = JSONObject(frame.payloadUtf8)
                        if (json.optString("type") == "LAUNCH") {
                            val appId = json.getString("appId")
                            writeFrame(out, "sender-0", GoogleCastCodec.NS_HEARTBEAT, JSONObject().put("type", "PING"))
                            val status = JSONObject().put(
                                "type", "RECEIVER_STATUS",
                            ).put(
                                "status",
                                JSONObject().put(
                                    "applications",
                                    JSONArray().put(JSONObject().put("appId", appId).put("transportId", "app-tx-1")),
                                ),
                            )
                            writeFrame(out, "sender-0", GoogleCastCodec.NS_RECEIVER, status)
                        }
                    } else if (frame.namespace == GoogleCastCodec.NS_MEDIA) {
                        val json = JSONObject(frame.payloadUtf8)
                        when (json.optString("type")) {
                            "LOAD", "QUEUE_LOAD" -> {
                                val reqId = json.getInt("requestId")
                                val status = JSONObject()
                                    .put("type", "MEDIA_STATUS")
                                    .put("requestId", reqId)
                                    .put(
                                        "status",
                                        JSONArray().put(
                                            JSONObject()
                                                .put("mediaSessionId", 42)
                                                .put("playerState", "PLAYING")
                                                .put("currentTime", 12.5),
                                        ),
                                    )
                                writeFrame(out, "sender-0", GoogleCastCodec.NS_MEDIA, status)
                            }
                            "GET_STATUS" -> {
                                val status = JSONObject()
                                    .put("type", "MEDIA_STATUS")
                                    .put(
                                        "status",
                                        JSONArray().put(
                                            JSONObject()
                                                .put("mediaSessionId", 42)
                                                .put("playerState", "PAUSED")
                                                .put("currentTime", 20.0)
                                                .put("volume", JSONObject().put("level", 0.5).put("muted", false)),
                                        ),
                                    )
                                writeFrame(out, "sender-0", GoogleCastCodec.NS_MEDIA, status)
                            }
                        }
                    }
                }
            }
        }
        try {
            GoogleCastSession("127.0.0.1", server.localPort, { h, p, _ -> Socket(h, p) }).use { session ->
                assertTrue(session.connect().ok)
                assertTrue(session.launchApp("CUSTOM123", customNamespace = GoogleCastCodec.NS_HANDOFF).ok)
                val load = session.loadMedia("http://192.168.1.5/live.m3u8", "application/x-mpegURL", "Live TV", streamType = "LIVE")
                assertTrue(load.ok)
                assertEquals(42L, load.mediaSessionId)
                assertEquals("PLAYING", load.playerState)
                assertTrue(pongSeen.get())

                val queue = session.queueLoad(
                    listOf(CastQueueLoadItem("http://192.168.1.5/1.mp3", "audio/mpeg", "Song 1")),
                )
                assertTrue(queue.ok)
                assertTrue(session.pause().ok)
                assertTrue(session.play().ok)
                assertTrue(session.seek(20_000L).ok)
                assertTrue(session.setVolume(0.5f, muted = false).ok)
                assertTrue(session.stop().ok)
                val status = session.getStatus()
                assertEquals("PAUSED", status?.playerState)
                assertEquals(20_000L, status?.currentTimeMs)
                assertTrue(received.any { it.namespace == GoogleCastCodec.NS_HANDOFF })
                assertTrue(received.any { it.payloadUtf8.contains("\"streamType\":\"LIVE\"") })
            }
        } finally {
            server.close()
            exec.shutdownNow()
        }
    }

    @Test
    fun googleCastSessionReturnsFailureOnLoadFailedAndIdleError() {
        val server = ServerSocket(0)
        val exec = Executors.newSingleThreadExecutor()
        exec.execute {
            server.accept().use { sock ->
                val input = DataInputStream(sock.inputStream)
                val out = sock.outputStream
                var loadCount = 0
                while (!sock.isClosed) {
                    val frame = runCatching { readFrame(input) }.getOrNull() ?: break
                    if (frame.namespace == GoogleCastCodec.NS_RECEIVER && frame.payloadUtf8.contains("\"LAUNCH\"")) {
                        val status = JSONObject().put("type", "RECEIVER_STATUS").put(
                            "status",
                            JSONObject().put("applications", JSONArray().put(JSONObject().put("appId", "CC1AD845").put("transportId", "tx"))),
                        )
                        writeFrame(out, "sender-0", GoogleCastCodec.NS_RECEIVER, status)
                    } else if (frame.namespace == GoogleCastCodec.NS_MEDIA && frame.payloadUtf8.contains("\"LOAD\"")) {
                        loadCount++
                        val reqId = JSONObject(frame.payloadUtf8).getInt("requestId")
                        if (loadCount == 1) {
                            writeFrame(
                                out, "sender-0", GoogleCastCodec.NS_MEDIA,
                                JSONObject().put("type", "LOAD_FAILED").put("requestId", reqId).put("detailedErrorCode", 104),
                            )
                        } else {
                            writeFrame(
                                out, "sender-0", GoogleCastCodec.NS_MEDIA,
                                JSONObject().put("type", "MEDIA_STATUS").put("requestId", reqId).put(
                                    "status",
                                    JSONArray().put(JSONObject().put("playerState", "IDLE").put("idleReason", "ERROR")),
                                ),
                            )
                        }
                    }
                }
            }
        }
        try {
            GoogleCastSession("127.0.0.1", server.localPort, { h, p, _ -> Socket(h, p) }).use { session ->
                assertTrue(session.connect().ok)
                assertTrue(session.launchApp("CC1AD845").ok)
                val failed = session.loadMedia("http://192.168.1.5/bad.mp4", "video/mp4", "Bad")
                assertFalse(failed.ok)
                assertEquals("104", failed.errorCode)

                val idleErr = session.loadMedia("http://192.168.1.5/bad2.mp4", "video/mp4", "Bad 2")
                assertFalse(idleErr.ok)
                assertEquals("ERROR", idleErr.errorCode)
            }
        } finally {
            server.close()
            exec.shutdownNow()
        }
    }

    @Test
    fun youTubeCastClientFormatsMdxAndLoungeSetPlaylist() {
        val params = YouTubeCastClient.buildSetPlaylistParams("dQw4w9WgXcQ", startMs = 42_500L)
        assertEquals("setPlaylist", params["req0__sc"])
        assertEquals("dQw4w9WgXcQ", params["req0_videoId"])
        assertEquals("42.5", params["req0_currentTime"])

        val playlistBody = AtomicReference("")
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        http.createContext("/api/lounge/pairing/get_lounge_token_batch") { ex ->
            val resp = """{"screens":[{"screenId":"scr-1","loungeToken":"tok-1"}]}""".toByteArray()
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        http.createContext("/api/lounge/bc/bind") { ex ->
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val resp = if (ex.requestURI.query.contains("RID=0")) {
                """10\n[[0,["c","sid-99","",8]],[1,["S","gsess-77"]]]""".toByteArray()
            } else {
                playlistBody.set(body)
                "ok".toByteArray()
            }
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        http.start()

        val castServer = ServerSocket(0)
        val exec = Executors.newSingleThreadExecutor()
        exec.execute {
            castServer.accept().use { sock ->
                val input = DataInputStream(sock.inputStream)
                val out = sock.outputStream
                while (!sock.isClosed) {
                    val frame = runCatching { readFrame(input) }.getOrNull() ?: break
                    if (frame.namespace == GoogleCastCodec.NS_RECEIVER && frame.payloadUtf8.contains("\"233637DE\"")) {
                        val status = JSONObject().put("type", "RECEIVER_STATUS").put(
                            "status",
                            JSONObject().put("applications", JSONArray().put(JSONObject().put("appId", "233637DE").put("transportId", "yt-tx"))),
                        )
                        writeFrame(out, "sender-0", GoogleCastCodec.NS_RECEIVER, status)
                    } else if (frame.namespace == GoogleCastCodec.NS_YOUTUBE_MDX && frame.payloadUtf8.contains("getMdxSessionStatus")) {
                        writeFrame(
                            out, "sender-0", GoogleCastCodec.NS_YOUTUBE_MDX,
                            JSONObject().put("type", "mdxSessionStatus").put("data", JSONObject().put("screenId", "scr-1")),
                        )
                    }
                }
            }
        }

        try {
            val yt = YouTubeCastClient(
                loungeBaseUrl = "http://127.0.0.1:${http.address.port}/api/lounge",
                sessionFactory = { h, p -> GoogleCastSession(h, p, { ih, ip, _ -> Socket(ih, ip) }) },
            )
            val res = yt.castVideo("127.0.0.1", castServer.localPort, "dQw4w9WgXcQ", startMs = 15_000L)
            assertTrue("Expected YT success: $res", res.ok)
            assertEquals("scr-1", res.screenId)
            assertFalse(res.shouldFallbackToProxy)
            assertTrue(playlistBody.get().contains("req0_videoId=dQw4w9WgXcQ"))
            assertTrue(playlistBody.get().contains("req0_currentTime=15"))
        } finally {
            castServer.close()
            http.stop(0)
            exec.shutdownNow()
        }
    }
}
