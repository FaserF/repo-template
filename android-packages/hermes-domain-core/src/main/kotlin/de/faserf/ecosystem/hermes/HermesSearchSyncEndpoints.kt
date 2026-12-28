// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.hermes

import org.json.JSONObject
import java.net.URLEncoder

/** Returns true when the underlying [HermesHubClient] has a configured base URL. */
fun HermesDomainClient.isConfigured(): Boolean = hub.isConfigured()

/** Posts a secret-redacted search selection signal to central Hermes PG18 pgvector API. */
suspend fun HermesDomainClient.postSearchSignal(payload: JSONObject): Boolean {
    if (!hub.isConfigured()) return false
    return hub.postJson(HermesEndpoints.SEARCH_SIGNALS, payload) != null
}

/** Pulls the synced cross-device search personalization profile JSON (`records` + `recents`). */
suspend fun HermesDomainClient.fetchSearchProfile(): JSONObject? {
    if (!hub.isConfigured()) return null
    return hub.getJson(HermesEndpoints.SEARCH_PROFILE)
}

/** Queries central Hermes PG18 HNSW semantic search (enforces 4+ chars or 2+ chars when explicit). */
suspend fun HermesDomainClient.querySemanticSearch(
    query: String,
    scope: String = "all",
    explicit: Boolean = false,
    limit: Int = 8,
): JSONObject? {
    if (!hub.isConfigured()) return null
    val trimmed = query.trim()
    val minLen = if (explicit) 2 else 4
    if (trimmed.length < minLen) return null
    val encQ = URLEncoder.encode(trimmed, Charsets.UTF_8.name())
    val encScope = URLEncoder.encode(scope.trim().ifBlank { "all" }, Charsets.UTF_8.name())
    val expFlag = if (explicit) "1" else "0"
    val path = "${HermesEndpoints.SEARCH_SEMANTIC}?q=$encQ&scope=$encScope&explicit=$expFlag&limit=${limit.coerceIn(1, 25)}"
    return hub.getJson(path)
}

/** Fetches live Scrum board tasks from Hermes Hub (`GET /api/scrum/tasks`). */
suspend fun HermesDomainClient.fetchScrumTasks(query: String = ""): JSONObject? {
    if (!hub.isConfigured()) return null
    val trimmed = query.trim()
    val path = if (trimmed.isNotEmpty()) {
        val enc = URLEncoder.encode(trimmed, Charsets.UTF_8.name())
        "${HermesEndpoints.AGORA_KANBAN}?q=$enc"
    } else {
        HermesEndpoints.AGORA_KANBAN
    }
    return hub.getJson(path)
}

/** Fetches Hermes chat threads (`GET /api/v1/chats/threads` with fallback to `/api/v1/threads`). */
suspend fun HermesDomainClient.fetchChatThreads(): JSONObject? {
    if (!hub.isConfigured()) return null
    return hub.fetchChatThreads()
}

/** Fetches OpenWiki pages (`GET /api/v1/memory/wiki`). */
suspend fun HermesDomainClient.fetchWikiPages(query: String = ""): JSONObject? {
    if (!hub.isConfigured()) return null
    val trimmed = query.trim()
    val path = if (trimmed.isNotEmpty()) {
        val enc = URLEncoder.encode(trimmed, Charsets.UTF_8.name())
        "${HermesEndpoints.MEMORY_WIKI}?q=$enc"
    } else {
        HermesEndpoints.MEMORY_WIKI
    }
    return hub.getJson(path)
}
