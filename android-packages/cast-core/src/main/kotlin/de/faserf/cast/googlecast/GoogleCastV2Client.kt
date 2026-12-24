package de.faserf.cast.googlecast

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException

/** Queue entry serialized for Google Cast `QUEUE_LOAD`. */
data class CastQueueLoadItem(
    val contentUrl: String,
    val contentType: String,
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String = "",
    val startTimeSec: Double = 0.0,
    val streamType: String = "BUFFERED",
)

/**
 * Pure Kotlin JVM Google Cast v2 protocol codec supporting `CONNECT`, `PING`, `LAUNCH`,
 * `LOAD`, `QUEUE_LOAD`, custom CAF namespaces, and YouTube MDX.
 */
object GoogleCastCodec {
    const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
    const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
    const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
    const val NS_MEDIA = "urn:x-cast:com.google.cast.media"
    const val NS_HANDOFF = "urn:x-cast:de.faserf.launcher.handoff"
    const val NS_YOUTUBE_MDX = "urn:x-cast:com.google.youtube.mdx"

    const val DEFAULT_MEDIA_RECEIVER_APP_ID = "CC1AD845"
    const val YOUTUBE_APP_ID = "233637DE"
    const val HOME_ASSISTANT_APP_ID = "B12CE3CA"

    data class CastMessageFrame(
        val sourceId: String,
        val destinationId: String,
        val namespace: String,
        val payloadUtf8: String,
    )

    /** Encodes a `CastMessage` protobuf (proto2 wire format) prefixed with a 4-byte BE length. */
    fun encodeFrame(frame: CastMessageFrame): ByteArray {
        val body = ByteArrayOutputStream().apply {
            writeVarintTag(1, 0)
            writeVarint(0)
            writeStringField(2, frame.sourceId)
            writeStringField(3, frame.destinationId)
            writeStringField(4, frame.namespace)
            writeVarintTag(5, 0)
            writeVarint(0)
            writeStringField(6, frame.payloadUtf8)
        }.toByteArray()

        val len = body.size
        return ByteArray(4 + len).also { out ->
            out[0] = ((len ushr 24) and 0xFF).toByte()
            out[1] = ((len ushr 16) and 0xFF).toByte()
            out[2] = ((len ushr 8) and 0xFF).toByte()
            out[3] = (len and 0xFF).toByte()
            System.arraycopy(body, 0, out, 4, len)
        }
    }

    /** Decodes a protobuf `CastMessage` body (excluding the 4-byte length prefix). */
    fun decodeBody(body: ByteArray): CastMessageFrame {
        var idx = 0
        var source = ""
        var dest = ""
        var ns = ""
        var payload = ""
        while (idx < body.size) {
            val (tag, nextIdx) = readVarint(body, idx)
            idx = nextIdx
            val fieldNumber = (tag ushr 3).toInt()
            val wireType = (tag and 0x07).toInt()
            when (wireType) {
                0 -> {
                    val (_, after) = readVarint(body, idx)
                    idx = after
                }
                2 -> {
                    val (len, strStart) = readVarint(body, idx)
                    val end = (strStart + len.toInt()).coerceAtMost(body.size)
                    val value = String(body, strStart, end - strStart, Charsets.UTF_8)
                    when (fieldNumber) {
                        2 -> source = value
                        3 -> dest = value
                        4 -> ns = value
                        6 -> payload = value
                    }
                    idx = end
                }
                else -> throw IOException("Unsupported protobuf wireType: $wireType")
            }
        }
        return CastMessageFrame(source, dest, ns, payload)
    }

    fun buildMediaObject(
        contentUrl: String,
        contentType: String,
        title: String,
        subtitle: String = "",
        artworkUrl: String = "",
        streamType: String = "BUFFERED",
    ): JSONObject {
        val metadata = JSONObject().apply {
            put("metadataType", if (contentType.startsWith("audio/")) 3 else 0)
            put("title", title)
            if (subtitle.isNotBlank()) {
                put(if (contentType.startsWith("audio/")) "artist" else "subtitle", subtitle)
            }
            if (artworkUrl.isNotBlank()) {
                put("images", JSONArray().put(JSONObject().put("url", artworkUrl)))
            }
        }
        return JSONObject().apply {
            put("contentId", contentUrl)
            put("streamType", streamType)
            put("contentType", contentType)
            put("metadata", metadata)
        }
    }

    fun buildLoadJson(
        requestId: Int,
        contentUrl: String,
        contentType: String,
        title: String,
        subtitle: String = "",
        artworkUrl: String = "",
        positionMs: Long = 0L,
        autoplay: Boolean = true,
        streamType: String = "BUFFERED",
    ): JSONObject = JSONObject().apply {
        put("type", "LOAD")
        put("requestId", requestId)
        put("autoplay", autoplay)
        put("currentTime", positionMs.coerceAtLeast(0L) / 1000.0)
        put("media", buildMediaObject(contentUrl, contentType, title, subtitle, artworkUrl, streamType))
    }

    fun buildQueueLoadJson(
        requestId: Int,
        items: List<CastQueueLoadItem>,
        startIndex: Int = 0,
        positionMs: Long = 0L,
        repeatMode: String = "REPEAT_OFF",
    ): JSONObject {
        require(items.isNotEmpty()) { "items must not be empty" }
        val safeStart = startIndex.coerceIn(0, items.lastIndex)
        val jsonItems = JSONArray()
        items.forEachIndexed { idx, entry ->
            jsonItems.put(
                JSONObject().apply {
                    put("autoplay", true)
                    put("startTime", if (idx == safeStart && positionMs > 0L) positionMs / 1000.0 else entry.startTimeSec)
                    put(
                        "media",
                        buildMediaObject(
                            contentUrl = entry.contentUrl,
                            contentType = entry.contentType,
                            title = entry.title,
                            subtitle = entry.subtitle,
                            artworkUrl = entry.artworkUrl,
                            streamType = entry.streamType,
                        ),
                    )
                },
            )
        }
        return JSONObject().apply {
            put("type", "QUEUE_LOAD")
            put("requestId", requestId)
            put("startIndex", safeStart)
            put("repeatMode", repeatMode)
            put("items", jsonItems)
        }
    }

    private fun ByteArrayOutputStream.writeVarintTag(field: Int, wireType: Int) {
        writeVarint(((field shl 3) or wireType).toLong())
    }

    private fun ByteArrayOutputStream.writeStringField(field: Int, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeVarintTag(field, 2)
        writeVarint(bytes.size.toLong())
        write(bytes)
    }

    private fun ByteArrayOutputStream.writeVarint(v: Long) {
        var value = v
        while ((value and -128L) != 0L) {
            write(((value and 0x7FL) or 0x80L).toInt())
            value = value ushr 7
        }
        write((value and 0x7FL).toInt())
    }

    private fun readVarint(bytes: ByteArray, start: Int): Pair<Long, Int> {
        var shift = 0
        var result = 0L
        var idx = start
        while (idx < bytes.size) {
            val b = bytes[idx].toInt() and 0xFF
            idx++
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result to idx
            shift += 7
            if (shift > 63) throw IOException("Malformed varint")
        }
        throw IOException("Truncated varint")
    }
}

data class GoogleCastResult(val ok: Boolean, val message: String)

/**
 * Synchronous blocking Google Cast v2 sender (call from `Dispatchers.IO`).
 * Delegates to [GoogleCastSession] so `LOAD` verifies real `MEDIA_STATUS` and catches `LOAD_FAILED`.
 */
object GoogleCastV2Client {
    fun loadMedia(
        host: String,
        port: Int = GoogleCastTxtParser.DEFAULT_CAST_PORT,
        contentUrl: String,
        contentType: String,
        title: String,
        subtitle: String = "",
        artworkUrl: String = "",
        positionMs: Long = 0L,
        appId: String = GoogleCastCodec.DEFAULT_MEDIA_RECEIVER_APP_ID,
    ): GoogleCastResult = loadMediaExtended(
        host = host,
        port = port,
        contentUrl = contentUrl,
        contentType = contentType,
        title = title,
        subtitle = subtitle,
        artworkUrl = artworkUrl,
        positionMs = positionMs,
        appId = appId,
        streamType = "BUFFERED",
        customNamespace = null,
    )

    fun loadMediaExtended(
        host: String,
        port: Int = GoogleCastTxtParser.DEFAULT_CAST_PORT,
        contentUrl: String,
        contentType: String,
        title: String,
        subtitle: String = "",
        artworkUrl: String = "",
        positionMs: Long = 0L,
        appId: String = GoogleCastCodec.DEFAULT_MEDIA_RECEIVER_APP_ID,
        streamType: String = "BUFFERED",
        customNamespace: String? = null,
    ): GoogleCastResult {
        if (host.isBlank() || contentUrl.isBlank()) {
            return GoogleCastResult(false, "Missing Cast host or media URL")
        }
        return runCatching {
            GoogleCastSession(host, port).use { session ->
                val connectRes = session.connect()
                if (!connectRes.ok) return@runCatching connectRes
                val launchRes = session.launchApp(appId, customNamespace = customNamespace)
                if (!launchRes.ok) return@runCatching launchRes
                val mediaRes = session.loadMedia(
                    contentUrl = contentUrl,
                    contentType = contentType,
                    title = title,
                    subtitle = subtitle,
                    artworkUrl = artworkUrl,
                    positionMs = positionMs,
                    streamType = streamType,
                )
                GoogleCastResult(mediaRes.ok, mediaRes.message)
            }
        }.getOrElse { err ->
            GoogleCastResult(false, err.message ?: "Google Cast connection failed")
        }
    }
}
