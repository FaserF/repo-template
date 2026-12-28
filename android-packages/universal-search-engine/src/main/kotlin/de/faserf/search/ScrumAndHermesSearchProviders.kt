// SPDX-License-Identifier: MIT
package de.faserf.search

import de.faserf.ecosystem.hermes.HermesDomainClient
import de.faserf.ecosystem.hermes.fetchChatThreads
import de.faserf.ecosystem.hermes.fetchScrumTasks
import de.faserf.ecosystem.hermes.fetchWikiPages
import de.faserf.ecosystem.hermes.isConfigured
import de.faserf.ecosystem.hermes.postSearchSignal
import de.faserf.ecosystem.hermes.fetchSearchProfile
import de.faserf.ecosystem.hermes.querySemanticSearch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Live Scrum Board provider (`GET /api/scrum/tasks`) with 15s TTL cache. */
class ScrumBoardSearchProvider(
    private val clientProvider: () -> HermesDomainClient?,
    private val enabledProvider: () -> Boolean = { true },
    private val germanLabels: Boolean = true,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val onOpenTask: (taskId: String) -> Unit = {},
) : UniversalSearchProvider {
    override val id: String = "scrum_board"
    override val scope: SearchScope = SearchScope.SCRUM
    override val isAsync: Boolean = true
    override val supportsEmptyExplicitCommand: Boolean = true

    @Volatile private var cachedTasks: List<JSONObject> = emptyList()
    @Volatile private var cachedAtMs: Long = 0L

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
        if (!enabledProvider()) return emptyList()
        val client = clientProvider() ?: return emptyList()
        if (!client.isConfigured()) return emptyList()
        val q = query.cleanQuery.trim()
        val tasks = loadTasks(client, q)
        if (tasks.isEmpty()) return emptyList()

        return tasks.mapNotNull { obj ->
            val id = obj.optString("id").ifBlank { obj.optString("key") }.ifBlank { return@mapNotNull null }
            val key = obj.optString("key").ifBlank { id }
            val title = obj.optString("title").ifBlank { key }
            val status = obj.optString("status").ifBlank { obj.optString("column", "todo") }
            val sprint = obj.optString("sprint")
            val assignee = obj.optString("assignee")
            val priority = obj.optString("priority")
            val epic = obj.optString("epic")
            val score = if (q.isEmpty() && query.isExplicitCommand) {
                76.0
            } else {
                CusmSearchScorer.scoreNormalized(
                    query = q,
                    label = title,
                    keywords = "$key $status $sprint $assignee $priority $epic scrum kanban task aufgabe ticket",
                    description = obj.optString("description"),
                )
            }
            if (score <= 0.0) return@mapNotNull null
            val subtitle = listOf(sprint, assignee, priority).filter { it.isNotBlank() }.joinToString(" · ")
                .ifBlank { if (germanLabels) "Scrum Aufgabe" else "Scrum Task" }
            UniversalSearchItem(
                id = "scrum:$id",
                kind = SearchResultKind.SCRUM_TASK,
                scope = SearchScope.SCRUM,
                title = title,
                subtitle = subtitle,
                badge = status.uppercase(Locale.ROOT),
                iconKey = "scrum",
                baseScore = (score * 0.92).coerceIn(50.0, 108.0),
                payload = id,
                onPrimaryAction = { onOpenTask(id) },
            )
        }
            .sortedByDescending { it.baseScore }
            .take(if (query.isExplicitCommand) 15 else 6)
    }

    private suspend fun loadTasks(client: HermesDomainClient, query: String): List<JSONObject> {
        val now = clockMs()
        if (cachedTasks.isNotEmpty() && (now - cachedAtMs) < CACHE_TTL_MS) return cachedTasks
        val resp = client.fetchScrumTasks(query) ?: return cachedTasks
        val arr = resp.optJSONArray("tasks") ?: resp.optJSONArray("items") ?: JSONArray()
        val parsed = buildList(arr.length()) {
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let(::add)
        }
        if (parsed.isNotEmpty()) {
            cachedTasks = parsed
            cachedAtMs = now
        }
        return parsed
    }

    companion object {
        private const val CACHE_TTL_MS = 15_000L
    }
}

/** Unified Hermes provider fanning out to semantic PG18 recall, OpenWiki, chat threads & memory. */
class HermesEcosystemSearchProvider(
    private val clientProvider: () -> HermesDomainClient?,
    private val enabledProvider: () -> Boolean = { true },
    private val onOpenDeepLink: (String) -> Unit = {},
) : UniversalSearchProvider {
    override val id: String = "hermes_ecosystem"
    override val scope: SearchScope = SearchScope.HERMES
    override val isAsync: Boolean = true
    override val supportsEmptyExplicitCommand: Boolean = true

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> = coroutineScope {
        if (!enabledProvider()) return@coroutineScope emptyList()
        val client = clientProvider() ?: return@coroutineScope emptyList()
        if (!client.isConfigured()) return@coroutineScope emptyList()
        val q = query.cleanQuery.trim()
        val isWikiShortcut = query.raw.trim().lowercase(Locale.ROOT).startsWith("/wiki")

        val semanticDef = if (q.isNotEmpty() && !isWikiShortcut) {
            async { runCatching { client.querySemanticSearch(q, scope = "all", explicit = query.isExplicitCommand, limit = 6) }.getOrNull() }
        } else null
        val wikiDef = async { runCatching { client.fetchWikiPages(q) }.getOrNull() }
        val threadsDef = if (!isWikiShortcut) async { runCatching { client.fetchChatThreads() }.getOrNull() } else null

        val out = mutableListOf<UniversalSearchItem>()

        semanticDef?.await()?.optJSONArray("items")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").ifBlank { continue }
                val title = o.optString("title").ifBlank { continue }
                val sim = o.optDouble("score", 0.6)
                val uri = o.optString("deep_link").ifBlank { "faserf-app://knowledge_memory" }
                out += UniversalSearchItem(
                    id = "hermes:sem:$id",
                    kind = SearchResultKind.HERMES_MEMORY,
                    scope = SearchScope.HERMES,
                    title = title,
                    subtitle = o.optString("subtitle").take(90),
                    badge = "VECTOR",
                    iconKey = "memory",
                    baseScore = (62.0 + sim * 40.0).coerceIn(56.0, 108.0),
                    payload = uri,
                    onPrimaryAction = { onOpenDeepLink(uri) },
                )
            }
        }

        wikiDef.await()?.let { resp ->
            val arr = resp.optJSONArray("pages") ?: resp.optJSONArray("items") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("title").ifBlank { o.optString("name") }.ifBlank { continue }
                val slug = o.optString("slug").ifBlank { o.optString("id", title) }
                val content = o.optString("summary").ifBlank { o.optString("content") }
                val score = if (q.isEmpty() && query.isExplicitCommand) 74.0 else CusmSearchScorer.scoreNormalized(
                    query = q,
                    label = title,
                    keywords = "$slug wiki openwiki docs wissen",
                    description = content.take(120),
                )
                if (score <= 0.0) continue
                val uri = "faserf-app://knowledge_memory?wiki=$slug"
                out += UniversalSearchItem(
                    id = "wiki:$slug",
                    kind = SearchResultKind.HERMES_WIKI,
                    scope = SearchScope.HERMES,
                    title = title,
                    subtitle = content.take(80).ifBlank { "OpenWiki" },
                    badge = "WIKI",
                    iconKey = "wiki",
                    baseScore = (score * 0.9).coerceIn(52.0, 104.0),
                    payload = uri,
                    onPrimaryAction = { onOpenDeepLink(uri) },
                )
            }
        }

        threadsDef?.await()?.let { resp ->
            val arr = resp.optJSONArray("threads") ?: resp.optJSONArray("items") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").ifBlank { continue }
                val title = o.optString("title").ifBlank { o.optString("name", "Chat") }
                val preview = o.optString("last_message").ifBlank { o.optString("preview") }
                val score = if (q.isEmpty() && query.isExplicitCommand) 72.0 else CusmSearchScorer.scoreNormalized(
                    query = q,
                    label = title,
                    keywords = "hermes chat session agent",
                    description = preview,
                )
                if (score <= 0.0) continue
                val uri = "faserf-app://hermes_chat?thread=$id"
                out += UniversalSearchItem(
                    id = "hermes:thread:$id",
                    kind = SearchResultKind.HERMES_SESSION,
                    scope = SearchScope.HERMES,
                    title = title,
                    subtitle = preview.take(80).ifBlank { "Hermes Chat" },
                    badge = "CHAT",
                    iconKey = "hermes",
                    baseScore = (score * 0.88).coerceIn(50.0, 102.0),
                    payload = uri,
                    onPrimaryAction = { onOpenDeepLink(uri) },
                )
            }
        }

        out.distinctBy { it.id }
            .sortedByDescending { it.baseScore }
            .take(if (query.isExplicitCommand) 15 else 6)
    }
}

/** Bidirectional personalization sync adapter backed by central Hermes PG18 pgvector API. */
class HermesSearchPersonalizationSync(
    private val clientProvider: () -> HermesDomainClient?,
    private val scope: CoroutineScope,
) : SearchPersonalizationSync {
    override fun pushSignalAsync(
        item: UniversalSearchItem,
        rawQuery: String,
        hourOfDay: Int,
        contextMode: UserContextMode,
    ) {
        val client = clientProvider() ?: return
        if (!client.isConfigured()) return
        scope.launch {
            runCatching {
                val payload = JSONObject()
                    .put("item_id", item.id)
                    .put("scope_id", item.scope.id)
                    .put("title", item.title)
                    .put("subtitle", item.subtitle)
                    .put("query", rawQuery)
                    .put("hour_of_day", hourOfDay)
                    .put("context_mode", contextMode.id)
                client.postSearchSignal(payload)
            }
        }
    }

    override suspend fun pullProfileJson(): String? {
        val client = clientProvider() ?: return null
        if (!client.isConfigured()) return null
        return runCatching { client.fetchSearchProfile()?.toString() }.getOrNull()
    }
}
