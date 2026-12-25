// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.hermes

import de.faserf.ecosystem.logging.FaserfLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Canonical REST paths for the 13 Hermes Virtual Apps. */
object HermesEndpoints {
    const val CAPABILITIES = "/api/v1/capabilities"
    const val CHAT = "/api/v1/chat"
    const val CHAT_THREADS = "/api/v1/chats/threads"
    const val THREAD_ACTIONS = "/api/v1/chats/threads/%s/actions"
    const val THREADS = "/api/v1/threads"
    const val FLEET_STATUS = "/api/v1/fleet/status"
    const val AGY_OVERVIEW = "/api/agy/overview"
    const val ROUTINES = "/api/v1/routines"
    const val NEWS = "/api/v1/news"
    const val PASEO_SESSIONS = "/api/v1/paseo/sessions"
    const val AGORA_THREADS = "/api/v1/agora/threads"
    const val MEMORY_SEARCH = "/api/v1/memory/search"
    const val FINANCE_SUMMARY = "/api/v1/finance/summary"
    const val GAMESEERR_DISCOVER = "/api/v1/gameseerr/discover"
    const val SHOP_DRAFTS = "/api/v1/shop/drafts"
    const val PWA_APPS = "/api/v1/pwa/apps"
    const val LAUNCHER_INSIGHTS = "/api/v1/launcher/insights"
    const val LAUNCHER_ENRICHMENT = "/api/v1/launcher/enrichment"
}

/**
 * Thread-safe JSON cache enabling instant offline reads with zero Main-thread disk I/O
 * and debounced atomic persistence (`tmp` -> rename).
 */
class HermesOfflineCache(
    private val backingFile: File? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val persistDebounceMs: Long = 400L,
) {
    private val memory = ConcurrentHashMap<String, String>()
    private val loadStarted = AtomicBoolean(false)
    private val hydrated = CompletableDeferred<Unit>()
    @Volatile private var persistJob: Job? = null

    fun triggerAsyncLoad() {
        if (backingFile == null) {
            if (!hydrated.isCompleted) hydrated.complete(Unit)
            return
        }
        if (loadStarted.compareAndSet(false, true)) {
            scope.launch {
                try {
                    loadFromDisk()
                } finally {
                    hydrated.complete(Unit)
                }
            }
        }
    }

    suspend fun awaitHydrated() {
        triggerAsyncLoad()
        hydrated.await()
    }

    fun put(key: String, json: JSONObject) {
        memory[key] = json.toString()
        schedulePersist()
    }

    fun get(key: String): JSONObject? {
        triggerAsyncLoad()
        return memory[key]?.let { raw ->
            runCatching { JSONObject(raw) }
                .onFailure { FaserfLogger.w("HermesCache", "Corrupt cache entry for $key", it) }
                .getOrNull()
        }
    }

    fun clear() {
        memory.clear()
        persistJob?.cancel()
        backingFile?.let { file ->
            scope.launch {
                runCatching { if (file.exists()) file.delete() }
                    .onFailure { FaserfLogger.w("HermesCache", "Failed deleting cache file", it) }
            }
        }
    }

    private fun schedulePersist() {
        val file = backingFile ?: return
        persistJob?.cancel()
        persistJob = scope.launch {
            delay(persistDebounceMs)
            persistToDisk(file)
        }
    }

    private fun loadFromDisk() {
        val file = backingFile ?: return
        if (!file.exists()) return
        runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                memory.putIfAbsent(key, root.optString(key))
            }
        }.onFailure { FaserfLogger.w("HermesCache", "Failed loading offline cache", it) }
    }

    private fun persistToDisk(file: File) {
        runCatching {
            val root = JSONObject()
            memory.forEach { (k, v) -> root.put(k, v) }
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }.onFailure { FaserfLogger.w("HermesCache", "Failed persisting offline cache", it) }
    }
}

/**
 * Domain-typed facade over [HermesHubClient] adding instant SWR cache reads,
 * async offline persistence, and outbox queuing while obeying [HermesEnergyPolicy].
 */
class HermesDomainClient(
    val hub: HermesHubClient,
    val cache: HermesOfflineCache = HermesOfflineCache(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    fun <T> peekCached(cacheKey: String, parser: (JSONObject) -> T): T? =
        cache.get(cacheKey)?.let(parser)

    fun peekCapabilities(): HermesCapabilities? =
        peekCached(HermesEndpoints.CAPABILITIES, HermesDomainParsers::parseCapabilities)

    fun peekThreads(): List<HermesChatThread>? =
        (cache.get(HermesEndpoints.CHAT_THREADS) ?: cache.get(HermesEndpoints.THREADS))
            ?.let(HermesDomainParsers::parseThreads)

    fun peekFleetStatus(): HermesFleetStatus? =
        peekCached(HermesEndpoints.FLEET_STATUS, HermesDomainParsers::parseFleetStatus)

    fun peekAgyOverview(): AgyOverview? =
        peekCached(HermesEndpoints.AGY_OVERVIEW, HermesDomainParsers::parseAgyOverview)

    fun peekRoutines(): Pair<List<HermesRoutine>, List<HermesTimerItem>>? =
        peekCached(HermesEndpoints.ROUTINES, HermesDomainParsers::parseRoutines)

    fun peekNews(category: String = ""): NewsBundle? =
        peekCached("news:${category.lowercase()}", HermesDomainParsers::parseNews)

    fun peekPaseoSessions(): CodingFleetSnapshot? =
        peekCached(HermesEndpoints.PASEO_SESSIONS, HermesDomainParsers::parseCodingFleet)

    fun peekAgoraThreads(): AgoraSnapshot? =
        peekCached(HermesEndpoints.AGORA_THREADS, HermesDomainParsers::parseAgora)

    fun peekFinanceSummary(): FinanceSummary? =
        peekCached(HermesEndpoints.FINANCE_SUMMARY, HermesDomainParsers::parseFinance)

    fun peekGames(platform: String = "all"): List<GameDiscoverItem>? =
        peekCached("games:$platform", HermesDomainParsers::parseGames)

    fun peekShopDrafts(): List<ShopDraftItem>? =
        peekCached(HermesEndpoints.SHOP_DRAFTS, HermesDomainParsers::parseShopDrafts)

    fun peekPwaApps(): List<PwaAppEntry>? =
        peekCached(HermesEndpoints.PWA_APPS, HermesDomainParsers::parsePwaApps)

    private suspend fun <T> fetchCached(
        path: String,
        cacheKey: String = path,
        parser: (JSONObject) -> T,
        fallback: T,
    ): DomainResult<T> {
        cache.awaitHydrated()
        val live = hub.getJson(path)
        if (live != null) {
            cache.put(cacheKey, live)
            return DomainResult(data = parser(live), fromCache = false)
        }
        val cached = cache.get(cacheKey)
        return if (cached != null) {
            DomainResult(data = parser(cached), fromCache = true, error = "offline_cache")
        } else {
            DomainResult(data = fallback, fromCache = true, error = "unreachable")
        }
    }

    suspend fun getCapabilities(): DomainResult<HermesCapabilities> =
        fetchCached(HermesEndpoints.CAPABILITIES, parser = HermesDomainParsers::parseCapabilities, fallback = HermesCapabilities())

    suspend fun getThreads(): DomainResult<List<HermesChatThread>> {
        cache.awaitHydrated()
        val live = hub.getJson(HermesEndpoints.CHAT_THREADS) ?: hub.getJson(HermesEndpoints.THREADS)
        if (live != null) {
            cache.put(HermesEndpoints.CHAT_THREADS, live)
            return DomainResult(data = HermesDomainParsers.parseThreads(live), fromCache = false)
        }
        val cached = cache.get(HermesEndpoints.CHAT_THREADS) ?: cache.get(HermesEndpoints.THREADS)
        return if (cached != null) {
            DomainResult(data = HermesDomainParsers.parseThreads(cached), fromCache = true, error = "offline_cache")
        } else {
            DomainResult(data = canonicalFallbackThreads(), fromCache = true, error = "unreachable")
        }
    }

    suspend fun getThreadMessages(threadId: String): DomainResult<List<HermesChatMessage>> {
        cache.awaitHydrated()
        val cacheKey = "messages:$threadId"
        val live = hub.getJson("${HermesEndpoints.CHAT_THREADS}/$threadId/messages")
            ?: hub.getJson("${HermesEndpoints.THREADS}/$threadId/messages")
        if (live != null) {
            cache.put(cacheKey, live)
            return DomainResult(data = HermesDomainParsers.parseMessages(live, threadId), fromCache = false)
        }
        val cached = cache.get(cacheKey)
        return if (cached != null) {
            DomainResult(data = HermesDomainParsers.parseMessages(cached, threadId), fromCache = true, error = "offline_cache")
        } else {
            DomainResult(data = emptyList(), fromCache = true, error = "unreachable")
        }
    }

    suspend fun triggerThreadAction(
        threadId: String,
        actionId: String,
        messageId: String? = null,
        confirmToken: String? = null,
    ): JSONObject? {
        val payload = JSONObject()
            .put("thread_id", threadId)
            .put("action_id", actionId)
        if (!messageId.isNullOrBlank()) payload.put("message_id", messageId)
        if (!confirmToken.isNullOrBlank()) payload.put("confirm_token", confirmToken)
        return hub.postJson(HermesEndpoints.THREAD_ACTIONS.format(threadId), payload)
    }

    companion object {
        /** Canonical 10-topic fallback list matching `faserf_ai_core.topics`. */
        fun canonicalFallbackThreads(): List<HermesChatThread> = listOf(
            HermesChatThread("infra", "Infra & Ops", "infra-ops", badge = "🛡️ Infra"),
            HermesChatThread("code", "Code & Architecture", "code-architect", badge = "💻 Code"),
            HermesChatThread("smarthome", "Smart Home & Media", "smarthome-media", badge = "🏠 Smart Home"),
            HermesChatThread("comms", "Comms & Office", "comms-office", badge = "📬 Comms & Office"),
            HermesChatThread("qa", "QA & Inspection", "qa-inspector", badge = "🔍 QA"),
            HermesChatThread("finance", "Finance, Contracts & Shopping", "finance-legal", badge = "💶 Finance"),
            HermesChatThread("devices", "Devices & Gaming PC", "devices-worker", badge = "🎮 Devices"),
            HermesChatThread("commute", "Health, Commute & Weather", "health-mobility", badge = "🚆 Mobility & Wetter"),
            HermesChatThread("janitor", "Janitor & Self-Healing", "janitor-sre", badge = "🧹 Janitor"),
            HermesChatThread("assistant", "Assistenz & Diverses", "assistant-general", badge = "✨ Assistenz"),
        )
    }

    suspend fun sendChatQueued(threadId: String, message: String): Boolean {
        val payload = JSONObject().put("thread_id", threadId).put("message", message).put("surface", "chats")
        val live = hub.postJson(HermesEndpoints.CHAT, payload)
        if (live != null) return true
        enqueueMutation(HermesMiniAppId.CHATS, payload)
        return false
    }

    suspend fun getFleetStatus(): DomainResult<HermesFleetStatus> =
        fetchCached(HermesEndpoints.FLEET_STATUS, parser = HermesDomainParsers::parseFleetStatus, fallback = HermesFleetStatus())

    suspend fun getAgyOverview(): DomainResult<AgyOverview> =
        fetchCached(HermesEndpoints.AGY_OVERVIEW, parser = HermesDomainParsers::parseAgyOverview, fallback = AgyOverview())

    suspend fun agyAction(node: String, action: String, prompt: String = ""): Boolean {
        val payload = JSONObject().put("node", node).put("action", action).put("prompt", prompt)
        val live = hub.postJson("${HermesEndpoints.AGY_OVERVIEW}/$action", payload)
        if (live != null) return true
        enqueueMutation(HermesMiniAppId.AGY, payload)
        return false
    }

    suspend fun getRoutines(): DomainResult<Pair<List<HermesRoutine>, List<HermesTimerItem>>> =
        fetchCached(HermesEndpoints.ROUTINES, parser = HermesDomainParsers::parseRoutines, fallback = emptyList<HermesRoutine>() to emptyList())

    suspend fun runRoutine(routineId: String): Boolean {
        val payload = JSONObject().put("routine_id", routineId).put("action", "run")
        val live = hub.postJson("${HermesEndpoints.ROUTINES}/$routineId/run", payload)
        if (live != null) return true
        enqueueMutation(HermesMiniAppId.AUTOMATIONS, payload)
        return false
    }

    suspend fun getNews(category: String = ""): DomainResult<NewsBundle> {
        val path = if (category.isBlank()) HermesEndpoints.NEWS else "${HermesEndpoints.NEWS}?category=$category"
        return fetchCached(path, cacheKey = "news:${category.lowercase()}", parser = HermesDomainParsers::parseNews, fallback = NewsBundle())
    }

    suspend fun getPaseoSessions(): DomainResult<CodingFleetSnapshot> =
        fetchCached(HermesEndpoints.PASEO_SESSIONS, parser = HermesDomainParsers::parseCodingFleet, fallback = CodingFleetSnapshot())

    suspend fun dispatchPaseoPrompt(sessionId: String, prompt: String): Boolean {
        val payload = JSONObject().put("session_id", sessionId).put("prompt", prompt)
        val live = hub.postJson("${HermesEndpoints.PASEO_SESSIONS}/$sessionId/prompt", payload)
        if (live != null) return true
        enqueueMutation(HermesMiniAppId.CODING_FLEET, payload)
        return false
    }

    suspend fun getAgoraThreads(): DomainResult<AgoraSnapshot> =
        fetchCached(HermesEndpoints.AGORA_THREADS, parser = HermesDomainParsers::parseAgora, fallback = AgoraSnapshot())

    suspend fun searchMemory(query: String): DomainResult<MemorySnapshot> {
        val body = JSONObject().put("query", query)
        val cacheKey = "memory:${query.trim().lowercase()}"
        val live = hub.postJson(HermesEndpoints.MEMORY_SEARCH, body)
        if (live != null) {
            cache.put(cacheKey, live)
            return DomainResult(HermesDomainParsers.parseMemory(live), fromCache = false)
        }
        val cached = cache.get(cacheKey)
        return if (cached != null) {
            DomainResult(HermesDomainParsers.parseMemory(cached), fromCache = true, error = "offline_cache")
        } else {
            DomainResult(MemorySnapshot(), fromCache = true, error = "unreachable")
        }
    }

    suspend fun getFinanceSummary(): DomainResult<FinanceSummary> =
        fetchCached(HermesEndpoints.FINANCE_SUMMARY, parser = HermesDomainParsers::parseFinance, fallback = FinanceSummary())

    suspend fun discoverGames(platform: String = "all", query: String = ""): DomainResult<List<GameDiscoverItem>> {
        val path = "${HermesEndpoints.GAMESEERR_DISCOVER}?platform=$platform&q=$query"
        return fetchCached(path, cacheKey = "games:$platform", parser = HermesDomainParsers::parseGames, fallback = emptyList())
    }

    suspend fun requestGame(game: GameDiscoverItem): Boolean {
        val payload = JSONObject().put("id", game.id).put("title", game.title).put("platform", game.platform)
        val live = hub.postJson("${HermesEndpoints.GAMESEERR_DISCOVER}/request", payload)
        if (live != null) return true
        enqueueMutation(HermesMiniAppId.GAMESEERR, payload)
        return false
    }

    suspend fun getShopDrafts(): DomainResult<List<ShopDraftItem>> =
        fetchCached(HermesEndpoints.SHOP_DRAFTS, parser = HermesDomainParsers::parseShopDrafts, fallback = emptyList())

    suspend fun updateShopDraftStatus(draftId: String, action: String): Boolean {
        val payload = JSONObject().put("draft_id", draftId).put("action", action)
        val live = hub.postJson("${HermesEndpoints.SHOP_DRAFTS}/$draftId/$action", payload)
        if (live != null) return true
        enqueueMutation(HermesMiniAppId.SHOP, payload)
        return false
    }

    suspend fun getPwaApps(): DomainResult<List<PwaAppEntry>> =
        fetchCached(HermesEndpoints.PWA_APPS, parser = HermesDomainParsers::parsePwaApps, fallback = emptyList())

    suspend fun getLauncherEnrichment(deviceRole: String, weekday: Int, hour: Int): JSONObject? {
        val path = "${HermesEndpoints.LAUNCHER_ENRICHMENT}?device_role=$deviceRole&weekday=$weekday&hour=$hour"
        val live = hub.getJson(path)
        if (live != null) {
            cache.put(HermesEndpoints.LAUNCHER_ENRICHMENT, live)
            return live
        }
        return cache.get(HermesEndpoints.LAUNCHER_ENRICHMENT)
    }

    fun enqueueMutation(miniApp: HermesMiniAppId, payload: JSONObject) {
        val now = clockMs()
        hub.enqueueOffline(
            HermesCommandItem(
                id = "${miniApp.name.lowercase()}_$now",
                miniApp = miniApp,
                payloadJson = payload.toString(),
                createdAtMs = now,
            ),
        )
    }

    suspend fun flushOutboxIfAllowed(
        isForeground: Boolean,
        isScreenOn: Boolean,
        powerSave: Boolean,
    ): Int {
        if (!HermesEnergyPolicy.shouldKeepLiveSyncConnected(isForeground, isScreenOn, powerSave)) {
            return 0
        }
        return hub.flushOutbox()
    }
}
