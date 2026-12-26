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
    val areaName: String = "",
    val targetTemp: Double? = null,
    val coverPosition: Int = -1,
    val mediaTitle: String = "",
    val isMuted: Boolean = false,
    val hiddenBy: String = "",
    val disabledBy: String = "",
    val restored: Boolean = false,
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
    private val registryMetaById = ConcurrentHashMap<String, HaEntityRegistryMeta>()
    private val areasById = ConcurrentHashMap<String, String>()
    @Volatile private var excludedPatterns: Set<String> = emptySet()
    @Volatile private var includeHidden: Boolean = false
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
        val (service, optimisticFlip) = HaLiveServiceActions.resolveToggleService(previous)
        if (optimisticFlip) {
            entitiesById[entityId] = HaLiveServiceActions.optimisticToggle(previous)
            publishSnapshot(fromCache = false)
        }
        val ok = HaLiveServiceActions.postService(http, url, tok, previous.domain, service, entityId)
        if (!ok && optimisticFlip) {
            entitiesById[entityId] = previous
            publishSnapshot(fromCache = false, error = "Toggle failed for ${previous.name}")
        } else if (ok && optimisticFlip) {
            schedulePersist()
        }
        ok
    }

    suspend fun callService(
        domain: String,
        service: String,
        entityId: String,
        extra: Map<String, Any> = emptyMap(),
    ): Boolean = withContext(Dispatchers.IO) {
        val url = baseUrl
        val tok = token
        if (url.isBlank() || tok.isBlank()) return@withContext false
        HaLiveServiceActions.postService(http, url, tok, domain, service, entityId, extra)
    }

    suspend fun setLightBrightness(entityId: String, percent: Int): Boolean = withContext(Dispatchers.IO) {
        val pct = percent.coerceIn(0, 100)
        val url = baseUrl
        val tok = token
        if (url.isBlank() || tok.isBlank()) return@withContext false
        val previous = entitiesById[entityId] ?: return@withContext false
        val optimistic = if (pct <= 0) {
            previous.copy(state = "off", brightness = 0, detail = "OFF")
        } else {
            val raw = (pct * 255 / 100).coerceIn(1, 255)
            previous.copy(state = "on", brightness = raw, detail = "$pct%")
        }
        entitiesById[entityId] = optimistic
        publishSnapshot(fromCache = false)
        val ok = if (pct <= 0) {
            HaLiveServiceActions.postService(http, url, tok, "light", "turn_off", entityId)
        } else {
            HaLiveServiceActions.postService(http, url, tok, "light", "turn_on", entityId, mapOf("brightness_pct" to pct))
        }
        if (!ok) {
            entitiesById[entityId] = previous
            publishSnapshot(fromCache = false, error = "Brightness update failed for ${previous.name}")
        } else {
            schedulePersist()
        }
        ok
    }

    suspend fun setClimateTemperature(entityId: String, tempC: Double): Boolean = withContext(Dispatchers.IO) {
        val url = baseUrl
        val tok = token
        if (url.isBlank() || tok.isBlank()) return@withContext false
        val previous = entitiesById[entityId] ?: return@withContext false
        val clamped = tempC.coerceIn(5.0, 35.0)
        entitiesById[entityId] = previous.copy(targetTemp = clamped)
        publishSnapshot(fromCache = false)
        val ok = HaLiveServiceActions.postService(http, url, tok, "climate", "set_temperature", entityId, mapOf("temperature" to clamped))
        if (!ok) {
            entitiesById[entityId] = previous
            publishSnapshot(fromCache = false, error = "Temperature update failed for ${previous.name}")
        } else {
            schedulePersist()
        }
        ok
    }

    suspend fun setCoverAction(entityId: String, open: Boolean): Boolean = withContext(Dispatchers.IO) {
        val url = baseUrl
        val tok = token
        if (url.isBlank() || tok.isBlank()) return@withContext false
        val previous = entitiesById[entityId] ?: return@withContext false
        val nextState = if (open) "open" else "closed"
        entitiesById[entityId] = previous.copy(state = nextState, detail = nextState.uppercase())
        publishSnapshot(fromCache = false)
        val service = if (open) "open_cover" else "close_cover"
        val ok = HaLiveServiceActions.postService(http, url, tok, "cover", service, entityId)
        if (!ok) {
            entitiesById[entityId] = previous
            publishSnapshot(fromCache = false, error = "Cover update failed for ${previous.name}")
        } else {
            schedulePersist()
        }
        ok
    }

    suspend fun mediaPlayPause(entityId: String): Boolean = toggle(entityId)

    suspend fun setLockState(entityId: String, lock: Boolean): Boolean = withContext(Dispatchers.IO) {
        val url = baseUrl
        val tok = token
        if (url.isBlank() || tok.isBlank()) return@withContext false
        val previous = entitiesById[entityId] ?: return@withContext false
        val nextState = if (lock) "locked" else "unlocked"
        entitiesById[entityId] = previous.copy(state = nextState, detail = nextState.uppercase())
        publishSnapshot(fromCache = false)
        val ok = HaLiveServiceActions.postService(http, url, tok, "lock", if (lock) "lock" else "unlock", entityId)
        if (!ok) {
            entitiesById[entityId] = previous
            publishSnapshot(fromCache = false, error = "Lock update failed for ${previous.name}")
        } else {
            schedulePersist()
        }
        ok
    }

    fun setExclusionConfig(patterns: Collection<String>, includeHidden: Boolean = false) {
        val nextPatterns = patterns.map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
        if (nextPatterns == excludedPatterns && includeHidden == this.includeHidden) return
        excludedPatterns = nextPatterns
        this.includeHidden = includeHidden
        publishSnapshot(fromCache = _state.value.fromCache)
    }

    fun rawEntities(): List<HaLiveEntity> = entitiesById.values.toList()

    internal fun applyAreaRegistryArray(arr: JSONArray) {
        areasById.clear()
        areasById.putAll(HaLiveRegistrySync.parseAreasArray(arr))
        reapplyRegistryMetadata()
    }

    internal fun applyEntityRegistryArray(arr: JSONArray) {
        registryMetaById.clear()
        registryMetaById.putAll(HaLiveRegistrySync.parseEntityRegistryArray(arr))
        reapplyRegistryMetadata()
    }

    private fun reapplyRegistryMetadata() {
        var changed = false
        for ((eid, entity) in entitiesById) {
            val meta = registryMetaById[eid] ?: continue
            val area = areasById[meta.areaId].orEmpty().ifBlank { entity.areaName }
            val updated = entity.copy(hiddenBy = meta.hiddenBy, disabledBy = meta.disabledBy, areaName = area)
            if (updated != entity) {
                entitiesById[eid] = updated
                changed = true
            }
        }
        if (changed) {
            publishSnapshot(fromCache = false)
            schedulePersist()
        }
    }

    internal fun applyStatesArray(arr: JSONArray) {
        val fresh = HashMap<String, HaLiveEntity>(arr.length() / 4)
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val eid = obj.optString("entity_id")
            val meta = registryMetaById[eid]
            val area = meta?.areaId?.let { areasById[it].orEmpty() }.orEmpty()
            val entity = HaLiveServiceActions.parseEntity(obj, meta?.hiddenBy.orEmpty(), meta?.disabledBy.orEmpty(), area) ?: continue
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
        val meta = registryMetaById[entityId]
        val area = meta?.areaId?.let { areasById[it].orEmpty() }.orEmpty()
        val parsed = newStateObj?.let { HaLiveServiceActions.parseEntity(it, meta?.hiddenBy.orEmpty(), meta?.disabledBy.orEmpty(), area) }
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
            val regReqId = msgId.incrementAndGet()
            val areaReqId = msgId.incrementAndGet()
            val subReqId = msgId.incrementAndGet()
            val subRegReqId = msgId.incrementAndGet()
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
                            webSocket.send(JSONObject().put("id", areaReqId).put("type", "config/area_registry/list").toString())
                            webSocket.send(JSONObject().put("id", regReqId).put("type", "config/entity_registry/list").toString())
                            webSocket.send(JSONObject().put("id", statesReqId).put("type", "get_states").toString())
                            webSocket.send(JSONObject().put("id", subReqId).put("type", "subscribe_events").put("event_type", "state_changed").toString())
                            webSocket.send(JSONObject().put("id", subRegReqId).put("type", "subscribe_events").put("event_type", "entity_registry_updated").toString())
                        }
                        "auth_invalid" -> {
                            authFailed = true
                            _state.update { it.copy(isConnected = false, isSyncing = false, error = "Auth rejected") }
                            ended.complete(Unit)
                        }
                        "result" -> {
                            if (msg.optBoolean("success")) {
                                val resArr = msg.optJSONArray("result") ?: return
                                when (msg.optInt("id")) {
                                    areaReqId -> applyAreaRegistryArray(resArr)
                                    regReqId -> applyEntityRegistryArray(resArr)
                                    else -> applyStatesArray(resArr)
                                }
                            }
                        }
                        "event" -> {
                            val ev = msg.optJSONObject("event") ?: return
                            val data = ev.optJSONObject("data") ?: return
                            when (ev.optString("event_type")) {
                                "state_changed" -> applyStateDelta(data.optString("entity_id"), data.optJSONObject("new_state"))
                                "entity_registry_updated" -> {
                                    val eid = data.optString("entity_id")
                                    if (eid.isNotBlank()) webSocket.send(JSONObject().put("id", msgId.incrementAndGet()).put("type", "config/entity_registry/list").toString())
                                }
                            }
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
        val sorted = entitiesById.values
            .filterNot { HaLiveRegistrySync.shouldExclude(it, excludedPatterns, includeHidden) }
            .sortedWith(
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
            HaLiveSnapshotStore.save(file, entitiesById.values)
        }
    }

    private fun loadDiskSnapshot() {
        val file = cacheFile ?: return
        val loaded = HaLiveSnapshotStore.load(file)
        var added = 0
        loaded.forEach { entity ->
            if (entitiesById.putIfAbsent(entity.entityId, entity) == null) added++
        }
        if (added > 0) publishSnapshot(fromCache = true)
    }

    companion object {
        val INTERACTIVE_DEVICE_DOMAINS: Set<String> = HaLiveServiceActions.INTERACTIVE_DEVICE_DOMAINS
        val SUPPORTED_DOMAINS: Set<String> = HaLiveServiceActions.SUPPORTED_DOMAINS

        fun parseEntity(obj: JSONObject): HaLiveEntity? = HaLiveServiceActions.parseEntity(obj)
    }
}
