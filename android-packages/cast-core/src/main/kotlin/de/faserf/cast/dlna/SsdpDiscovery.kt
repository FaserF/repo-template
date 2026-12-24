package de.faserf.cast.dlna

import de.faserf.cast.handoff.HandoffDeviceCategory
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Element
import org.w3c.dom.NodeList
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/** Parsed UPnP MediaRenderer device discovered via SSDP M-SEARCH. */
data class DlnaDevice(
    val udn: String,
    val friendlyName: String,
    val locationUrl: String,
    val host: String,
    val port: Int,
    val avTransportControlUrl: String? = null,
    val renderingControlUrl: String? = null,
    val manufacturer: String? = null,
    val modelName: String? = null,
) {
    fun toHandoffTarget(): HandoffTarget {
        val hint = "$friendlyName ${modelName.orEmpty()}".lowercase()
        val isAudioOnly = hint.contains("speaker") || hint.contains("soundbar") || hint.contains("radio")
        return HandoffTarget(
            id = "dlna:${udn.removePrefix("uuid:")}",
            name = friendlyName,
            protocol = HandoffProtocol.DLNA_UPNP,
            category = if (isAudioOnly) HandoffDeviceCategory.SPEAKER else HandoffDeviceCategory.TV_DISPLAY,
            host = host,
            port = port,
            supportsAudio = true,
            supportsVideo = !isAudioOnly,
            modelName = modelName,
        )
    }
}

/**
 * Pure JVM SSDP UDP multicast discovery (`239.255.255.250:1900`) and UPnP device XML parser.
 */
object SsdpDiscovery {
    const val SSDP_ADDRESS = "239.255.255.250"
    const val SSDP_PORT = 1900
    const val ST_MEDIA_RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"
    const val SERVICE_AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"
    const val SERVICE_RENDERING_CONTROL = "urn:schemas-upnp-org:service:RenderingControl:1"

    fun buildMSearchPacket(
        searchTarget: String = ST_MEDIA_RENDERER,
        mxSeconds: Int = 2,
    ): String = buildString {
        append("M-SEARCH * HTTP/1.1\r\n")
        append("HOST: $SSDP_ADDRESS:$SSDP_PORT\r\n")
        append("MAN: \"ssdp:discover\"\r\n")
        append("MX: ${mxSeconds.coerceIn(1, 5)}\r\n")
        append("ST: $searchTarget\r\n")
        append("\r\n")
    }

    fun parseSsdpResponse(raw: String): Map<String, String> = buildMap {
        raw.split("\r\n", "\n").drop(1).forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                val key = line.substring(0, idx).trim().lowercase()
                val value = line.substring(idx + 1).trim()
                put(key, value)
            }
        }
    }

    /**
     * Parses a UPnP device description XML document, extracting `friendlyName`, `UDN`,
     * `AVTransport:1`, and `RenderingControl:1` control URLs with XXE protections enabled.
     */
    fun parseDeviceDescription(xml: String, locationUrl: String): DlnaDevice? = runCatching {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            isExpandEntityReferences = false
        }
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val deviceEl = doc.getElementsByTagName("device").item(0) as? Element ?: return@runCatching null
        val urlBaseText = doc.getElementsByTagName("URLBase").item(0)?.textContent?.trim()?.takeIf { it.isNotEmpty() }
        val baseUri = URI(urlBaseText ?: locationUrl)
        val locationUri = URI(locationUrl)

        val friendlyName = deviceEl.childText("friendlyName").orEmpty().ifBlank { return@runCatching null }
        val udn = deviceEl.childText("UDN").orEmpty().ifBlank { locationUrl }
        val manufacturer = deviceEl.childText("manufacturer")
        val modelName = deviceEl.childText("modelName")

        var avTransportUrl: String? = null
        var renderingControlUrl: String? = null
        val services = deviceEl.getElementsByTagName("service").toElements()
        for (service in services) {
            val serviceType = service.childText("serviceType").orEmpty()
            val controlUrl = service.childText("controlURL") ?: continue
            val resolved = resolveUrl(baseUri, controlUrl)
            when (serviceType) {
                SERVICE_AV_TRANSPORT -> if (avTransportUrl == null) avTransportUrl = resolved
                SERVICE_RENDERING_CONTROL -> if (renderingControlUrl == null) renderingControlUrl = resolved
            }
        }

        val host = locationUri.host?.takeIf { it.isNotBlank() } ?: baseUri.host.orEmpty()
        val port = when {
            locationUri.port > 0 -> locationUri.port
            locationUri.scheme.equals("https", ignoreCase = true) -> 443
            else -> 80
        }
        DlnaDevice(
            udn = udn,
            friendlyName = friendlyName,
            locationUrl = locationUrl,
            host = host,
            port = port,
            avTransportControlUrl = avTransportUrl,
            renderingControlUrl = renderingControlUrl,
            manufacturer = manufacturer,
            modelName = modelName,
        )
    }.getOrNull()

    fun discover(
        timeoutMs: Long = 3_000L,
        searchTarget: String = ST_MEDIA_RENDERER,
        httpClient: OkHttpClient = defaultHttpClient(),
    ): List<DlnaDevice> {
        val locations = LinkedHashSet<String>()
        val packetBytes = buildMSearchPacket(searchTarget).toByteArray(Charsets.UTF_8)
        runCatching {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 500
                val group = InetAddress.getByName(SSDP_ADDRESS)
                socket.send(DatagramPacket(packetBytes, packetBytes.size, group, SSDP_PORT))
                val buffer = ByteArray(8192)
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline) {
                    val response = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(response)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    val text = String(response.data, response.offset, response.length, Charsets.UTF_8)
                    val headers = parseSsdpResponse(text)
                    headers["location"]?.takeIf { it.startsWith("http") }?.let { locations.add(it) }
                }
            }
        }
        return locations.mapNotNull { loc -> fetchAndParseDevice(httpClient, loc) }
    }

    private fun fetchAndParseDevice(httpClient: OkHttpClient, locationUrl: String): DlnaDevice? = runCatching {
        val request = Request.Builder().url(locationUrl).get().build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val xml = response.body?.string().orEmpty()
            parseDeviceDescription(xml, locationUrl)
        }
    }.getOrNull()

    private fun resolveUrl(baseUri: URI, controlUrl: String): String =
        if (controlUrl.startsWith("http://", ignoreCase = true) || controlUrl.startsWith("https://", ignoreCase = true)) {
            controlUrl
        } else {
            baseUri.resolve(controlUrl).toString()
        }

    private fun Element.childText(tag: String): String? {
        val list = childNodes
        for (i in 0 until list.length) {
            val node = list.item(i)
            if (node is Element && node.tagName == tag) {
                return node.textContent?.trim()?.takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    private fun NodeList.toElements(): List<Element> = buildList(length) {
        for (i in 0 until length) {
            (item(i) as? Element)?.let(::add)
        }
    }

    private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()
}
