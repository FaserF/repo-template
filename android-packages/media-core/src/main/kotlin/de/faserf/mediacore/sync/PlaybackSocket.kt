package de.faserf.mediacore.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

data class PlaybackTrack(
    val id: String = "",
    val uri: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val artworkUrl: String = "",
    val durationMs: Long = 0L,
    val source: String = "",
    val streamUrl: String = "",
    val isrc: String = "",
    val serverId: String = "",
)

data class PlaybackDevice(
    val deviceId: String,
    val deviceName: String,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
)

data class PlaybackSnapshot(
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 1f,
    val shuffle: Boolean = false,
    val repeat: String = "off",
    val track: PlaybackTrack? = null,
    val queue: List<PlaybackTrack> = emptyList(),
    val activeCastTarget: String? = null,
    val activeDeviceId: String? = null,
    val devices: List<PlaybackDevice> = emptyList(),
    val rev: Long = 0L,
)

enum class ConnectionPhase { IDLE, CONNECTING, CONNECTED, RECONNECTING, CLOSED }

object BackoffSchedule {
    fun delayMs(attempt: Int, baseMs: Long = 1000L, maxMs: Long = 30000L, jitterFactor: Double = 0.2, randomUnit: Double = Random.nextDouble()): Long {
        val raw = min(maxMs.toDouble(), baseMs * 2.0.pow(attempt.coerceAtLeast(0))).toLong()
        if (jitterFactor <= 0.0) return raw
        return (raw + ((randomUnit * 2.0 - 1.0) * raw * jitterFactor).toLong()).coerceAtLeast(100L)
    }
}

object PlaybackStateReducer {
    fun parseTrack(o: JSONObject?): PlaybackTrack? = o?.let {
        PlaybackTrack(
            id = it.optString("id"), uri = it.optString("uri"), title = it.optString("title"),
            artist = it.optString("artist"), album = it.optString("album"),
            artworkUrl = it.optString("artwork_url").ifBlank { it.optString("image_url") },
            durationMs = it.optLong("duration_ms", 0L),
            source = it.optString("source").ifBlank { it.optString("provider") },
            streamUrl = it.optString("stream_url").ifBlank { it.optString("url") },
            isrc = it.optString("isrc"),
            serverId = it.optString("server_id"),
        )
    }

    private fun parseTracks(arr: JSONArray?): List<PlaybackTrack> =
        if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { parseTrack(arr.optJSONObject(it)) }

    private fun parseDevices(arr: JSONArray?): List<PlaybackDevice> =
        if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("device_id").ifBlank { return@mapNotNull null }
            PlaybackDevice(id, o.optString("device_name", id), o.optBoolean("is_playing"), o.optLong("position_ms"))
        }

    fun apply(current: PlaybackSnapshot, msg: JSONObject): PlaybackSnapshot {
        val type = msg.optString("type")
        if (type != "snapshot" && type != "state") return current
        val st = msg.optJSONObject("state") ?: return current
        val rev = if (msg.has("rev")) msg.optLong("rev") else st.optLong("rev", current.rev + 1)
        if (type == "state" && rev < current.rev) return current
        val base = if (type == "snapshot") PlaybackSnapshot() else current
        return base.copy(
            isPlaying = if (st.has("is_playing")) st.optBoolean("is_playing") else base.isPlaying,
            positionMs = if (st.has("position_ms")) st.optLong("position_ms") else base.positionMs,
            durationMs = if (st.has("duration_ms")) st.optLong("duration_ms") else base.durationMs,
            volume = if (st.has("volume")) st.optDouble("volume").toFloat() else base.volume,
            shuffle = if (st.has("shuffle")) st.optBoolean("shuffle") else base.shuffle,
            repeat = if (st.has("repeat")) st.optString("repeat") else base.repeat,
            track = if (st.has("track")) parseTrack(st.optJSONObject("track")) else base.track,
            queue = if (st.has("user_queue")) parseTracks(st.optJSONArray("user_queue")) else base.queue,
            activeCastTarget = if (st.has("active_cast_target")) st.optString("active_cast_target").ifBlank { null } else base.activeCastTarget,
            activeDeviceId = if (st.has("active_device_id")) st.optString("active_device_id").ifBlank { null } else base.activeDeviceId,
            devices = if (st.has("devices")) parseDevices(st.optJSONArray("devices")) else base.devices,
            rev = rev,
        )
    }

    fun buildWsUrl(baseUrl: String, token: String, path: String = "/api/ws/playback"): String {
        val wsBase = baseUrl.trim().trimEnd('/').replaceFirst(Regex("^http", RegexOption.IGNORE_CASE), "ws")
        val sep = if (path.contains("?")) "&" else "?"
        return if (token.isNotBlank()) "$wsBase$path${sep}token=${URLEncoder.encode(token, "UTF-8")}" else "$wsBase$path"
    }
}

class PlaybackSocket(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    private val http: OkHttpClient = FaserfHttpPool.websocketClient(pingIntervalMs = 20_000),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    context: Context? = null,
    private val networkAvailableProvider: (() -> Boolean)? = null,
) {
    private val connectivityManager: ConnectivityManager? =
        context?.applicationContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var paused = false
    private val _state = MutableStateFlow(PlaybackSnapshot())
    val state: StateFlow<PlaybackSnapshot> = _state.asStateFlow()
    private val _phase = MutableStateFlow(ConnectionPhase.IDLE)
    val phase: StateFlow<ConnectionPhase> = _phase.asStateFlow()
    private val _remoteCommands = MutableSharedFlow<JSONObject>(extraBufferCapacity = 16)
    val remoteCommands: SharedFlow<JSONObject> = _remoteCommands.asSharedFlow()
    private var socket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var attempt = 0
    private var closedManually = false
    private val reqSeq = AtomicInteger(0)
    private val pendingAcks = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    fun pause() {
        paused = true
        unregisterNetworkCallback()
        reconnectJob?.cancel(); reconnectJob = null
        socket?.close(1000, "paused"); socket = null
        _phase.value = ConnectionPhase.IDLE
    }

    fun resume() {
        paused = false
        registerNetworkCallback()
        if (isOnline()) connect()
    }

    fun connect() {
        val base = baseUrlProvider().trim()
        if (base.isBlank() || socket != null || paused) return
        registerNetworkCallback()
        if (!isOnline()) {
            _phase.value = ConnectionPhase.IDLE
            return
        }
        closedManually = false
        _phase.value = if (attempt > 0) ConnectionPhase.RECONNECTING else ConnectionPhase.CONNECTING
        socket = http.newWebSocket(Request.Builder().url(PlaybackStateReducer.buildWsUrl(base, tokenProvider())).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { attempt = 0; _phase.value = ConnectionPhase.CONNECTED }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (msg.optString("type")) {
                    "ping" -> webSocket.send(JSONObject().put("type", "pong").toString())
                    "ack" -> pendingAcks.remove(msg.optString("request_id"))?.complete(msg.optBoolean("ok", false))
                    "remote_command" -> _remoteCommands.tryEmit(msg)
                    "snapshot", "state" -> _state.value = PlaybackStateReducer.apply(_state.value, msg)
                }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = handleDisconnect()
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = handleDisconnect()
        })
    }

    private fun handleDisconnect() {
        socket = null
        pendingAcks.values.forEach { it.complete(false) }
        pendingAcks.clear()
        if (closedManually || paused) {
            _phase.value = if (closedManually) ConnectionPhase.CLOSED else ConnectionPhase.IDLE
            return
        }
        if (!isOnline()) {
            _phase.value = ConnectionPhase.IDLE
            return
        }
        val waitMs = BackoffSchedule.delayMs(attempt++)
        _phase.value = ConnectionPhase.RECONNECTING
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(waitMs)
            if (!closedManually && !paused && isOnline()) connect()
        }
    }

    private fun isOnline(): Boolean {
        networkAvailableProvider?.let { return it() }
        val cm = connectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun registerNetworkCallback() {
        val cm = connectivityManager ?: return
        if (networkCallback != null) return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (!closedManually && !paused && socket == null) connect()
            }
        }
        runCatching {
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
        }
    }

    private fun unregisterNetworkCallback() {
        val cm = connectivityManager ?: return
        val cb = networkCallback ?: return
        networkCallback = null
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    suspend fun sendCommand(command: JSONObject, timeoutMs: Long = 6000L): Boolean {
        val ws = socket ?: return false
        val id = "cmd_${reqSeq.incrementAndGet()}_${System.currentTimeMillis()}"
        val deferred = CompletableDeferred<Boolean>()
        pendingAcks[id] = deferred
        val payload = JSONObject(command.toString()).put("type", "command").put("request_id", id)
        if (!ws.send(payload.toString())) { pendingAcks.remove(id); return false }
        val ok = withTimeoutOrNull(timeoutMs) { deferred.await() } ?: false
        pendingAcks.remove(id)
        return ok
    }

    fun sendReport(deviceId: String, deviceName: String, positionMs: Long, isPlaying: Boolean, track: PlaybackTrack?) {
        val ws = socket ?: return
        val obj = JSONObject().put("type", "report").put("device_id", deviceId).put("device_name", deviceName)
            .put("position_ms", positionMs).put("is_playing", isPlaying)
        if (track != null) obj.put("track", JSONObject().put("id", track.id).put("uri", track.uri).put("title", track.title).put("artist", track.artist).put("album", track.album).put("artwork_url", track.artworkUrl).put("duration_ms", track.durationMs))
        ws.send(obj.toString())
    }

    fun close() {
        closedManually = true
        paused = false
        unregisterNetworkCallback()
        reconnectJob?.cancel(); reconnectJob = null
        socket?.close(1000, "client_close"); socket = null
        _phase.value = ConnectionPhase.CLOSED
    }
}
