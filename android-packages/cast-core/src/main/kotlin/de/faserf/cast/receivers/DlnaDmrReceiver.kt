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
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-JVM UPnP / DLNA Digital Media Renderer (DMR) receiver.
 *
 * Advertises `MediaRenderer:1`, `AVTransport:1`, and `RenderingControl:1` over SSDP and parses
 * SOAP control requests safely (strictly rejecting `<!DOCTYPE` / `<!ENTITY` XXE payloads).
 */
class DlnaDmrReceiver(
    private val deviceName: String,
    private val udn: String = UUID.randomUUID().toString(),
    private val callback: ExternalCastReceiverCallback,
    private val playbackStateProvider: () -> ExternalCastPlaybackState = { ExternalCastPlaybackState() },
    private val httpPort: Int = 0,
    private val enableSsdp: Boolean = true,
) : Closeable {
    private val running = AtomicBoolean(false)
    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "dlna-dmr-rx").apply { isDaemon = true }
    }

    @Volatile private var httpServer: HttpServer? = null
    @Volatile private var ssdpSocket: MulticastSocket? = null
    @Volatile var boundPort: Int = 0
        private set

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val srv = HttpServer.create(InetSocketAddress(InetAddress.getByName("0.0.0.0"), httpPort), 0)
        srv.executor = executor
        srv.createContext("/dmr/description.xml") { ex -> respondXml(ex, buildDeviceXml(deviceName, udn)) }
        srv.createContext("/dmr/avtransport.xml") { ex -> respondXml(ex, AV_TRANSPORT_SCPD) }
        srv.createContext("/dmr/rendering.xml") { ex -> respondXml(ex, RENDERING_SCPD) }
        srv.createContext("/dmr/control/avtransport") { ex -> handleSoap(ex, isRendering = false) }
        srv.createContext("/dmr/control/rendering") { ex -> handleSoap(ex, isRendering = true) }
        srv.start()
        httpServer = srv
        boundPort = srv.address.port
        if (enableSsdp) executor.execute(::runSsdpLoop)
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        runCatching { ssdpSocket?.close() }
        runCatching { httpServer?.stop(0) }
        executor.shutdownNow()
    }

    private fun handleSoap(ex: HttpExchange, isRendering: Boolean) {
        val soapAction = ex.requestHeaders.getFirst("SOAPACTION").orEmpty().trim('"')
        val actionName = soapAction.substringAfter('#').ifBlank { if (isRendering) "GetVolume" else "GetTransportInfo" }
        val body = ex.requestBody.readBytes().toString(StandardCharsets.UTF_8)
        val parsed = try {
            parseSoapRequest(actionName, body)
        } catch (e: IllegalArgumentException) {
            respondXml(ex, "<error>${xmlEscape(e.message ?: "Invalid SOAP payload")}</error>", status = 400)
            return
        }
        parsed.event?.let(callback::onExternalCastEvent)
        val state = playbackStateProvider()
        val responseBody = buildSoapResponse(actionName, state)
        respondXml(ex, responseBody)
    }

    private fun runSsdpLoop() {
        runCatching {
            val group = InetAddress.getByName(YouTubeLoungeReceiver.SSDP_MULTICAST_GROUP)
            val sock = MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(YouTubeLoungeReceiver.SSDP_PORT))
                joinGroup(InetSocketAddress(group, YouTubeLoungeReceiver.SSDP_PORT), null)
            }
            ssdpSocket = sock
            val buf = ByteArray(2048)
            val location = "http://${resolveLanIp()}:$boundPort/dmr/description.xml"
            while (running.get()) {
                val packet = DatagramPacket(buf, buf.size)
                sock.receive(packet)
                val msg = String(packet.data, 0, packet.length, StandardCharsets.UTF_8)
                if (!msg.startsWith("M-SEARCH", ignoreCase = true)) continue
                val matchedSt = ADVERTISED_STS.firstOrNull { msg.contains(it, ignoreCase = true) }
                    ?: if (msg.contains("ssdp:all", ignoreCase = true)) MEDIA_RENDERER_ST else null
                if (matchedSt != null) {
                    val reply = YouTubeLoungeReceiver.buildSsdpResponse(
                        location = location,
                        st = matchedSt,
                        usn = "uuid:$udn::$matchedSt",
                    ).toByteArray(StandardCharsets.UTF_8)
                    sock.send(DatagramPacket(reply, reply.size, packet.address, packet.port))
                }
            }
        }
    }

    private fun respondXml(ex: HttpExchange, xml: String, status: Int = 200) {
        val bytes = xml.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "text/xml; charset=utf-8")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    data class ParsedSoap(val action: String, val event: IncomingExternalCastEvent?)

    companion object {
        const val MEDIA_RENDERER_ST = "urn:schemas-upnp-org:device:MediaRenderer:1"
        const val AV_TRANSPORT_ST = "urn:schemas-upnp-org:service:AVTransport:1"
        const val RENDERING_CONTROL_ST = "urn:schemas-upnp-org:service:RenderingControl:1"
        val ADVERTISED_STS = listOf(MEDIA_RENDERER_ST, AV_TRANSPORT_ST, RENDERING_CONTROL_ST)

        private val AV_TRANSPORT_SCPD = """
            <?xml version="1.0"?><scpd xmlns="urn:schemas-upnp-org:service-1-0"><specVersion><major>1</major><minor>0</minor></specVersion><actionList><action><name>SetAVTransportURI</name></action><action><name>Play</name></action><action><name>Pause</name></action><action><name>Stop</name></action><action><name>Seek</name></action><action><name>GetTransportInfo</name></action><action><name>GetPositionInfo</name></action></actionList></scpd>
        """.trimIndent()
        private val RENDERING_SCPD = """
            <?xml version="1.0"?><scpd xmlns="urn:schemas-upnp-org:service-1-0"><specVersion><major>1</major><minor>0</minor></specVersion><actionList><action><name>GetVolume</name></action><action><name>SetVolume</name></action></actionList></scpd>
        """.trimIndent()

        fun buildDeviceXml(name: String, udn: String): String = """
            <?xml version="1.0" encoding="utf-8"?>
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <specVersion><major>1</major><minor>0</minor></specVersion>
              <device>
                <deviceType>$MEDIA_RENDERER_ST</deviceType>
                <friendlyName>${xmlEscape(name)}</friendlyName>
                <manufacturer>FaserF</manufacturer>
                <modelName>Cevlon DLNA DMR</modelName>
                <UDN>uuid:$udn</UDN>
                <serviceList>
                  <service>
                    <serviceType>$AV_TRANSPORT_ST</serviceType>
                    <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
                    <controlURL>/dmr/control/avtransport</controlURL>
                    <eventSubURL>/dmr/events/avtransport</eventSubURL>
                    <SCPDURL>/dmr/avtransport.xml</SCPDURL>
                  </service>
                  <service>
                    <serviceType>$RENDERING_CONTROL_ST</serviceType>
                    <serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId>
                    <controlURL>/dmr/control/rendering</controlURL>
                    <eventSubURL>/dmr/events/rendering</eventSubURL>
                    <SCPDURL>/dmr/rendering.xml</SCPDURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()

        /** Parses a SOAP action body with explicit XXE protection. */
        fun parseSoapRequest(action: String, xmlBody: String): ParsedSoap {
            val upper = xmlBody.uppercase()
            if (upper.contains("<!DOCTYPE") || upper.contains("<!ENTITY")) {
                throw IllegalArgumentException("XML DTD/ENTITY declarations are prohibited")
            }
            val event: IncomingExternalCastEvent? = when (action) {
                "SetAVTransportURI" -> {
                    val uri = extractTag(xmlBody, "CurrentURI")
                    if (uri.isNotBlank()) {
                        val meta = extractTag(xmlBody, "CurrentURIMetaData")
                        IncomingExternalCastEvent.PlayUrl(
                            sourceProtocol = "dlna_dmr",
                            url = xmlUnescape(uri),
                            title = extractTag(xmlUnescape(meta), "dc:title"),
                            artist = extractTag(xmlUnescape(meta), "upnp:artist"),
                        )
                    } else null
                }
                "Play" -> IncomingExternalCastEvent.Play("dlna_dmr")
                "Pause" -> IncomingExternalCastEvent.Pause("dlna_dmr")
                "Stop" -> IncomingExternalCastEvent.Stop("dlna_dmr")
                "Seek" -> {
                    val target = extractTag(xmlBody, "Target")
                    IncomingExternalCastEvent.SeekMs("dlna_dmr", parseDlnaTimeMs(target))
                }
                "SetVolume" -> {
                    val vol = extractTag(xmlBody, "DesiredVolume").toIntOrNull()
                    if (vol != null) IncomingExternalCastEvent.SetVolume("dlna_dmr", vol.coerceIn(0, 100)) else null
                }
                else -> null
            }
            return ParsedSoap(action, event)
        }

        internal fun buildSoapResponse(action: String, state: ExternalCastPlaybackState): String {
            val ns = if (action == "GetVolume" || action == "SetVolume") RENDERING_CONTROL_ST else AV_TRANSPORT_ST
            val inner = when (action) {
                "GetTransportInfo" -> {
                    val transport = when {
                        state.isPlaying -> "PLAYING"
                        state.isPaused -> "PAUSED_PLAYBACK"
                        else -> "STOPPED"
                    }
                    "<CurrentTransportState>$transport</CurrentTransportState><CurrentTransportStatus>OK</CurrentTransportStatus><CurrentSpeed>1</CurrentSpeed>"
                }
                "GetPositionInfo" -> {
                    "<Track>1</Track><TrackDuration>${formatDlnaTime(state.durationMs)}</TrackDuration>" +
                        "<TrackURI>${xmlEscape(state.currentUri)}</TrackURI>" +
                        "<RelTime>${formatDlnaTime(state.positionMs)}</RelTime><AbsTime>${formatDlnaTime(state.positionMs)}</AbsTime>"
                }
                "GetVolume" -> "<CurrentVolume>${state.volumePercent.coerceIn(0, 100)}</CurrentVolume>"
                else -> ""
            }
            return """
                <?xml version="1.0" encoding="utf-8"?>
                <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
                  <s:Body><u:${action}Response xmlns:u="$ns">$inner</u:${action}Response></s:Body>
                </s:Envelope>
            """.trimIndent()
        }

        internal fun parseDlnaTimeMs(raw: String): Long {
            val parts = raw.trim().split(':')
            if (parts.size != 3) return 0L
            val h = parts[0].toLongOrNull() ?: 0L
            val m = parts[1].toLongOrNull() ?: 0L
            val s = parts[2].toDoubleOrNull() ?: 0.0
            return ((h * 3600 + m * 60) * 1000.0 + s * 1000.0).toLong().coerceAtLeast(0L)
        }

        internal fun formatDlnaTime(ms: Long): String {
            val totalSec = (ms.coerceAtLeast(0L)) / 1000L
            val h = totalSec / 3600L
            val m = (totalSec % 3600L) / 60L
            val s = totalSec % 60L
            return "%d:%02d:%02d".format(h, m, s)
        }

        private fun extractTag(xml: String, tag: String): String {
            val regex = Regex("<(?:[a-zA-Z0-9_-]+:)?${Regex.escape(tag)}(?:\\s[^>]*)?>([\\s\\S]*?)</(?:[a-zA-Z0-9_-]+:)?${Regex.escape(tag)}>", RegexOption.IGNORE_CASE)
            return regex.find(xml)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        }

        private fun xmlEscape(value: String): String = value
            .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

        private fun xmlUnescape(value: String): String = value
            .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")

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
