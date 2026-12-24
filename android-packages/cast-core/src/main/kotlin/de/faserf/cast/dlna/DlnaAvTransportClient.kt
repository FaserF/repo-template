package de.faserf.cast.dlna

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** Result of a DLNA SOAP control call. */
data class DlnaResult(
    val ok: Boolean,
    val message: String,
    val statusCode: Int = 0,
    val responseBody: String = "",
)

/** Parsed response from UPnP `GetPositionInfo`. */
data class DlnaPositionInfo(
    val relTimeMs: Long,
    val durationMs: Long,
    val trackUri: String?,
)

/**
 * Pure JVM UPnP/DLNA SOAP client for `AVTransport:1` (`SetAVTransportURI` with DIDL-Lite,
 * `Play`, `Pause`, `Seek`, `Stop`, `GetPositionInfo`) and `RenderingControl:1` (`SetVolume`).
 */
class DlnaAvTransportClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
) {
    fun setAvTransportUri(
        controlUrl: String,
        mediaUrl: String,
        title: String,
        contentType: String,
        artist: String = "",
        artworkUrl: String = "",
    ): DlnaResult {
        val didl = buildDidlLiteXml(mediaUrl, title, contentType, artist, artworkUrl)
        val body = buildString {
            append("<InstanceID>0</InstanceID>")
            append("<CurrentURI>${escapeXml(mediaUrl)}</CurrentURI>")
            append("<CurrentURIMetaData>${escapeXml(didl)}</CurrentURIMetaData>")
        }
        return sendSoap(controlUrl, SsdpDiscovery.SERVICE_AV_TRANSPORT, "SetAVTransportURI", body)
    }

    fun play(controlUrl: String, speed: String = "1"): DlnaResult = sendSoap(
        controlUrl,
        SsdpDiscovery.SERVICE_AV_TRANSPORT,
        "Play",
        "<InstanceID>0</InstanceID><Speed>${escapeXml(speed)}</Speed>",
    )

    fun pause(controlUrl: String): DlnaResult = sendSoap(
        controlUrl,
        SsdpDiscovery.SERVICE_AV_TRANSPORT,
        "Pause",
        "<InstanceID>0</InstanceID>",
    )

    fun seek(controlUrl: String, positionMs: Long): DlnaResult = sendSoap(
        controlUrl,
        SsdpDiscovery.SERVICE_AV_TRANSPORT,
        "Seek",
        "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>${formatDlnaTime(positionMs)}</Target>",
    )

    fun stop(controlUrl: String): DlnaResult = sendSoap(
        controlUrl,
        SsdpDiscovery.SERVICE_AV_TRANSPORT,
        "Stop",
        "<InstanceID>0</InstanceID>",
    )

    fun getPositionInfo(controlUrl: String): DlnaPositionInfo? {
        val res = sendSoap(
            controlUrl,
            SsdpDiscovery.SERVICE_AV_TRANSPORT,
            "GetPositionInfo",
            "<InstanceID>0</InstanceID>",
        )
        if (!res.ok) return null
        val relTime = extractXmlTag(res.responseBody, "RelTime").orEmpty()
        val duration = extractXmlTag(res.responseBody, "TrackDuration").orEmpty()
        val uri = extractXmlTag(res.responseBody, "TrackURI")?.takeIf { it.isNotBlank() && it != "NOT_IMPLEMENTED" }
        return DlnaPositionInfo(
            relTimeMs = parseDlnaTimeMs(relTime),
            durationMs = parseDlnaTimeMs(duration),
            trackUri = uri,
        )
    }

    fun setVolume(
        renderingControlUrl: String,
        volumePercent: Int,
        channel: String = "Master",
    ): DlnaResult {
        val clamped = volumePercent.coerceIn(0, 100)
        val body = "<InstanceID>0</InstanceID><Channel>${escapeXml(channel)}</Channel><DesiredVolume>$clamped</DesiredVolume>"
        return sendSoap(renderingControlUrl, SsdpDiscovery.SERVICE_RENDERING_CONTROL, "SetVolume", body)
    }

    private fun sendSoap(
        controlUrl: String,
        serviceType: String,
        action: String,
        bodyXml: String,
    ): DlnaResult = runCatching {
        val envelope = buildSoapEnvelope(serviceType, action, bodyXml)
        val request = Request.Builder()
            .url(controlUrl)
            .header("SOAPACTION", "\"$serviceType#$action\"")
            .post(envelope.toRequestBody(SOAP_MEDIA_TYPE))
            .build()
        httpClient.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (response.isSuccessful) {
                DlnaResult(true, "$action OK", response.code, text)
            } else {
                DlnaResult(false, "$action failed (${response.code})", response.code, text)
            }
        }
    }.getOrElse { err ->
        DlnaResult(false, err.message ?: "$action network error")
    }

    companion object {
        private val SOAP_MEDIA_TYPE = "text/xml; charset=\"utf-8\"".toMediaType()
        private const val DLNA_FLAGS = "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"

        fun buildDidlLiteXml(
            mediaUrl: String,
            title: String,
            contentType: String,
            artist: String = "",
            artworkUrl: String = "",
        ): String {
            val mime = contentType.ifBlank { "application/octet-stream" }
            val upnpClass = when {
                mime.startsWith("audio/") -> "object.item.audioItem.musicTrack"
                mime.startsWith("image/") -> "object.item.imageItem.photo"
                else -> "object.item.videoItem"
            }
            val protocolInfo = "http-get:*:$mime:$DLNA_FLAGS"
            return buildString {
                append("<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" ")
                append("xmlns:dc=\"http://purl.org/dc/elements/1.1/\" ")
                append("xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">")
                append("<item id=\"0\" parentID=\"-1\" restricted=\"1\">")
                append("<dc:title>${escapeXml(title)}</dc:title>")
                if (artist.isNotBlank()) append("<upnp:artist>${escapeXml(artist)}</upnp:artist>")
                if (artworkUrl.isNotBlank()) append("<upnp:albumArtURI>${escapeXml(artworkUrl)}</upnp:albumArtURI>")
                append("<upnp:class>$upnpClass</upnp:class>")
                append("<res protocolInfo=\"$protocolInfo\">${escapeXml(mediaUrl)}</res>")
                append("</item></DIDL-Lite>")
            }
        }

        fun buildSoapEnvelope(serviceType: String, action: String, bodyXml: String): String =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
                "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">" +
                "<s:Body><u:$action xmlns:u=\"$serviceType\">$bodyXml</u:$action></s:Body>" +
                "</s:Envelope>"

        fun formatDlnaTime(positionMs: Long): String {
            val totalSeconds = (positionMs.coerceAtLeast(0L) / 1000L)
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return "%02d:%02d:%02d".format(hours, minutes, seconds)
        }

        fun parseDlnaTimeMs(time: String): Long {
            val parts = time.trim().substringBefore('.').split(':')
            if (parts.size != 3) return 0L
            val h = parts[0].toLongOrNull() ?: return 0L
            val m = parts[1].toLongOrNull() ?: return 0L
            val s = parts[2].toLongOrNull() ?: return 0L
            return ((h * 3600L) + (m * 60L) + s) * 1000L
        }

        private fun escapeXml(input: String): String = input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

        private fun extractXmlTag(xml: String, tag: String): String? {
            val regex = Regex("""<(?:[\w-]+:)?$tag[^>]*>(.*?)</(?:[\w-]+:)?$tag>""", RegexOption.DOT_MATCHES_ALL)
            return regex.find(xml)?.groupValues?.getOrNull(1)?.trim()
        }

        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }
}
