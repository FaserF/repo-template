// SPDX-License-Identifier: MIT
package de.faserf.cast.receivers

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import java.io.Closeable
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Clean-room YouTube Lounge MDX receiver + local DIAL SSDP responder (`urn:dial-multiscreen-org:service:dial:1`).
 *
 * Allows the official YouTube phone app to discover this device over LAN (or pair via 12-digit TV Link code)
 * and cast videos/playlists/play/pause/seek/volume directly to Cevlon.
 */
class YouTubeLoungeReceiver(
    private val deviceName: String,
    private val screenId: String = UUID.randomUUID().toString(),
    private val callback: ExternalCastReceiverCallback,
    private val httpPort: Int = 0,
    private val enableSsdp: Boolean = true,
    private val enableCloudLounge: Boolean = true,
) : Closeable {
    private val running = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "yt-lounge-rx").apply { isDaemon = true }
    }
    private val httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()

    @Volatile private var httpServer: HttpServer? = null
    @Volatile private var ssdpSocket: MulticastSocket? = null
    @Volatile var boundPort: Int = 0
        private set
    @Volatile var currentPairingCode: String = ""
        private set
    @Volatile var activeLoungeToken: String = ""
        private set

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val srv = HttpServer.create(InetSocketAddress(InetAddress.getByName("0.0.0.0"), httpPort), 0)
        srv.executor = executor
        srv.createContext("/ssdp/device-desc.xml") { ex -> handleDeviceDesc(ex) }
        srv.createContext("/apps/YouTube") { ex -> handleDialYouTube(ex) }
        srv.start()
        httpServer = srv
        boundPort = srv.address.port

        if (enableSsdp) executor.execute(::runSsdpLoop)
        if (enableCloudLounge) executor.execute(::runLoungeLoop)
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        runCatching { ssdpSocket?.close() }
        runCatching { httpServer?.stop(0) }
        executor.shutdownNow()
    }

    private fun handleDeviceDesc(ex: HttpExchange) {
        val base = "http://${resolveLanIp()}:$boundPort"
        val xml = """
            <?xml version="1.0"?>
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <specVersion><major>1</major><minor>0</minor></specVersion>
              <device>
                <deviceType>urn:schemas-upnp-org:device:tvdevice:1</deviceType>
                <friendlyName>${xmlEscape(deviceName)}</friendlyName>
                <manufacturer>FaserF</manufacturer>
                <modelName>Cevlon TV Receiver</modelName>
                <UDN>uuid:$screenId</UDN>
              </device>
              <URLBase>$base</URLBase>
            </root>
        """.trimIndent()
        val bytes = xml.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "text/xml; charset=utf-8")
        ex.responseHeaders.set("Application-URL", "$base/apps/")
        ex.sendResponseHeaders(200, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun handleDialYouTube(ex: HttpExchange) {
        when (ex.requestMethod.uppercase()) {
            "POST" -> {
                val body = ex.requestBody.readBytes().toString(StandardCharsets.UTF_8)
                val videoId = extractQueryParam(body, "v")
                if (videoId.isNotBlank()) {
                    val startSec = extractQueryParam(body, "t").toLongOrNull() ?: 0L
                    callback.onExternalCastEvent(
                        IncomingExternalCastEvent.PlayYouTubeVideo(videoId = videoId, startSeconds = startSec),
                    )
                }
                val base = "http://${resolveLanIp()}:$boundPort"
                ex.responseHeaders.set("Location", "$base/apps/YouTube/run")
                ex.sendResponseHeaders(201, -1)
                ex.close()
            }
            "DELETE" -> {
                callback.onExternalCastEvent(IncomingExternalCastEvent.Stop("youtube_lounge"))
                ex.sendResponseHeaders(200, -1)
                ex.close()
            }
            else -> {
                val xml = """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <service xmlns="urn:dial-multiscreen-org:metadata-1-0" dialVer="2.2">
                      <name>YouTube</name>
                      <options allowStop="true"/>
                      <state>running</state>
                      <additionalData>
                        <screenId>${xmlEscape(screenId)}</screenId>
                      </additionalData>
                    </service>
                """.trimIndent()
                val bytes = xml.toByteArray(StandardCharsets.UTF_8)
                ex.responseHeaders.set("Content-Type", "text/xml; charset=utf-8")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
        }
    }

    private fun runSsdpLoop() {
        runCatching {
            val group = InetAddress.getByName(SSDP_MULTICAST_GROUP)
            val sock = MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(SSDP_PORT))
                joinGroup(InetSocketAddress(group, SSDP_PORT), null)
            }
            ssdpSocket = sock
            val buf = ByteArray(2048)
            while (running.get()) {
                val packet = DatagramPacket(buf, buf.size)
                sock.receive(packet)
                val msg = String(packet.data, 0, packet.length, StandardCharsets.UTF_8)
                if (msg.startsWith("M-SEARCH", ignoreCase = true) && msg.contains(DIAL_ST, ignoreCase = true)) {
                    val reply = buildSsdpResponse(
                        location = "http://${resolveLanIp()}:$boundPort/ssdp/device-desc.xml",
                        st = DIAL_ST,
                        usn = "uuid:$screenId::$DIAL_ST",
                    ).toByteArray(StandardCharsets.UTF_8)
                    sock.send(DatagramPacket(reply, reply.size, packet.address, packet.port))
                }
            }
        }
    }

    private fun runLoungeLoop() {
        val token = fetchLoungeToken() ?: return
        activeLoungeToken = token
        val code = fetchPairingCode(token)
        if (!code.isNullOrBlank()) {
            currentPairingCode = code
            callback.onExternalCastEvent(IncomingExternalCastEvent.PairingCodeUpdated(code))
        }
        val base = "https://www.youtube.com/api/lounge/bc/bind"
        val reqBody = "app=youtube-desktop&mdx-version=3&loungeIdToken=${enc(token)}&id=${enc(screenId)}&name=${enc(deviceName)}&TYPE=xmlhttp&VER=8"
        while (running.get()) {
            runCatching {
                val req = HttpRequest.newBuilder(URI.create("$base?device=LOUNGE_SCREEN&RID=1&CVER=1"))
                    .timeout(Duration.ofSeconds(45))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(reqBody))
                    .build()
                val resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                if (resp.statusCode() in 200..299) {
                    parseLoungeEvents(resp.body()).forEach(callback::onExternalCastEvent)
                }
            }
            if (running.get()) runCatching { Thread.sleep(2_000L) }
        }
    }

    private fun fetchLoungeToken(): String? = runCatching {
        val req = HttpRequest.newBuilder(URI.create("https://www.youtube.com/api/lounge/pairing/get_lounge_token_batch"))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString("screen_ids=${enc(screenId)}"))
            .build()
        val resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
        val json = org.json.JSONObject(resp.body())
        json.optJSONArray("screens")?.optJSONObject(0)?.optString("loungeToken")?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun fetchPairingCode(loungeToken: String): String? = runCatching {
        val req = HttpRequest.newBuilder(URI.create("https://www.youtube.com/api/lounge/pairing/get_pairing_code"))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString("access_type=permanent&app=youtube-desktop&lounge_token=${enc(loungeToken)}&screen_id=${enc(screenId)}&screen_name=${enc(deviceName)}"))
            .build()
        val resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
        resp.body().trim().takeIf { it.length in 6..16 }
    }.getOrNull()

    companion object {
        const val SSDP_MULTICAST_GROUP = "239.255.255.250"
        const val SSDP_PORT = 1900
        const val DIAL_ST = "urn:dial-multiscreen-org:service:dial:1"

        internal fun buildSsdpResponse(location: String, st: String, usn: String): String =
            "HTTP/1.1 200 OK\r\n" +
                "CACHE-CONTROL: max-age=1800\r\n" +
                "EXT:\r\n" +
                "LOCATION: $location\r\n" +
                "SERVER: Linux/6.0 UPnP/1.1 Cevlon/1.0\r\n" +
                "ST: $st\r\n" +
                "USN: $usn\r\n\r\n"

        /** Parses chunked YouTube Lounge `bc/bind` JSON command arrays into typed cast events. */
        internal fun parseLoungeEvents(raw: String): List<IncomingExternalCastEvent> {
            val events = mutableListOf<IncomingExternalCastEvent>()
            val start = raw.indexOf('[')
            if (start < 0) return events
            val payload = raw.substring(start).trim()
            val arr = runCatching { JSONArray(payload) }.getOrNull() ?: return events
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONArray(i) ?: continue
                val cmdTuple = entry.optJSONArray(1) ?: continue
                val cmd = cmdTuple.optString(0)
                val args = cmdTuple.optJSONObject(1)
                when (cmd) {
                    "setPlaylist" -> {
                        val videoId = args?.optString("videoId").orEmpty()
                        if (videoId.isNotBlank()) {
                            events += IncomingExternalCastEvent.PlayYouTubeVideo(
                                videoId = videoId,
                                listId = args?.optString("listId").orEmpty(),
                                startSeconds = args?.optString("currentTime")?.toDoubleOrNull()?.toLong() ?: 0L,
                            )
                        }
                    }
                    "play" -> events += IncomingExternalCastEvent.Play("youtube_lounge")
                    "pause" -> events += IncomingExternalCastEvent.Pause("youtube_lounge")
                    "stopVideo" -> events += IncomingExternalCastEvent.Stop("youtube_lounge")
                    "seekTo" -> {
                        val ms = (args?.optString("newTime")?.toDoubleOrNull() ?: 0.0) * 1000.0
                        events += IncomingExternalCastEvent.SeekMs("youtube_lounge", ms.toLong().coerceAtLeast(0L))
                    }
                    "setVolume" -> {
                        val vol = args?.optString("volume")?.toIntOrNull() ?: continue
                        events += IncomingExternalCastEvent.SetVolume("youtube_lounge", vol.coerceIn(0, 100))
                    }
                }
            }
            return events
        }

        private fun extractQueryParam(body: String, key: String): String =
            body.split('&')
                .firstOrNull { it.startsWith("$key=") }
                ?.substringAfter('=')
                ?.let { runCatching { java.net.URLDecoder.decode(it, StandardCharsets.UTF_8) }.getOrDefault(it) }
                .orEmpty()

        private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

        private fun xmlEscape(value: String): String = value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

        private fun resolveLanIp(): String = runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.asSequence() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLinkLocalAddress }
                ?.hostAddress
        }.getOrNull() ?: "127.0.0.1"
    }
}
