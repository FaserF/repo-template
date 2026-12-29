// SPDX-License-Identifier: MIT
package de.faserf.cast.receivers

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * SmartTube-style official YouTube Lounge MDX v3 receiver + local DIAL SSDP responder.
 *
 * Supports:
 * - Official 12-digit **Link with TV Code** remote pairing (`generate_screen_id` + `get_pairing_code`),
 * - Persistent `screenId` across restarts via [onScreenIdAllocated],
 * - Full 2-phase `bc/bind` long-poll stream (`setPlaylist`, `addVideo`, `insertVideo`, `removeVideo`,
 *   `play`, `pause`, `stopVideo`, `next`, `previous`, `seekTo`, `setVolume`, `setPlaybackQuality`,
 *   `setSubtitlesTrack`, `loungeStatus`, `remoteConnected`, `remoteDisconnected`),
 * - Live state feedback (`publishPlaybackState`) back to paired official YouTube phone apps,
 * - LAN DIAL `/apps/YouTube` direct launch & `pairingCode=` auto-registration.
 */
class YouTubeLoungeReceiver(
    private val deviceName: String,
    initialScreenId: String = "",
    private val callback: ExternalCastReceiverCallback,
    private val httpPort: Int = 0,
    private val enableSsdp: Boolean = true,
    private val enableCloudLounge: Boolean = true,
    private val onScreenIdAllocated: (String) -> Unit = {},
) : Closeable {
    private val running = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "yt-lounge-rx").apply { isDaemon = true }
    }
    private val httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()
    private val ridCounter = AtomicInteger(2)

    @Volatile private var httpServer: HttpServer? = null
    @Volatile private var ssdpSocket: MulticastSocket? = null
    @Volatile var boundPort: Int = 0
        private set
    @Volatile var screenId: String = initialScreenId.trim()
        private set
    @Volatile var currentPairingCode: String = ""
        private set
    @Volatile var activeLoungeToken: String = ""
        private set
    @Volatile private var activeSid: String = ""
    @Volatile private var activeGsessionId: String = ""
    @Volatile var status: YouTubeLoungeStatus = YouTubeLoungeStatus(screenId = screenId)
        private set

    fun start() {
        if (!running.compareAndSet(false, true)) return
        if (screenId.isBlank()) {
            screenId = UUID.randomUUID().toString()
        }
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

    /** Generates or refreshes the official 12-digit YouTube TV link code (`XXX XXX XXX XXX`). */
    fun refreshPairingCode(): String? {
        ensureScreenIdAllocated()
        val token = activeLoungeToken.ifBlank { fetchLoungeToken().orEmpty() }
        if (token.isBlank()) return null
        activeLoungeToken = token
        val code = fetchPairingCode(token) ?: return null
        val formatted = YouTubeLoungeProtocol.formatPairingCode(code)
        currentPairingCode = formatted
        status = status.copy(pairingCode = formatted, screenId = screenId, lastError = "")
        callback.onExternalCastEvent(IncomingExternalCastEvent.PairingCodeUpdated(formatted))
        return formatted
    }

    /** Unlinks all previously paired YouTube phone apps by allocating a fresh `screenId`. */
    fun resetAndUnlinkAll(): String? {
        activeLoungeToken = ""
        activeSid = ""
        activeGsessionId = ""
        currentPairingCode = ""
        val fresh = generateOfficialScreenId() ?: UUID.randomUUID().toString()
        screenId = fresh
        onScreenIdAllocated(fresh)
        status = YouTubeLoungeStatus(screenId = fresh, pairedClients = emptyList(), connected = false)
        callback.onExternalCastEvent(IncomingExternalCastEvent.RemoteClientsUpdated("youtube_lounge", emptyList()))
        return refreshPairingCode()
    }

    /** Publishes live playback state back to paired official YouTube phone apps via `bc/bind`. */
    fun publishPlaybackState(state: ExternalCastPlaybackState) {
        val sid = activeSid
        val gsession = activeGsessionId
        if (!running.get() || sid.isBlank() || gsession.isBlank()) return
        executor.execute {
            runCatching {
                val url = "$BIND_URL?device=LOUNGE_SCREEN&RID=${ridCounter.incrementAndGet()}&SID=${YouTubeLoungeProtocol.enc(sid)}&gsessionid=${YouTubeLoungeProtocol.enc(gsession)}&CVER=1&VER=8"
                val stateBody = YouTubeLoungeProtocol.buildStateChangePayload(state)
                postForm(url, stateBody)
                val volUrl = "$BIND_URL?device=LOUNGE_SCREEN&RID=${ridCounter.incrementAndGet()}&SID=${YouTubeLoungeProtocol.enc(sid)}&gsessionid=${YouTubeLoungeProtocol.enc(gsession)}&CVER=1&VER=8"
                postForm(volUrl, YouTubeLoungeProtocol.buildVolumeChangedPayload(state.volumePercent, state.muted))
            }
        }
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        status = status.copy(connected = false)
        runCatching { ssdpSocket?.close() }
        runCatching { httpServer?.stop(0) }
        executor.shutdownNow()
    }

    private fun ensureScreenIdAllocated() {
        if (screenId.isNotBlank()) return
        val official = generateOfficialScreenId() ?: UUID.randomUUID().toString()
        screenId = official
        onScreenIdAllocated(official)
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
                val pairingCode = YouTubeLoungeProtocol.extractQueryParam(body, "pairingCode")
                if (pairingCode.isNotBlank()) {
                    executor.execute { registerDialPairingCode(pairingCode) }
                }
                val videoId = YouTubeLoungeProtocol.extractQueryParam(body, "v")
                if (videoId.isNotBlank()) {
                    val startSec = YouTubeLoungeProtocol.extractQueryParam(body, "t").toLongOrNull() ?: 0L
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
        ensureScreenIdAllocated()
        while (running.get()) {
            val ok = runCatching {
                val token = activeLoungeToken.ifBlank { fetchLoungeToken().orEmpty() }
                if (token.isBlank()) {
                    status = status.copy(connected = false, lastError = "Unable to obtain YouTube lounge token")
                    return@runCatching false
                }
                activeLoungeToken = token
                if (currentPairingCode.isBlank()) refreshPairingCode()

                val bindBody = "app=youtube-desktop&mdx-version=3&loungeIdToken=${YouTubeLoungeProtocol.enc(token)}" +
                    "&id=${YouTubeLoungeProtocol.enc(screenId)}&name=${YouTubeLoungeProtocol.enc(deviceName)}" +
                    "&theme=cl&capabilities=dsp,mic,pas,dpa,ntb,que&TYPE=xmlhttp&VER=8"
                val phase1 = postForm("$BIND_URL?device=LOUNGE_SCREEN&RID=0&CVER=1&VER=8", bindBody)
                val tokens = YouTubeLoungeProtocol.extractSessionIds(phase1)
                if (tokens == null) {
                    status = status.copy(connected = false, lastError = "Missing YouTube Lounge SID/gsessionid")
                    return@runCatching false
                }
                activeSid = tokens.sid
                activeGsessionId = tokens.gsessionId
                status = status.copy(connected = true, screenId = screenId, lastError = "")
                dispatchRawLounge(phase1)
                var aid = YouTubeLoungeProtocol.extractMaxAid(phase1, 0L)

                while (running.get()) {
                    val rpcUrl = "$BIND_URL?device=LOUNGE_SCREEN&RID=rpc&SID=${YouTubeLoungeProtocol.enc(tokens.sid)}" +
                        "&gsessionid=${YouTubeLoungeProtocol.enc(tokens.gsessionId)}&CI=0&TYPE=xmlhttp&AID=$aid&VER=8"
                    val req = HttpRequest.newBuilder(URI.create(rpcUrl))
                        .timeout(Duration.ofSeconds(65))
                        .GET()
                        .build()
                    val resp = httpClient.send(req, HttpResponse.BodyHandlers.ofLines())
                    if (resp.statusCode() !in 200..299) break
                    val chunk = StringBuilder()
                    resp.body().use { lines ->
                        lines.forEach { line ->
                            chunk.append(line).append('\n')
                            if (line.trim().endsWith("]")) {
                                val text = chunk.toString()
                                chunk.clear()
                                aid = YouTubeLoungeProtocol.extractMaxAid(text, aid)
                                dispatchRawLounge(text)
                            }
                        }
                    }
                    if (chunk.isNotEmpty()) {
                        val rem = chunk.toString()
                        aid = YouTubeLoungeProtocol.extractMaxAid(rem, aid)
                        dispatchRawLounge(rem)
                    }
                }
                true
            }.onFailure { err ->
                status = status.copy(connected = false, lastError = err.message.orEmpty())
            }.getOrDefault(false)
            if (!ok && running.get()) runCatching { Thread.sleep(3_000L) }
            else if (running.get()) runCatching { Thread.sleep(1_000L) }
        }
    }

    private fun dispatchRawLounge(raw: String) {
        for (ev in YouTubeLoungeProtocol.parseLoungeEvents(raw)) {
            if (ev is IncomingExternalCastEvent.RemoteClientsUpdated) {
                status = status.copy(pairedClients = ev.clientNames)
            }
            callback.onExternalCastEvent(ev)
        }
    }

    private fun generateOfficialScreenId(): String? = runCatching {
        val req = HttpRequest.newBuilder(URI.create("https://www.youtube.com/api/lounge/pairing/generate_screen_id"))
            .timeout(Duration.ofSeconds(10))
            .GET()
            .build()
        val resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
        resp.body().trim().takeIf { resp.statusCode() in 200..299 && it.isNotBlank() }
    }.getOrNull()

    private fun fetchLoungeToken(): String? = runCatching {
        val body = postForm(
            "https://www.youtube.com/api/lounge/pairing/get_lounge_token_batch",
            "screen_ids=${YouTubeLoungeProtocol.enc(screenId)}",
        )
        YouTubeLoungeProtocol.parseLoungeToken(body)
    }.getOrNull()

    private fun fetchPairingCode(loungeToken: String): String? = runCatching {
        val body = postForm(
            "https://www.youtube.com/api/lounge/pairing/get_pairing_code",
            "access_type=permanent&app=youtube-desktop&lounge_token=${YouTubeLoungeProtocol.enc(loungeToken)}" +
                "&screen_id=${YouTubeLoungeProtocol.enc(screenId)}&screen_name=${YouTubeLoungeProtocol.enc(deviceName)}",
        )
        body.trim().takeIf { it.length in 6..20 }
    }.getOrNull()

    private fun registerDialPairingCode(pairingCode: String) {
        val token = activeLoungeToken.ifBlank { fetchLoungeToken().orEmpty() }
        if (token.isBlank()) return
        runCatching {
            postForm(
                "https://www.youtube.com/api/lounge/pairing/register_pairing_code",
                "access_type=permanent&app=youtube-desktop&pairing_code=${YouTubeLoungeProtocol.enc(pairingCode)}" +
                    "&screen_id=${YouTubeLoungeProtocol.enc(screenId)}&screen_name=${YouTubeLoungeProtocol.enc(deviceName)}",
            )
        }
    }

    private fun postForm(url: String, formBody: String): String {
        val req = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(15))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(formBody))
            .build()
        val resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
        return if (resp.statusCode() in 200..299) resp.body() else ""
    }

    companion object {
        const val SSDP_MULTICAST_GROUP = "239.255.255.250"
        const val SSDP_PORT = 1900
        const val DIAL_ST = "urn:dial-multiscreen-org:service:dial:1"
        private const val BIND_URL = "https://www.youtube.com/api/lounge/bc/bind"

        internal fun buildSsdpResponse(location: String, st: String, usn: String): String =
            "HTTP/1.1 200 OK\r\n" +
                "CACHE-CONTROL: max-age=1800\r\n" +
                "EXT:\r\n" +
                "LOCATION: $location\r\n" +
                "SERVER: Linux/6.0 UPnP/1.1 Cevlon/1.0\r\n" +
                "ST: $st\r\n" +
                "USN: $usn\r\n\r\n"

        /** Backward-compatible delegator to [YouTubeLoungeProtocol.parseLoungeEvents]. */
        internal fun parseLoungeEvents(raw: String): List<IncomingExternalCastEvent> =
            YouTubeLoungeProtocol.parseLoungeEvents(raw)

        private fun resolveLanIp(): String = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
                ?.hostAddress
        }.getOrNull() ?: "127.0.0.1"

        private fun xmlEscape(value: String): String =
            value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    }
}
