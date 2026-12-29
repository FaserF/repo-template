// SPDX-License-Identifier: MIT
package de.faserf.tvremote.transport

import de.faserf.ecosystem.http.FaserfHttpPool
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

/** Optional MQTT fallback bridge used when neither WS nor ADB is reachable. */
fun interface MqttFallbackBridge {
    suspend fun publishCommand(topicSuffix: String, payloadJson: String): Result<Unit>
}

/**
 * Low-latency (<5 ms LAN) Companion WebSocket + REST transport (`_faserf-tv._tcp` on port 8765).
 * Aligns strictly with `TvCompanionServer.kt` (`/ws`, `/ws/cast`, `POST /api/v1/pair`, and `/api/v1/` endpoints).
 */
class CompanionWsTransport(
    override val host: String,
    override val port: Int = DEFAULT_PORT,
    authToken: String = "",
    private val mqttFallback: MqttFallbackBridge? = null,
    private val httpClient: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 0, pingIntervalMs = 15_000),
) : TvTransport {
    override val kind: TransportKind = TransportKind.COMPANION_WS
    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _nowPlaying = MutableStateFlow(NowPlayingState())
    val nowPlayingFlow: StateFlow<NowPlayingState> = _nowPlaying.asStateFlow()

    @Volatile private var currentToken: String = authToken
    @Volatile private var socket: WebSocket? = null
    @Volatile private var castSocket: WebSocket? = null
    private val rest = CompanionRestClient(host, port, { currentToken }, httpClient)

    fun updateAuthToken(token: String) {
        currentToken = token.trim()
    }

    suspend fun pairWithPin(pin: String, deviceName: String = "SmartHome Remote"): Result<String> =
        rest.pairWithPin(pin, deviceName).onSuccess { token ->
            currentToken = token
        }

    override suspend fun connect(): Result<Unit> = runCatching {
        _connectionState.value = ConnectionState.CONNECTING
        val reqBuilder = Request.Builder().url("ws://$host:$port/ws")
        if (currentToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $currentToken")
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
                _connectionState.value = if (response?.code == 401) ConnectionState.AWAITING_AUTH else ConnectionState.ERROR
                FaserfLogger.w(TAG, "Companion WS failure ($host:$port): ${t.message}", t)
            }
        })
    }

    override suspend fun disconnect() {
        runCatching { castSocket?.close(1000, "disconnect") }
        runCatching { socket?.close(1000, "disconnect") }.onFailure { err ->
            FaserfLogger.w(TAG, "Companion WS close error: ${err.message}", err)
        }
        castSocket = null
        socket = null
        _connectionState.value = ConnectionState.DISCONNECTED
    }

    private fun ensureCastSocket(): WebSocket? {
        castSocket?.let { return it }
        val reqBuilder = Request.Builder().url("ws://$host:$port/ws/cast")
        if (currentToken.isNotBlank()) reqBuilder.header("Authorization", "Bearer $currentToken")
        val ws = httpClient.newWebSocket(reqBuilder.build(), object : WebSocketListener() {
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                castSocket = null
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                castSocket = null
            }
        })
        castSocket = ws
        return ws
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
            when (obj.optString("type")) {
                "now_playing" -> {
                    val data = obj.optJSONObject("data") ?: obj
                    _nowPlaying.value = parseNowPlayingJson(data)
                }
                "vitals" -> {
                    val data = obj.optJSONObject("data") ?: obj
                    val parsed = parseVitalsNowPlayingJson(data)
                    if (parsed != null) _nowPlaying.value = parsed
                }
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed parsing Companion WS message: ${err.message}", err)
        }
    }

    suspend fun sendMediaCommand(
        action: String,
        deltaMs: Long? = null,
        positionMs: Long? = null,
        speed: Float? = null,
        volumePercent: Int? = null,
    ): Result<Unit> {
        val payload = JSONObject()
            .put("type", "media_cmd")
            .put("action", action)
        if (deltaMs != null) payload.put("delta_ms", deltaMs)
        if (positionMs != null) payload.put("position_ms", positionMs)
        if (speed != null) payload.put("speed", speed.toDouble())
        if (volumePercent != null) payload.put("volume_percent", volumePercent)
        return sendJsonOrFallback("media_cmd", payload)
    }

    override suspend fun sendKey(key: RemoteKey): Result<Unit> =
        sendJsonOrFallback("key", buildKeyPayload(key))

    override suspend fun sendText(text: String): Result<Unit> =
        sendJsonOrFallback("text", buildTextPayload(text))

    override suspend fun sendPointer(event: PointerEvent): Result<Unit> =
        sendJsonOrFallback(if (event is PointerEvent.Scroll) "scroll" else "pointer", buildPointerPayload(event))

    override suspend fun sendGamepad(event: GamepadEvent): Result<Unit> =
        sendJsonOrFallback("gamepad", buildGamepadPayload(event))

    suspend fun launchApp(packageName: String): Result<Unit> =
        rest.postJson("/api/v1/apps/launch", buildAppLaunchPayload(packageName)).map { Unit }

    suspend fun listApps(): Result<JSONObject> = rest.getJson("/api/v1/apps")

    suspend fun forceStopApp(packageName: String): Result<Unit> =
        rest.postJson("/api/v1/processes/stop", JSONObject().put("package", packageName.trim())).map { Unit }

    suspend fun uninstallApp(packageName: String): Result<Unit> =
        rest.postJson("/api/v1/apps/uninstall", JSONObject().put("package", packageName.trim())).map { Unit }

    suspend fun deleteFile(remotePath: String): Result<Unit> =
        rest.deleteJson("/api/v1/files?path=${CompanionRestClient.encodeRelativePath(remotePath)}").map { Unit }

    suspend fun debloat(packages: List<String>): Result<JSONObject> =
        rest.postJson("/api/v1/debloat/apply", JSONObject().put("packages", JSONArray(packages)))

    suspend fun switchHomeLauncher(componentOrPackage: String): Result<Unit> =
        rest.postJson("/api/v1/launcher/set_home", JSONObject().put("component", componentOrPackage.trim())).map { Unit }

    suspend fun readMediaArtwork(): Result<ByteArray> =
        rest.getBytes("/api/v1/media/artwork")

    override suspend fun readNowPlaying(): Result<NowPlayingState> = Result.success(_nowPlaying.value)

    override suspend fun sendCastFrame(frame: CastFrame): Result<Unit> = runCatching {
        val ws = ensureCastSocket() ?: error("Companion cast WS unavailable")
        val header = byteArrayOf(if (frame.isAudio) 2 else 1, if (frame.isKeyFrame) 1 else 0)
        if (!ws.send((header + frame.payload).toByteString())) error("WS cast frame buffer full or closed")
    }

    override suspend fun shell(command: String, timeoutMs: Long): Result<ShellResult> =
        rest.postJson("/api/v1/shell", JSONObject().put("command", command)).map { json ->
            ShellResult(
                stdout = json.optString("output"),
                stderr = json.optString("error"),
                exitCode = if (json.optBoolean("ok", true)) 0 else 1,
            )
        }

    override suspend fun installApkStream(
        streams: List<Pair<String, InputStream>>,
        sizes: List<Long>,
        allowDowngrade: Boolean,
        onProgress: (Float) -> Unit,
    ): Result<Unit> = runCatching {
        require(streams.isNotEmpty()) { "No APK stream supplied" }
        val (name, input) = streams.first()
        val bytes = input.readBytes()
        onProgress(0.5f)
        rest.uploadStream("/api/v1/install", name, bytes).getOrThrow()
        onProgress(1f)
    }

    override suspend fun listFiles(remotePath: String): Result<List<TvFileEntry>> {
        val enc = CompanionRestClient.encodeRelativePath(remotePath)
        return rest.getJson("/api/v1/files?path=$enc").map { CompanionRestClient.parseFiles(remotePath, it) }
    }

    override suspend fun pushFile(
        remotePath: String,
        input: InputStream,
        totalBytes: Long,
        onProgress: (TransferProgress) -> Unit,
    ): Result<Unit> = rest.uploadFileStream(remotePath, input, totalBytes, onProgress)

    override suspend fun pullFile(
        remotePath: String,
        onChunk: suspend (ByteArray, Int) -> Unit,
        onProgress: (TransferProgress) -> Unit,
    ): Result<Unit> = rest.downloadStream(remotePath, onChunk, onProgress)

    override suspend fun readVitals(): Result<TvVitals> =
        rest.getJson("/api/v1/vitals").map(CompanionRestClient::parseVitals)

    override suspend fun readAppStats(): Result<List<AppProcessStat>> =
        rest.getJson("/api/v1/app_stats").map(CompanionRestClient::parseAppStats)

    override suspend fun captureScreenshotPng(): Result<ByteArray> =
        rest.getBytes("/api/v1/screenshot")

    override suspend fun readAdbKeys(): Result<List<String>> =
        rest.getJson("/api/v1/access").map { json ->
            val arr = json.optJSONArray("devices") ?: JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                "${o.optString("fingerprint_sha256")} ${o.optString("name")}".trim()
            }
        }

    override suspend fun writeAdbKeys(lines: List<String>): Result<Unit> =
        Result.failure(UnsupportedOperationException("Direct adb_keys write requires ADB transport."))

    companion object {
        private const val TAG = "CompanionWsTransport"
        const val DEFAULT_PORT = 8765
        const val MDNS_SERVICE_TYPE = "_faserf-tv._tcp."

        fun buildKeyPayload(key: RemoteKey): JSONObject =
            JSONObject().put("type", "key").put("key", key.name).put("code", key.androidKeyCode)

        fun buildTextPayload(text: String): JSONObject =
            JSONObject().put("type", "text").put("text", text)

        fun buildPointerPayload(event: PointerEvent): JSONObject = when (event) {
            is PointerEvent.Move -> JSONObject().put("type", "pointer").put("action", "move").put("dx", event.dx).put("dy", event.dy).put("click", false)
            is PointerEvent.Tap -> JSONObject().put("type", "pointer").put("action", "tap").put("x", event.x).put("y", event.y).put("click", true)
            is PointerEvent.Scroll -> JSONObject().put("type", "scroll").put("dx", event.dx).put("dy", event.dy)
            is PointerEvent.LongPress -> JSONObject().put("type", "pointer").put("action", "long_press").put("x", event.x).put("y", event.y).put("click", false)
        }

        fun buildGamepadPayload(event: GamepadEvent): JSONObject =
            JSONObject().put("type", "gamepad").put("key", event.key.name).put("code", event.key.androidKeyCode).put("pressed", event.pressed)

        fun buildAppLaunchPayload(packageName: String): JSONObject =
            JSONObject().put("type", "app_launch").put("package", packageName.trim())

        fun parseNowPlayingJson(data: JSONObject): NowPlayingState {
            val stateStr = data.optString("state").lowercase()
            val title = data.optString("title")
            val isPlaying = if (data.has("playing")) data.optBoolean("playing", false) else stateStr == "playing"
            val active = if (data.has("active")) data.optBoolean("active", false) else title.isNotBlank() || isPlaying
            val volPct = when {
                data.has("volume") && !data.isNull("volume") -> data.optInt("volume")
                data.has("volume_level") && !data.isNull("volume_level") -> (data.optDouble("volume_level", 0.0) * 100.0).toInt()
                else -> null
            }
            return NowPlayingState(
                title = title,
                artist = data.optString("artist"),
                album = data.optString("album"),
                artworkUri = data.optString("artwork_uri"),
                appPackage = data.optString("package").ifBlank { data.optString("app_id") },
                appLabel = data.optString("app_label"),
                isPlaying = isPlaying,
                isActive = active,
                canSkipNext = data.optBoolean("can_skip_next", false),
                canSkipPrev = data.optBoolean("can_skip_prev", false),
                positionMs = data.optLong("position_ms", 0L).coerceAtLeast(0L),
                durationMs = data.optLong("duration_ms", 0L).coerceAtLeast(0L),
                volumePercent = volPct?.coerceIn(0, 100),
                isMuted = data.optBoolean("muted", data.optBoolean("is_volume_muted", false)),
                fixedHdmiVolume = data.optBoolean("fixed_hdmi", false),
            )
        }

        fun parseVitalsNowPlayingJson(data: JSONObject): NowPlayingState? {
            val np = data.optJSONObject("now_playing")
            val media = data.optJSONObject("media")
            if (np == null && media == null) return null
            val base = parseNowPlayingJson(np ?: media ?: return null)
            val fgPkg = data.optString("foreground_app").ifBlank { data.optString("foreground") }
            val fgLabel = data.optString("foreground_app_name")
            val volPct = base.volumePercent ?: when {
                media?.has("volume_level") == true && !media.isNull("volume_level") -> (media.optDouble("volume_level", 0.0) * 100.0).toInt()
                data.has("volume_level") && !data.isNull("volume_level") -> (data.optDouble("volume_level", 0.0) * 100.0).toInt()
                else -> null
            }?.coerceIn(0, 100)
            val muted = if (np?.has("muted") == true) {
                base.isMuted
            } else {
                media?.optBoolean("is_volume_muted", data.optBoolean("is_volume_muted", false)) ?: base.isMuted
            }
            return base.copy(
                appPackage = base.appPackage.ifBlank { media?.optString("app_id").orEmpty() },
                title = base.title.ifBlank { media?.optString("title").orEmpty() },
                artist = base.artist.ifBlank { media?.optString("artist").orEmpty() },
                foregroundPackage = fgPkg,
                foregroundLabel = fgLabel,
                volumePercent = volPct,
                isMuted = muted,
            )
        }
    }
}
