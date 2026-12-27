// SPDX-License-Identifier: MIT
package de.faserf.minios

import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Serializable cross-device handoff context preserving exact active sub-app, tab,
 * chat thread, agent session, room code, and playback offset.
 */
data class HandoffContextState(
    val route: String,
    val tab: String = "",
    val threadId: String = "",
    val sessionId: String = "",
    val itemId: String = "",
    val roomCode: String = "",
    val positionMs: Long = 0L,
    val query: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("route", route)
        if (tab.isNotBlank()) put("tab", tab)
        if (threadId.isNotBlank()) put("thread_id", threadId)
        if (sessionId.isNotBlank()) put("session_id", sessionId)
        if (itemId.isNotBlank()) put("item_id", itemId)
        if (roomCode.isNotBlank()) put("room_code", roomCode)
        if (positionMs > 0L) put("position_ms", positionMs)
        if (query.isNotBlank()) put("query", query)
    }

    companion object {
        fun fromJson(obj: JSONObject): HandoffContextState = HandoffContextState(
            route = obj.optString("route", ""),
            tab = obj.optString("tab", ""),
            threadId = obj.optString("thread_id", ""),
            sessionId = obj.optString("session_id", ""),
            itemId = obj.optString("item_id", ""),
            roomCode = obj.optString("room_code", ""),
            positionMs = obj.optLong("position_ms", 0L),
            query = obj.optString("query", ""),
        )
    }
}

sealed interface FaserfDeepLinkTarget {
    data class VirtualApp(
        val appId: String,
        val tab: String = "",
        val params: Map<String, String> = emptyMap(),
    ) : FaserfDeepLinkTarget

    data class IntegrationsHub(val connectorId: String = "") : FaserfDeepLinkTarget
    data class MusicAction(val recognize: Boolean = false, val query: String = "", val trackId: String = "") : FaserfDeepLinkTarget
    data class MediaPlay(val type: String = "", val itemId: String = "", val tmdbId: String = "", val tab: String = "") : FaserfDeepLinkTarget
    data class SwitchCraft(val tab: String = "") : FaserfDeepLinkTarget
    data class Handoff(val context: HandoffContextState) : FaserfDeepLinkTarget
    data class Unknown(val rawUri: String) : FaserfDeepLinkTarget
}

/**
 * Pure-JVM canonical deep-link resolver & builder shared across Android, Desktop, and Web handoff bridges.
 */
object FaserfDeepLinkBus {
    private val KNOWN_SCHEMES = setOf(
        "faserf-app",
        "smarthome-launcher",
        "homeassistant",
        "hermes",
        "hermeslink",
        "faserf-handoff",
        "faserf-vapp",
    )

    fun parse(rawUri: String): FaserfDeepLinkTarget {
        val trimmed = rawUri.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return FaserfDeepLinkTarget.Unknown(trimmed)
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme !in KNOWN_SCHEMES) return FaserfDeepLinkTarget.Unknown(trimmed)

        // RFC 2396 java.net.URI leaves host null when an authority contains underscores (e.g. coding_fleet).
        val host = (uri.host ?: uri.rawAuthority?.substringBefore(':')?.substringAfterLast('@'))?.lowercase().orEmpty()
        val path = uri.path?.trim('/').orEmpty()
        val params = parseQuery(uri.rawQuery)

        if (scheme == "faserf-handoff") {
            return FaserfDeepLinkTarget.Handoff(
                HandoffContextState(
                    route = params["route"].orEmpty().ifBlank { host.ifBlank { path } },
                    tab = params["tab"].orEmpty(),
                    threadId = params["thread_id"].orEmpty(),
                    sessionId = params["session_id"].orEmpty(),
                    itemId = params["item_id"].orEmpty(),
                    roomCode = params["room_code"].orEmpty(),
                    positionMs = params["position_ms"]?.toLongOrNull() ?: 0L,
                    query = params["q"].orEmpty(),
                ),
            )
        }
        if (scheme == "homeassistant") {
            return FaserfDeepLinkTarget.VirtualApp("settings", tab = "home_assistant", params = params)
        }

        val combined = listOf(host, path).filter { it.isNotBlank() }.joinToString("/").lowercase()
        return when {
            combined == "feed/integrations" || combined == "integrations" || combined == "integrations_hub" ->
                FaserfDeepLinkTarget.IntegrationsHub(params["connector"] ?: params["id"].orEmpty())
            host == "music" ->
                FaserfDeepLinkTarget.MusicAction(
                    recognize = params["action"].equals("recognize", ignoreCase = true),
                    query = params["q"].orEmpty(),
                    trackId = params["trackId"] ?: params["id"].orEmpty(),
                )
            host == "play" || host == "media" ->
                FaserfDeepLinkTarget.MediaPlay(
                    type = params["type"].orEmpty(),
                    itemId = params["id"] ?: params["itemId"].orEmpty(),
                    tmdbId = params["tmdb"].orEmpty(),
                    tab = params["tab"].orEmpty(),
                )
            host == "coding_fleet" || host == "coding" ->
                FaserfDeepLinkTarget.VirtualApp("agents", tab = "coding", params = params)
            host == "team_agora" || host == "agora" ->
                FaserfDeepLinkTarget.VirtualApp("agents", tab = "agora", params = params)
            host == "agy_headless" || host == "agy" || host == "antigravity" || host == "agents" ->
                FaserfDeepLinkTarget.VirtualApp("agents", tab = params["tab"].orEmpty().ifBlank { "fleet" }, params = params)
            host == "switchcraft" ->
                FaserfDeepLinkTarget.SwitchCraft(params["tab"].orEmpty())
            host == "briefings_news" ->
                FaserfDeepLinkTarget.VirtualApp("news", tab = params["tab"].orEmpty(), params = params)
            host == "routines" || host == "routine_studio" ->
                FaserfDeepLinkTarget.VirtualApp("automations", tab = params["tab"].orEmpty(), params = params)
            host.isNotBlank() ->
                FaserfDeepLinkTarget.VirtualApp(host, tab = params["tab"].orEmpty(), params = params)
            else -> FaserfDeepLinkTarget.Unknown(trimmed)
        }
    }

    fun buildVirtualAppUri(appId: String, tab: String = "", params: Map<String, String> = emptyMap()): String {
        val merged = LinkedHashMap<String, String>(params)
        if (tab.isNotBlank()) merged["tab"] = tab
        val qs = merged.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }
        val base = "faserf-app://${appId.trim().lowercase()}"
        return if (qs.isEmpty()) base else "$base?$qs"
    }

    fun buildHandoffUri(state: HandoffContextState): String {
        val merged = linkedMapOf("route" to state.route)
        if (state.tab.isNotBlank()) merged["tab"] = state.tab
        if (state.threadId.isNotBlank()) merged["thread_id"] = state.threadId
        if (state.sessionId.isNotBlank()) merged["session_id"] = state.sessionId
        if (state.itemId.isNotBlank()) merged["item_id"] = state.itemId
        if (state.roomCode.isNotBlank()) merged["room_code"] = state.roomCode
        if (state.positionMs > 0L) merged["position_ms"] = state.positionMs.toString()
        if (state.query.isNotBlank()) merged["q"] = state.query
        return "faserf-handoff://tap?" + merged.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return buildMap {
            for (pair in rawQuery.split('&')) {
                val idx = pair.indexOf('=')
                if (idx <= 0) continue
                val key = runCatching { URLDecoder.decode(pair.substring(0, idx), Charsets.UTF_8.name()) }.getOrElse { pair.substring(0, idx) }
                val valStr = runCatching { URLDecoder.decode(pair.substring(idx + 1), Charsets.UTF_8.name()) }.getOrElse { pair.substring(idx + 1) }
                put(key, valStr)
            }
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())
}
