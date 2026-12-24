// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.ha

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.ecosystem.logging.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** Filtered Home Assistant entity model shared across TV Home tab, Smart Feed & Automations. */
data class HaLiveEntity(
    val entityId: String,
    val domain: String,
    val name: String,
    val state: String,
    val detail: String,
    val brightness: Int = -1,
    val currentTemp: String = "",
)

data class HaLiveSnapshot(
    val entities: List<HaLiveEntity> = emptyList(),
    val isConnected: Boolean = false,
    val isSyncing: Boolean = false,
    val fromCache: Boolean = false,
    val lastUpdatedMs: Long = 0L,
    val error: String? = null,
)

/**
 * Shared Home Assistant live state repository:
 * - Instant async disk snapshot hydration (<5 ms off Main thread)
 * - Single foreground WebSocket (`/api/websocket` + `state_changed` deltas)
 * - Filtered interactive domains only (zero bloat in RAM or disk)
 * - Optimistic toggle with rollback on HTTP failure
 * - Zero background CPU when `setForeground(false)` (per `HermesEnergyPolicy`)
 */
class HaLiveStateRepository(
    private val cacheFile: File? = null,
    private val http: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 8_000),
    private val wsHttp: OkHttpClient = FaserfHttpPool.websocketClient(pingIntervalMs = 20_000),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    context: Context? = null,
    private val networkAvailableProvider: (() -> Boolean)? = null,
) {
    private val connectivityManager: ConnectivityManager? =
        context?.applicationContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var networkAvailable: Boolean = true
    private var networkWakeup = CompletableDeferred<Unit>()
    private val entitiesById = ConcurrentHashMap<String, HaLiveEntity>()
    private val _state = MutableStateFlow(HaLiveSnapshot())
    val state: StateFlow<HaLiveSnapshot> = _state.asStateFlow()

    @Volatile private var baseUrl: String = ""
    @Volatile private var token: String = ""
    @Volatile private var foreground: Boolean = false
    @Volatile private var activeSocket: WebSocket? = null
    @Volatile private var cacheLoaded: Boolean = false
    private var wsJob: Job? = null
    private var persistJob: Job? = null
    private val msgId = AtomicInteger(1)
    private val jsonMedia = "application/json".toMediaType()

    fun configure(url: String, accessToken: String) {
        val cleanUrl = url.trim().trimEnd('/')
        val cleanToken = accessToken.trim()
        val changed = cleanUrl != baseUrl || cleanToken != token
        baseUrl = cleanUrl
        token = cleanToken
        if (!cacheLoaded) {
            cacheLoaded = true
            scope.launch { loadDiskSnapshot() }
        }
        if (cleanUrl.isBlank() || cleanToken.isBlank()) {
            stopSocket()
            if (changed) {
                entitiesById.clear()
                _state.value = HaLiveSnapshot()
            }
            return
        }
        if (foreground && (changed || wsJob?.isActive != true)) {
            restartSocket()
        }
    }

    fun pause() = setForeground(false)

    fun resume() = setForeground(true)

    fun setForeground(isForeground: Boolean) {
        if (foreground == isForeground) return
        foreground = isForeground
        if (isForeground) {
            registerNetworkCallback()
            if (baseUrl.isNotBlank() && token.isNotBlank()) restartSocket()
        } else {
            unregisterNetworkCallback()
            stopSocket()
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
        networkAvailable = isOnline()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                networkAvailable = true
                if (!networkWakeup.isCompleted) networkWakeup.complete(Unit)
            }
            override fun onLost(network: Network) {
                networkAvailable = isOnline()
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

    suspend fun refreshNow(): Boolean = withContext(Dispatchers.IO) {
        val url = baseUrl
        val tok = token
        if (url.isBlank() || tok.isBlank()) return@withContext false
        val ws = activeSocket
        if (ws != null && _state.value.isConnected) {
            _state.update { it.copy(isSyncing = true) }
            val sent = ws.send(JSONObject().put("id", msgId.incrementAndGet()).put("type", "get_states").toString())
            if (sent) return@withContext true
        }
        fetchRestFallback(url, tok)
    }

    suspend fun toggle(entityId: String): Boolean = withContext(Dispatchers.IO) {
        val url = baseUrl
        val tok = token
        if (url.isBlank() || tok.isBlank()) return@withContext false
        val previous = entitiesById[entityId] ?: return@withContext false
        val isAction = previous.domain == "scene" || previous.domain == "script"
        val service = if (isAction) "turn_on" else "toggle"

        // Optimistic UI flip for toggleable domains
        if (!isAction) {
            val optimisticState = if (previous.state == "on" || previous.state == "open") "off" else "on"
            val optimistic = previous.copy(state = optimisticState, detail = optimisticState.uppercase())
            entitiesById[entityId] = optimistic
            publishSnapshot(fromCache = false)
        }

        val payload = JSONObject().put("entity_id", entityId).toString().toRequestBody(jsonMedia)
        val ok = runCatching {
            val req = Request.Builder()
                .url("$url/api/services/${previous.domain}/$service")
                .header("Authorization", "Bearer $tok")
                .post(payload)
                .build()
            http.newCall(req).execute().use { it.isSuccessful }
        }.onFailure {
            FaserfLogger.w("HaLiveRepo", "Toggle failed for $entityId: ${it.message}", it)
        }.getOrDefault(false)

        if (!ok && !isAction) {
            // Rollback optimistic update on failure
            entitiesById[entityId] = previous
            publishSnapshot(fromCache = false, error = "Toggle failed for ${previous.name}")
        } else if (ok && !isAction) {
            schedulePersist()
        }
        ok
    }

    internal fun applyStatesArray(arr: JSONArray) {
        val fresh = HashMap<String, HaLiveEntity>(arr.length() / 4)
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val entity = parseEntity(obj) ?: continue
            fresh[entity.entityId] = entity
        }
        entitiesById.clear()
        entitiesById.putAll(fresh)
        publishSnapshot(isSyncing = false, fromCache = false, error = null)
        schedulePersist()
    }

    internal fun applyStateDelta(entityId: String, newStateObj: JSONObject?) {
        val domain = entityId.substringBefore('.')
        if (domain !in SUPPORTED_DOMAINS) return
        val parsed = newStateObj?.let(::parseEntity)
        if (parsed == null) {
            if (entitiesById.remove(entityId) != null) {
                publishSnapshot(fromCache = false)
                schedulePersist()
            }
        } else {
            entitiesById[entityId] = parsed
            publishSnapshot(fromCache = false)
            schedulePersist()
        }
    }

    private fun restartSocket() {
        stopSocket()
        wsJob = scope.launch { runWebSocketLoop() }
    }

    private fun stopSocket() {
        wsJob?.cancel()
        wsJob = null
        activeSocket?.close(1000, "background")
        activeSocket = null
        _state.update { it.copy(isConnected = false, isSyncing = false) }
    }

    private suspend fun runWebSocketLoop() {
        var backoffMs = 1_000L
        while (scope.isActive && foreground && baseUrl.isNotBlank() && token.isNotBlank()) {
            if (!isOnline()) {
                _state.update { it.copy(isConnected = false, isSyncing = false) }
                val wait = CompletableDeferred<Unit>().also { networkWakeup = it }
                if (connectivityManager != null) {
                    wait.await()
                } else {
                    delay(5_000L)
                }
                continue
            }
            val url = baseUrl
            val tok = token
            val wsUrl = url.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/api/websocket"
            val ended = CompletableDeferred<Unit>()
            val statesReqId = msgId.incrementAndGet()
            val subReqId = msgId.incrementAndGet()
            var authFailed = false

            _state.update { it.copy(isSyncing = true) }
            val listener = object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                    when (msg.optString("type")) {
                        "auth_required" -> webSocket.send(
                            JSONObject().put("type", "auth").put("access_token", tok).toString(),
                        )
                        "auth_ok" -> {
                            backoffMs = 1_000L
                            _state.update { it.copy(isConnected = true, isSyncing = true, error = null) }
                            webSocket.send(JSONObject().put("id", statesReqId).put("type", "get_states").toString())
                            webSocket.send(
                                JSONObject().put("id", subReqId).put("type", "subscribe_events")
                                    .put("event_type", "state_changed").toString(),
                            )
                        }
                        "auth_invalid" -> {
                            authFailed = true
                            _state.update { it.copy(isConnected = false, isSyncing = false, error = "Auth rejected") }
                            ended.complete(Unit)
                        }
                        "result" -> {
                            if (msg.optBoolean("success")) {
                                msg.optJSONArray("result")?.let(::applyStatesArray)
                            }
                        }
                        "event" -> {
                            val ev = msg.optJSONObject("event") ?: return
                            if (ev.optString("event_type") != "state_changed") return
                            val data = ev.optJSONObject("data") ?: return
                            applyStateDelta(data.optString("entity_id"), data.optJSONObject("new_state"))
                        }
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (!ended.isCompleted) ended.complete(Unit)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (!ended.isCompleted) ended.complete(Unit)
                }
            }

            try {
                val sock = wsHttp.newWebSocket(Request.Builder().url(wsUrl).build(), listener)
                activeSocket = sock
                ended.await()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                FaserfLogger.w("HaLiveRepo", "WebSocket error: ${err.message}", err)
            } finally {
                activeSocket?.cancel()
                activeSocket = null
                _state.update { it.copy(isConnected = false, isSyncing = false) }
            }

            if (authFailed || !foreground) return
            // One quick REST sync if WebSocket drops and we still have no cached data.
            if (entitiesById.isEmpty()) fetchRestFallback(url, tok)
            delay(backoffMs + Random.nextLong(300L))
            backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
        }
    }

    private suspend fun fetchRestFallback(url: String, tok: String): Boolean = withContext(Dispatchers.IO) {
        _state.update { it.copy(isSyncing = true) }
        val ok = runCatching {
            val req = Request.Builder().url("$url/api/states").header("Authorization", "Bearer $tok").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                applyStatesArray(JSONArray(resp.body?.string().orEmpty()))
                true
            }
        }.onFailure {
            FaserfLogger.w("HaLiveRepo", "REST fallback failed: ${it.message}", it)
        }.getOrDefault(false)
        if (!ok) _state.update { it.copy(isSyncing = false, error = "Home Assistant unreachable") }
        ok
    }

    private fun publishSnapshot(
        isSyncing: Boolean = _state.value.isSyncing,
        fromCache: Boolean = _state.value.fromCache,
        error: String? = _state.value.error,
    ) {
        val sorted = entitiesById.values.sortedWith(
            compareByDescending<HaLiveEntity> { it.state == "on" || it.state == "playing" || it.state == "open" }
                .thenBy { it.name.lowercase() },
        )
        _state.value = HaLiveSnapshot(
            entities = sorted,
            isConnected = activeSocket != null && _state.value.isConnected,
            isSyncing = isSyncing,
            fromCache = fromCache,
            lastUpdatedMs = clockMs(),
            error = error,
        )
    }

    private fun schedulePersist() {
        val file = cacheFile ?: return
        persistJob?.cancel()
        persistJob = scope.launch {
            delay(500L)
            runCatching {
                val arr = JSONArray()
                entitiesById.values.forEach { e ->
                    arr.put(
                        JSONObject()
                            .put("id", e.entityId)
                            .put("d", e.domain)
                            .put("n", e.name)
                            .put("s", e.state)
                            .put("dt", e.detail)
                            .put("b", e.brightness)
                            .put("t", e.currentTemp),
                    )
                }
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(arr.toString(), Charsets.UTF_8)
                if (!tmp.renameTo(file)) {
                    file.writeText(arr.toString(), Charsets.UTF_8)
                    tmp.delete()
                }
            }.onFailure { FaserfLogger.w("HaLiveRepo", "Failed saving HA snapshot", it) }
        }
    }

    private fun loadDiskSnapshot() {
        val file = cacheFile ?: return
        if (!file.exists()) return
        runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            var added = 0
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank()) continue
                val entity = HaLiveEntity(
                    entityId = id,
                    domain = o.optString("d"),
                    name = o.optString("n"),
                    state = o.optString("s"),
                    detail = o.optString("dt"),
                    brightness = o.optInt("b", -1),
                    currentTemp = o.optString("t"),
                )
                if (entitiesById.putIfAbsent(id, entity) == null) added++
            }
            if (added > 0) publishSnapshot(fromCache = true)
        }.onFailure { FaserfLogger.w("HaLiveRepo", "Failed loading HA snapshot", it) }
    }

    companion object {
        val SUPPORTED_DOMAINS: Set<String> = setOf("light", "switch", "scene", "script", "cover", "climate", "media_player")

        fun parseEntity(obj: JSONObject): HaLiveEntity? {
            val eid = obj.optString("entity_id")
            val domain = eid.substringBefore('.')
            if (domain !in SUPPORTED_DOMAINS) return null
            val state = obj.optString("state")
            if (state == "unavailable" || state == "unknown" || state.isBlank()) return null
            val attrs = obj.optJSONObject("attributes") ?: JSONObject()
            val name = attrs.optString("friendly_name", eid).ifBlank { eid }
            val brightness = if (domain == "light") attrs.optInt("brightness", -1) else -1
            val currentTemp = if (domain == "climate") attrs.optString("current_temperature") else ""
            val detail = when (domain) {
                "light" -> if (state == "on" && brightness >= 0) "${brightness * 100 / 255}%" else state.uppercase()
                "climate" -> if (currentTemp.isNotBlank()) "${currentTemp}°C · ${state.uppercase()}" else state.uppercase()
                else -> state.uppercase()
            }
            return HaLiveEntity(eid, domain, name, state, detail, brightness, currentTemp)
        }
    }
}
