package de.faserf.cast.googlecast

import org.json.JSONObject
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** Structured outcome for Google Cast `LOAD` and `QUEUE_LOAD` requests. */
data class GoogleCastMediaResult(
    val ok: Boolean,
    val message: String,
    val mediaSessionId: Long? = null,
    val playerState: String? = null,
    val errorCode: String? = null,
)

/** Snapshot returned by [GoogleCastSession.getStatus]. */
data class GoogleCastStatus(
    val mediaSessionId: Long?,
    val playerState: String,
    val currentTimeMs: Long,
    val idleReason: String? = null,
    val volumeLevel: Float? = null,
    val muted: Boolean? = null,
)

/**
 * Persistent Google Cast v2 session supporting verified `MEDIA_STATUS` confirmation,
 * `LOAD_FAILED` / `INVALID_REQUEST` error detection, `LIVE` streams, `QUEUE_LOAD`,
 * custom CAF v3 receiver namespaces, and playback control commands.
 */
class GoogleCastSession(
    private val host: String,
    private val port: Int = GoogleCastTxtParser.DEFAULT_CAST_PORT,
    private val socketFactory: (String, Int, Int) -> Socket = ::openDefaultCastSocket,
) : Closeable {
    private val requestIdGen = AtomicInteger(1)
    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: OutputStream? = null

    @Volatile
    var activeTransportId: String? = null
        private set

    @Volatile
    var activeMediaSessionId: Long? = null
        private set

    @Volatile
    var activeAppId: String? = null
        private set

    fun connect(timeoutMs: Int = CONNECT_TIMEOUT_MS): GoogleCastResult = runCatching {
        if (host.isBlank()) return@runCatching GoogleCastResult(false, "Missing Cast host")
        close()
        val opened = socketFactory(host, port, timeoutMs)
        opened.soTimeout = SO_TIMEOUT_MS
        socket = opened
        input = DataInputStream(opened.inputStream)
        output = opened.outputStream
        sendJson(RECEIVER_ID, GoogleCastCodec.NS_CONNECTION, JSONObject().put("type", "CONNECT"))
        GoogleCastResult(true, "Connected to Cast device $host:$port")
    }.getOrElse { err ->
        GoogleCastResult(false, err.message ?: "Cast connect failed")
    }

    fun launchApp(
        appId: String,
        customNamespace: String? = null,
        timeoutMs: Int = DEFAULT_AWAIT_TIMEOUT_MS,
    ): GoogleCastResult = runCatching {
        val reqId = nextRequestId()
        sendJson(
            RECEIVER_ID,
            GoogleCastCodec.NS_RECEIVER,
            JSONObject().put("type", "LAUNCH").put("requestId", reqId).put("appId", appId),
        )
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val frame = readNextFrame()
            if (frame.namespace == GoogleCastCodec.NS_RECEIVER) {
                val json = JSONObject(frame.payloadUtf8)
                val type = json.optString("type")
                if (type == "LAUNCH_ERROR") {
                    val reason = json.optString("reason", "LAUNCH_ERROR")
                    return@runCatching GoogleCastResult(false, "Cast launch error: $reason")
                }
                val apps = json.optJSONObject("status")?.optJSONArray("applications")
                if (apps != null) {
                    for (i in 0 until apps.length()) {
                        val app = apps.optJSONObject(i) ?: continue
                        if (app.optString("appId") == appId) {
                            val transport = app.optString("transportId").takeIf { it.isNotBlank() }
                            if (transport != null) {
                                activeTransportId = transport
                                activeAppId = appId
                                sendJson(transport, GoogleCastCodec.NS_CONNECTION, JSONObject().put("type", "CONNECT"))
                                if (!customNamespace.isNullOrBlank()) {
                                    sendJson(transport, customNamespace, JSONObject().put("type", "PING"))
                                }
                                return@runCatching GoogleCastResult(true, "Launched app $appId ($transport)")
                            }
                        }
                    }
                }
            }
        }
        GoogleCastResult(false, "Timed out launching Cast app $appId")
    }.getOrElse { err ->
        GoogleCastResult(false, err.message ?: "Cast launch failed")
    }

    fun sendCustomMessage(namespace: String, payload: JSONObject): GoogleCastResult = runCatching {
        val dest = activeTransportId ?: return@runCatching GoogleCastResult(false, "No active Cast app session")
        sendJson(dest, namespace, payload)
        GoogleCastResult(true, "Sent custom message on $namespace")
    }.getOrElse { err ->
        GoogleCastResult(false, err.message ?: "Failed sending custom Cast message")
    }

    fun loadMedia(
        contentUrl: String,
        contentType: String,
        title: String,
        subtitle: String = "",
        artworkUrl: String = "",
        positionMs: Long = 0L,
        streamType: String = "BUFFERED",
        autoplay: Boolean = true,
        timeoutMs: Int = DEFAULT_AWAIT_TIMEOUT_MS,
    ): GoogleCastMediaResult {
        val dest = activeTransportId
            ?: return GoogleCastMediaResult(false, "No active Cast app session", errorCode = "NO_SESSION")
        val reqId = nextRequestId()
        val load = GoogleCastCodec.buildLoadJson(
            requestId = reqId,
            contentUrl = contentUrl,
            contentType = contentType,
            title = title,
            subtitle = subtitle,
            artworkUrl = artworkUrl,
            positionMs = positionMs,
            autoplay = autoplay,
            streamType = streamType,
        )
        return runCatching {
            sendJson(dest, GoogleCastCodec.NS_MEDIA, load)
            awaitMediaConfirmation(reqId, title, timeoutMs)
        }.getOrElse { err ->
            GoogleCastMediaResult(false, err.message ?: "Cast LOAD failed", errorCode = "IO_ERROR")
        }
    }

    fun queueLoad(
        items: List<CastQueueLoadItem>,
        startIndex: Int = 0,
        positionMs: Long = 0L,
        repeatMode: String = "REPEAT_OFF",
        timeoutMs: Int = DEFAULT_AWAIT_TIMEOUT_MS,
    ): GoogleCastMediaResult {
        val dest = activeTransportId
            ?: return GoogleCastMediaResult(false, "No active Cast app session", errorCode = "NO_SESSION")
        val reqId = nextRequestId()
        val payload = GoogleCastCodec.buildQueueLoadJson(reqId, items, startIndex, positionMs, repeatMode)
        return runCatching {
            sendJson(dest, GoogleCastCodec.NS_MEDIA, payload)
            awaitMediaConfirmation(reqId, items[startIndex.coerceIn(0, items.lastIndex)].title, timeoutMs)
        }.getOrElse { err ->
            GoogleCastMediaResult(false, err.message ?: "Cast QUEUE_LOAD failed", errorCode = "IO_ERROR")
        }
    }

    fun play(): GoogleCastResult = sendMediaCommand("PLAY")
    fun pause(): GoogleCastResult = sendMediaCommand("PAUSE")
    fun stop(): GoogleCastResult = sendMediaCommand("STOP")

    fun seek(positionMs: Long): GoogleCastResult = sendMediaCommand("SEEK") {
        put("currentTime", positionMs.coerceAtLeast(0L) / 1000.0)
    }

    fun setVolume(level: Float, muted: Boolean? = null): GoogleCastResult = runCatching {
        val volume = JSONObject().put("level", level.coerceIn(0f, 1f).toDouble())
        muted?.let { volume.put("muted", it) }
        sendJson(
            RECEIVER_ID,
            GoogleCastCodec.NS_RECEIVER,
            JSONObject().put("type", "SET_VOLUME").put("requestId", nextRequestId()).put("volume", volume),
        )
        GoogleCastResult(true, "Volume updated")
    }.getOrElse { err ->
        GoogleCastResult(false, err.message ?: "SET_VOLUME failed")
    }

    fun getStatus(timeoutMs: Int = 4_000): GoogleCastStatus? {
        val dest = activeTransportId ?: return null
        val reqId = nextRequestId()
        return runCatching {
            sendJson(
                dest,
                GoogleCastCodec.NS_MEDIA,
                JSONObject().put("type", "GET_STATUS").put("requestId", reqId),
            )
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val frame = readNextFrame()
                if (frame.namespace != GoogleCastCodec.NS_MEDIA) continue
                val json = JSONObject(frame.payloadUtf8)
                if (json.optString("type") != "MEDIA_STATUS") continue
                val statusObj = json.optJSONArray("status")?.optJSONObject(0) ?: continue
                val sessionId = statusObj.optLong("mediaSessionId", -1L).takeIf { it >= 0L }
                if (sessionId != null) activeMediaSessionId = sessionId
                return@runCatching GoogleCastStatus(
                    mediaSessionId = sessionId,
                    playerState = statusObj.optString("playerState", "UNKNOWN"),
                    currentTimeMs = (statusObj.optDouble("currentTime", 0.0) * 1000.0).toLong(),
                    idleReason = statusObj.optString("idleReason").takeIf { it.isNotBlank() },
                    volumeLevel = statusObj.optJSONObject("volume")
                        ?.takeIf { it.has("level") }
                        ?.optDouble("level")?.toFloat(),
                    muted = statusObj.optJSONObject("volume")
                        ?.takeIf { it.has("muted") }
                        ?.optBoolean("muted"),
                )
            }
            null
        }.getOrNull()
    }

    /** Reads the next non-heartbeat Cast message frame, automatically answering `PING` with `PONG`. */
    fun readNextFrame(): GoogleCastCodec.CastMessageFrame {
        val dataIn = input ?: throw IOException("Cast session is not connected")
        while (true) {
            val len = dataIn.readInt()
            if (len <= 0 || len > MAX_FRAME_BYTES) throw IOException("Invalid Cast frame size: $len")
            val body = ByteArray(len)
            dataIn.readFully(body)
            val frame = GoogleCastCodec.decodeBody(body)
            if (frame.namespace == GoogleCastCodec.NS_HEARTBEAT && frame.payloadUtf8.contains("\"PING\"")) {
                sendJson(frame.sourceId.ifBlank { RECEIVER_ID }, GoogleCastCodec.NS_HEARTBEAT, JSONObject().put("type", "PONG"))
                continue
            }
            return frame
        }
    }

    fun sendJson(destinationId: String, namespace: String, payload: JSONObject) {
        val out = output ?: throw IOException("Cast session is not connected")
        out.write(
            GoogleCastCodec.encodeFrame(
                GoogleCastCodec.CastMessageFrame(SENDER_ID, destinationId, namespace, payload.toString()),
            ),
        )
        out.flush()
    }

    override fun close() {
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
        activeTransportId = null
        activeMediaSessionId = null
        activeAppId = null
    }

    private fun awaitMediaConfirmation(
        requestId: Int,
        title: String,
        timeoutMs: Int,
    ): GoogleCastMediaResult {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val frame = readNextFrame()
            if (frame.namespace != GoogleCastCodec.NS_MEDIA) continue
            val json = JSONObject(frame.payloadUtf8)
            val type = json.optString("type")
            val msgReqId = json.optInt("requestId", -1)
            if (type == "LOAD_FAILED" || type == "INVALID_REQUEST" || type == "LOAD_CANCELLED") {
                val reason = json.optString("reason")
                    .ifBlank { json.optInt("detailedErrorCode", 0).takeIf { it != 0 }?.toString().orEmpty() }
                    .ifBlank { type }
                return GoogleCastMediaResult(
                    ok = false,
                    message = "Cast $type: $reason",
                    errorCode = reason,
                )
            }
            if (type == "MEDIA_STATUS") {
                val statusObj = json.optJSONArray("status")?.optJSONObject(0) ?: continue
                val mediaSessionId = statusObj.optLong("mediaSessionId", -1L).takeIf { it >= 0L }
                val playerState = statusObj.optString("playerState", "UNKNOWN")
                val idleReason = statusObj.optString("idleReason")
                if (playerState != "IDLE" && mediaSessionId != null) {
                    activeMediaSessionId = mediaSessionId
                    return GoogleCastMediaResult(
                        ok = true,
                        message = "Casting \"$title\" ($playerState)",
                        mediaSessionId = mediaSessionId,
                        playerState = playerState,
                    )
                }
                if (playerState == "IDLE" && (msgReqId == requestId || idleReason == "ERROR" || idleReason == "CANCELLED")) {
                    val code = idleReason.ifBlank { "IDLE" }
                    return GoogleCastMediaResult(
                        ok = false,
                        message = "Cast media ended in IDLE ($code)",
                        mediaSessionId = mediaSessionId,
                        playerState = playerState,
                        errorCode = code,
                    )
                }
            }
        }
        return GoogleCastMediaResult(false, "Timed out awaiting MEDIA_STATUS confirmation", errorCode = "TIMEOUT")
    }

    private fun sendMediaCommand(
        type: String,
        customize: JSONObject.() -> Unit = {},
    ): GoogleCastResult {
        val dest = activeTransportId ?: return GoogleCastResult(false, "No active Cast app session")
        val mediaId = activeMediaSessionId ?: return GoogleCastResult(false, "No active mediaSessionId")
        val payload = JSONObject()
            .put("type", type)
            .put("requestId", nextRequestId())
            .put("mediaSessionId", mediaId)
            .apply(customize)
        return runCatching {
            sendJson(dest, GoogleCastCodec.NS_MEDIA, payload)
            GoogleCastResult(true, "Sent $type")
        }.getOrElse { err ->
            GoogleCastResult(false, err.message ?: "$type failed")
        }
    }

    private fun nextRequestId(): Int = requestIdGen.getAndIncrement()

    companion object {
        const val SENDER_ID = "sender-0"
        const val RECEIVER_ID = "receiver-0"
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val SO_TIMEOUT_MS = 8_000
        private const val DEFAULT_AWAIT_TIMEOUT_MS = 8_000
        private const val MAX_FRAME_BYTES = 1_048_576

        private val castTrustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        fun openDefaultCastSocket(host: String, port: Int, timeoutMs: Int): Socket {
            val ssl = SSLContext.getInstance("TLSv1.2").apply {
                init(null, arrayOf(castTrustManager), SecureRandom())
            }
            val socket = ssl.socketFactory.createSocket() as SSLSocket
            socket.soTimeout = SO_TIMEOUT_MS
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.startHandshake()
            return socket
        }
    }
}
