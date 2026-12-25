package de.faserf.ecosystem.hermes

import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * All 15 consolidated `hermes_super_app` mini-apps hosted natively inside `:feature:hermes-jarvis`.
 */
enum class HermesMiniAppId(val title: String, val group: String) {
    CHATS("Chats", "primary"),
    MONITOR("Monitor", "primary"),
    AGY("AGY", "primary"),
    REMOTE("Remote", "primary"),
    AUTOMATIONS("Automations", "primary"),
    SMART_HOME("Smart Home", "suite"),
    CODING_FLEET("Coding Fleet", "suite"),
    AGORA("Agora", "suite"),
    MEMORY("Memory", "suite"),
    NEWS("News", "suite"),
    SHOP("Shop", "suite"),
    FINANCE("Finance", "suite"),
    GAMESEERR("GameSeerr", "suite"),
    OMNIDESK("OmniDesk", "suite"),
    SETTINGS("Settings", "primary"),
}

/**
 * Enforces `0%` background CPU when the screen is off or the app is not foregrounded.
 */
object HermesEnergyPolicy {
    fun shouldKeepLiveSyncConnected(isForeground: Boolean, isScreenOn: Boolean, powerSave: Boolean): Boolean =
        isForeground && isScreenOn && !powerSave
}

data class HermesCommandItem(val id: String, val miniApp: HermesMiniAppId, val payloadJson: String, val createdAtMs: Long)

/**
 * Async Hermes Hub client with offline command outbox (zero secrets hardcoded).
 */
class HermesHubClient(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    private val http: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 6_000, readTimeoutMs = 15_000),
) {
    private val outbox = ArrayDeque<HermesCommandItem>()
    private val jsonMedia = "application/json".toMediaType()

    @Synchronized
    fun enqueueOffline(item: HermesCommandItem) {
        if (outbox.size >= 200) outbox.removeFirst()
        outbox.addLast(item)
    }

    @Synchronized
    fun pendingOfflineCount(): Int = outbox.size

    @Synchronized
    fun drainOffline(): List<HermesCommandItem> {
        val copy = outbox.toList()
        outbox.clear()
        return copy
    }

    private fun req(path: String): Request.Builder? {
        val base = baseUrlProvider().trim().trimEnd('/')
        if (base.isBlank()) return null
        val b = Request.Builder().url("$base$path")
        val token = tokenProvider().trim()
        if (token.isNotBlank()) b.header("Authorization", "Bearer $token")
        return b
    }

    suspend fun getJson(path: String): JSONObject? = withContext(Dispatchers.IO) {
        val b = req(path) ?: return@withContext null
        runCatching {
            http.newCall(b.get().build()).execute().use { r ->
                if (!r.isSuccessful) return@use null
                JSONObject(r.body?.string().orEmpty().ifBlank { "{}" })
            }
        }.getOrNull()
    }

    suspend fun postJson(path: String, body: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
        val b = req(path) ?: return@withContext null
        runCatching {
            http.newCall(b.post(body.toString().toRequestBody(jsonMedia)).build()).execute().use { r ->
                if (!r.isSuccessful) return@use null
                JSONObject(r.body?.string().orEmpty().ifBlank { "{}" })
            }
        }.getOrNull()
    }

    suspend fun fetchFleetStatus(): JSONObject? = getJson("/api/v1/fleet/status")
    suspend fun fetchChatThreads(): JSONObject? =
        getJson(HermesEndpoints.CHAT_THREADS) ?: getJson(HermesEndpoints.THREADS)
    suspend fun postThreadAction(threadId: String, payload: JSONObject): JSONObject? =
        postJson(HermesEndpoints.THREAD_ACTIONS.format(threadId), payload)
    suspend fun searchMemory(query: String): JSONObject? =
        postJson("/api/v1/memory/search", JSONObject().put("query", query))
    suspend fun sendChat(message: String, miniApp: HermesMiniAppId = HermesMiniAppId.CHATS): JSONObject? =
        postJson("/api/v1/chat", JSONObject().put("message", message).put("surface", miniApp.name.lowercase()))

    suspend fun pushLauncherInsights(batch: JSONObject): JSONObject? {
        val resp = postJson(HermesEndpoints.LAUNCHER_INSIGHTS, batch)
        if (resp == null) {
            enqueueOffline(
                HermesCommandItem(
                    id = "insights_${System.currentTimeMillis()}",
                    miniApp = HermesMiniAppId.MEMORY,
                    payloadJson = batch.toString(),
                    createdAtMs = System.currentTimeMillis(),
                ),
            )
        }
        return resp
    }

    suspend fun fetchLauncherEnrichment(deviceRole: String, weekday: Int, hour: Int): JSONObject? =
        getJson("${HermesEndpoints.LAUNCHER_ENRICHMENT}?device_role=$deviceRole&weekday=$weekday&hour=$hour")

    suspend fun flushOutbox(): Int {
        val items = drainOffline()
        if (items.isEmpty()) return 0
        val arr = JSONArray()
        items.forEach {
            arr.put(
                JSONObject()
                    .put("id", it.id)
                    .put("mini_app", it.miniApp.name.lowercase())
                    .put("payload", runCatching { JSONObject(it.payloadJson) }.getOrDefault(JSONObject()))
                    .put("created_at_ms", it.createdAtMs),
            )
        }
        val resp = postJson("/api/v1/sync/commands", JSONObject().put("commands", arr))
        if (resp == null) {
            items.forEach(::enqueueOffline)
            return 0
        }
        return items.size
    }
}
