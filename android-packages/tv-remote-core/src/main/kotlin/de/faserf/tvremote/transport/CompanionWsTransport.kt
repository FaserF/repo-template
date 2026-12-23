// SPDX-License-Identifier: MIT
package de.faserf.tvremote.transport

import de.faserf.ecosystem.logging.FaserfLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** Optional MQTT fallback bridge used when neither WS nor ADB is reachable. */
fun interface MqttFallbackBridge {
    suspend fun publishCommand(topicSuffix: String, payloadJson: String): Result<Unit>
}

/**
 * Low-latency (<5 ms LAN) Companion WebSocket transport (`_faserf-tv._tcp` on port 8765).
 * Streams keys, text, pointer deltas, gamepad events, cast frames, and Now Playing pushes.
 */
class CompanionWsTransport(
    override val host: String,
    override val port: Int = DEFAULT_PORT,
    private val authToken: String = "",
    private val mqttFallback: MqttFallbackBridge? = null,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build(),
) : TvTransport {
    override val kind: TransportKind = TransportKind.COMPANION_WS
    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _nowPlaying = MutableStateFlow(NowPlayingState())
    val nowPlayingFlow: StateFlow<NowPlayingState> = _nowPlaying.asStateFlow()

    @Volatile private var socket: WebSocket? = null

    override suspend fun connect(): Result<Unit> = runCatching {
        _connectionState.value = ConnectionState.CONNECTING
        val reqBuilder = Request.Builder().url("ws://$host:$port/ws/remote")
        if (authToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $authToken")
        }
        socket?.close(1000, "reconnect")
        socket = httpClient.newWebSocket(reqBuilder.build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _connectionState.value = ConnectionState.CONNECTED
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleIncomingJson(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                _connectionState.value = ConnectionState.DISCONNECTED
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _connectionState.value = ConnectionState.ERROR
                FaserfLogger.w(TAG, "Companion WS failure ($host:$port): ${t.message}", t)
            }
        })
    }

    override suspend fun disconnect() {
        runCatching { socket?.close(1000, "disconnect") }.onFailure { err ->
            FaserfLogger.w(TAG, "Companion WS close error: ${err.message}", err)
        }
        socket = null
        _connectionState.value = ConnectionState.DISCONNECTED
    }

    private suspend fun sendJsonOrFallback(suffix: String, json: JSONObject): Result<Unit> {
        val raw = json.toString()
        val ws = socket
        if (ws != null && _connectionState.value == ConnectionState.CONNECTED && ws.send(raw)) {
            return Result.success(Unit)
        }
        if (mqttFallback != null) {
            return mqttFallback.publishCommand(suffix, raw)
        }
        return Result.failure(IllegalStateException("Companion WS disconnected and no MQTT fallback set"))
    }

    private fun handleIncomingJson(text: String) {
        runCatching {
            val obj = JSONObject(text)
            if (obj.optString("type") == "now_playing") {
                _nowPlaying.value = NowPlayingState(
                    title = obj.optString("title"),
                    artist = obj.optString("artist"),
                    appPackage = obj.optString("package"),
                    appLabel = obj.optString("app_label"),
                    isPlaying = obj.optBoolean("playing", false),
                    positionMs = obj.optLong("position_ms", 0L),
                    durationMs = obj.optLong("duration_ms", 0L),
                    volumePercent = if (obj.has("volume")) obj.optInt("volume") else null,
                    isMuted = obj.optBoolean("muted", false),
                    fixedHdmiVolume = obj.optBoolean("fixed_hdmi", false),
                )
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed parsing Companion WS message: ${err.message}", err)
        }
    }

    override suspend fun sendKey(key: RemoteKey): Result<Unit> =
        sendJsonOrFallback("key", JSONObject().put("type", "key").put("code", key.androidKeyCode))

    override suspend fun sendText(text: String): Result<Unit> =
        sendJsonOrFallback("text", JSONObject().put("type", "text").put("value", text))

    override suspend fun sendPointer(event: PointerEvent): Result<Unit> {
        val obj = when (event) {
            is PointerEvent.Move -> JSONObject().put("type", "pointer_move").put("dx", event.dx).put("dy", event.dy)
            is PointerEvent.Tap -> JSONObject().put("type", "pointer_tap").put("x", event.x).put("y", event.y)
            is PointerEvent.Scroll -> JSONObject().put("type", "pointer_scroll").put("dx", event.dx).put("dy", event.dy)
            is PointerEvent.LongPress -> JSONObject().put("type", "pointer_long").put("x", event.x).put("y", event.y)
        }
        return sendJsonOrFallback("pointer", obj)
    }

    override suspend fun sendGamepad(event: GamepadEvent): Result<Unit> =
        sendJsonOrFallback(
            "gamepad",
            JSONObject()
                .put("type", "gamepad")
                .put("code", event.key.androidKeyCode)
                .put("pressed", event.pressed),
        )

    override suspend fun readNowPlaying(): Result<NowPlayingState> = Result.success(_nowPlaying.value)

    override suspend fun sendCastFrame(frame: CastFrame): Result<Unit> = runCatching {
        val ws = socket ?: error("Companion WS not connected")
        val header = byteArrayOf(if (frame.isAudio) 2 else 1, if (frame.isKeyFrame) 1 else 0)
        val packet = header + frame.payload
        if (!ws.send(packet.toByteString())) error("WS cast frame buffer full or closed")
    }

    override suspend fun shell(command: String, timeoutMs: Long): Result<ShellResult> =
        Result.failure(UnsupportedOperationException("Shell commands require ADB transport."))

    override suspend fun installApkStream(
        streams: List<Pair<String, InputStream>>,
        sizes: List<Long>,
        allowDowngrade: Boolean,
        onProgress: (Float) -> Unit,
    ): Result<Unit> = Result.failure(UnsupportedOperationException("APK install requires ADB transport."))

    override suspend fun listFiles(remotePath: String): Result<List<TvFileEntry>> =
        Result.failure(UnsupportedOperationException("File browsing requires ADB transport."))

    override suspend fun pushFile(
        remotePath: String,
        input: InputStream,
        totalBytes: Long,
        onProgress: (TransferProgress) -> Unit,
    ): Result<Unit> = Result.failure(UnsupportedOperationException("File transfer requires ADB transport."))

    override suspend fun pullFile(
        remotePath: String,
        onChunk: suspend (ByteArray, Int) -> Unit,
        onProgress: (TransferProgress) -> Unit,
    ): Result<Unit> = Result.failure(UnsupportedOperationException("File transfer requires ADB transport."))

    override suspend fun readVitals(): Result<TvVitals> =
        Result.failure(UnsupportedOperationException("Vitals require ADB transport."))

    override suspend fun readAppStats(): Result<List<AppProcessStat>> =
        Result.failure(UnsupportedOperationException("App stats require ADB transport."))

    override suspend fun captureScreenshotPng(): Result<ByteArray> =
        Result.failure(UnsupportedOperationException("Screenshot requires ADB transport."))

    override suspend fun readAdbKeys(): Result<List<String>> =
        Result.failure(UnsupportedOperationException("adb_keys require ADB transport."))

    override suspend fun writeAdbKeys(lines: List<String>): Result<Unit> =
        Result.failure(UnsupportedOperationException("adb_keys require ADB transport."))

    companion object {
        private const val TAG = "CompanionWsTransport"
        const val DEFAULT_PORT = 8765
        const val MDNS_SERVICE_TYPE = "_faserf-tv._tcp."
    }
}
