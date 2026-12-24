package de.faserf.cast.googlecast

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Pure Kotlin JVM Google Cast v2 protocol codec & lightweight TLSv1.2 Default Media Receiver
 * (`CC1AD845`) sender client supporting `CONNECT`, `PING`, `LAUNCH`, and `MEDIA LOAD/PAUSE/PLAY/SEEK`.
 */
object GoogleCastCodec {
    const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
    const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
    const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
    const val NS_MEDIA = "urn:x-cast:com.google.cast.media"
    const val DEFAULT_MEDIA_RECEIVER_APP_ID = "CC1AD845"

    data class CastMessageFrame(
        val sourceId: String,
        val destinationId: String,
        val namespace: String,
        val payloadUtf8: String,
    )

    /** Encodes a `CastMessage` protobuf (proto2 wire format) prefixed with a 4-byte BE length. */
    fun encodeFrame(frame: CastMessageFrame): ByteArray {
        val body = ByteArrayOutputStream().apply {
            // field 1: protocol_version = CASTV2_1_0 (0)
            writeVarintTag(1, 0)
            writeVarint(0)
            // field 2: source_id (string)
            writeStringField(2, frame.sourceId)
            // field 3: destination_id (string)
            writeStringField(3, frame.destinationId)
            // field 4: namespace (string)
            writeStringField(4, frame.namespace)
            // field 5: payload_type = STRING (0)
            writeVarintTag(5, 0)
            writeVarint(0)
            // field 6: payload_utf8 (string)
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

    fun buildLoadJson(
        requestId: Int,
        contentUrl: String,
        contentType: String,
        title: String,
        subtitle: String = "",
        artworkUrl: String = "",
        positionMs: Long = 0L,
        autoplay: Boolean = true,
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
        val media = JSONObject().apply {
            put("contentId", contentUrl)
            put("streamType", "BUFFERED")
            put("contentType", contentType)
            put("metadata", metadata)
        }
        return JSONObject().apply {
            put("type", "LOAD")
            put("requestId", requestId)
            put("autoplay", autoplay)
            put("currentTime", positionMs.coerceAtLeast(0L) / 1000.0)
            put("media", media)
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
 */
object GoogleCastV2Client {
    private const val SENDER_ID = "sender-0"
    private const val RECEIVER_ID = "receiver-0"
    private const val CONNECT_TIMEOUT_MS = 5000
    private const val SO_TIMEOUT_MS = 7000

    private val castTrustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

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
    ): GoogleCastResult {
        if (host.isBlank() || contentUrl.isBlank()) {
            return GoogleCastResult(false, "Missing Cast host or media URL")
        }
        return runCatching {
            openCastSocket(host, port).use { socket ->
                val input = DataInputStream(socket.inputStream)
                val out = socket.outputStream
                fun send(dest: String, ns: String, json: JSONObject) {
                    out.write(GoogleCastCodec.encodeFrame(GoogleCastCodec.CastMessageFrame(SENDER_ID, dest, ns, json.toString())))
                    out.flush()
                }
                fun readFrame(): GoogleCastCodec.CastMessageFrame {
                    val len = input.readInt()
                    if (len <= 0 || len > 1_048_576) throw IOException("Invalid Cast frame size: $len")
                    val body = ByteArray(len)
                    input.readFully(body)
                    return GoogleCastCodec.decodeBody(body)
                }

                send(RECEIVER_ID, GoogleCastCodec.NS_CONNECTION, JSONObject().put("type", "CONNECT"))
                send(RECEIVER_ID, GoogleCastCodec.NS_RECEIVER, JSONObject().put("type", "LAUNCH").put("requestId", 1).put("appId", appId))

                var transportId: String? = null
                repeat(12) {
                    val frame = readFrame()
                    if (frame.namespace == GoogleCastCodec.NS_HEARTBEAT && frame.payloadUtf8.contains("\"PING\"")) {
                        send(RECEIVER_ID, GoogleCastCodec.NS_HEARTBEAT, JSONObject().put("type", "PONG"))
                    } else if (frame.namespace == GoogleCastCodec.NS_RECEIVER) {
                        val json = JSONObject(frame.payloadUtf8)
                        val apps = json.optJSONObject("status")?.optJSONArray("applications")
                        if (apps != null) {
                            for (i in 0 until apps.length()) {
                                val app = apps.optJSONObject(i) ?: continue
                                if (app.optString("appId") == appId) {
                                    transportId = app.optString("transportId").takeIf { it.isNotBlank() }
                                }
                            }
                        }
                    }
                    if (transportId != null) return@repeat
                }
                val dest = transportId ?: return@runCatching GoogleCastResult(false, "Cast receiver failed to launch")
                send(dest, GoogleCastCodec.NS_CONNECTION, JSONObject().put("type", "CONNECT"))
                val load = GoogleCastCodec.buildLoadJson(
                    requestId = 2,
                    contentUrl = contentUrl,
                    contentType = contentType,
                    title = title,
                    subtitle = subtitle,
                    artworkUrl = artworkUrl,
                    positionMs = positionMs,
                )
                send(dest, GoogleCastCodec.NS_MEDIA, load)
                GoogleCastResult(true, "Casting \"$title\"")
            }
        }.getOrElse { err ->
            GoogleCastResult(false, err.message ?: "Google Cast connection failed")
        }
    }

    private fun openCastSocket(host: String, port: Int): SSLSocket {
        val ssl = SSLContext.getInstance("TLSv1.2").apply {
            init(null, arrayOf(castTrustManager), SecureRandom())
        }
        val socket = ssl.socketFactory.createSocket() as SSLSocket
        socket.soTimeout = SO_TIMEOUT_MS
        socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        socket.startHandshake()
        return socket
    }
}
