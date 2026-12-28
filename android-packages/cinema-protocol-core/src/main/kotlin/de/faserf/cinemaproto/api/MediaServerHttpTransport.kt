// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.common.CinemaHttpException
import de.faserf.cinemaproto.common.buildMediaBrowserAuthHeader
import de.faserf.cinemaproto.common.encodeQueryParam
import de.faserf.cinemaproto.common.normalizeBaseUrl
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Shared async OkHttp transport for Jellyfin & Emby REST endpoints with dialect-aware auth,
 * ordered base-URL failover, and concurrent endpoint racing.
 */
class MediaServerHttpTransport(
    val config: MediaServerConfig,
    val httpClient: OkHttpClient,
    private val clientName: String = "FaserF Cinema",
    private val deviceName: String = "Client",
    private val clientVersion: String = "8.6.0",
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    @Volatile
    private var activeBaseUrl: String = config.primaryBaseUrl

    val currentBaseUrl: String
        get() = activeBaseUrl

    val isEmby: Boolean
        get() = config.kind == MediaServerKind.EMBY

    val userId: String
        get() = config.userId ?: throw IllegalStateException("Server ${config.id} is missing userId")

    val authHeader: String
        get() = buildMediaBrowserAuthHeader(
            clientName = clientName,
            deviceName = deviceName,
            deviceId = config.deviceId,
            clientVersion = clientVersion,
            token = config.token,
        )

    /** Query parameter name used for token auth: `ApiKey` on Jellyfin 12+ vs `api_key` on Emby. */
    val apiKeyQueryParam: String
        get() = if (isEmby) "api_key" else "ApiKey"

    /** WebSocket endpoint path: `/embywebsocket` on Emby vs `/socket` on Jellyfin. */
    val webSocketPath: String
        get() = if (isEmby) "/embywebsocket" else "/socket"

    fun buildUrl(path: String, query: Map<String, String?> = emptyMap(), baseUrl: String = activeBaseUrl): String {
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        val pairs = query.entries
            .filter { !it.value.isNullOrBlank() }
            .map { "${encodeQueryParam(it.key)}=${encodeQueryParam(it.value!!)}" }
        val suffix = if (pairs.isEmpty()) "" else "?${pairs.joinToString("&")}"
        return "${normalizeBaseUrl(baseUrl)}$cleanPath$suffix"
    }

    fun buildWebSocketUrl(baseUrl: String = activeBaseUrl): String {
        val http = normalizeBaseUrl(baseUrl)
        val ws = when {
            http.startsWith("https://", ignoreCase = true) -> "wss://${http.substring(8)}"
            http.startsWith("http://", ignoreCase = true) -> "ws://${http.substring(7)}"
            else -> "ws://$http"
        }
        val params = buildMap {
            config.token?.takeIf { it.isNotBlank() }?.let { put(apiKeyQueryParam, it) }
            put("deviceId", config.deviceId)
        }
        val query = params.entries.joinToString("&") { "${encodeQueryParam(it.key)}=${encodeQueryParam(it.value)}" }
        return "$ws$webSocketPath?$query"
    }

    /**
     * Reports Emby/Jellyfin full client session capabilities (`POST /Sessions/Capabilities/Full`).
     * Required on Emby before remote control commands arrive over `/embywebsocket`.
     */
    suspend fun postCapabilitiesFull(
        playableMediaTypes: List<String> = listOf("Video", "Audio"),
        supportedCommands: List<String> = listOf("PlayState", "Play", "Pause", "Seek", "DisplayMessage", "SetVolume"),
    ): String {
        val body = JSONObject().apply {
            put("PlayableMediaTypes", JSONArray(playableMediaTypes))
            put("SupportedCommands", JSONArray(supportedCommands))
            put("SupportsMediaControl", true)
            put("SupportsPersistentIdentifier", true)
        }
        return postJson("/Sessions/Capabilities/Full", body)
    }

    /**
     * Races all configured base URLs concurrently against `/System/Info/Public` and promotes the fastest healthy URL.
     */
    suspend fun raceFastestBaseUrl(probePath: String = "/System/Info/Public"): String = coroutineScope {
        val candidates = config.normalizedBaseUrls
        if (candidates.isEmpty()) throw IllegalStateException("No baseUrls configured for server ${config.id}")
        if (candidates.size == 1) {
            activeBaseUrl = candidates.first()
            return@coroutineScope activeBaseUrl
        }
        val deferreds = candidates.map { candidate ->
            async(Dispatchers.IO) {
                val url = buildUrl(probePath, emptyMap(), candidate)
                val req = applyDialectHeaders(Request.Builder().url(url).get()).build()
                runCatching {
                    httpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) candidate else null
                    }
                }.getOrNull()
            }
        }
        var winner: String? = null
        val remaining = deferreds.toMutableList()
        while (remaining.isNotEmpty() && winner == null) {
            val (done, result) = select {
                remaining.forEach { d -> d.onAwait { d to it } }
            }
            remaining.remove(done)
            if (result != null) winner = result
        }
        remaining.forEach { it.cancel() }
        val resolved = winner ?: activeBaseUrl.ifBlank { candidates.first() }
        activeBaseUrl = resolved
        resolved
    }

    suspend fun getJsonObject(path: String, query: Map<String, String?> = emptyMap()): JSONObject =
        JSONObject(executeWithFailover("GET", path, query, null))

    suspend fun getJsonArray(path: String, query: Map<String, String?> = emptyMap()): JSONArray =
        JSONArray(executeWithFailover("GET", path, query, null))

    suspend fun getString(path: String, query: Map<String, String?> = emptyMap()): String =
        executeWithFailover("GET", path, query, null)

    suspend fun getBytes(path: String, query: Map<String, String?> = emptyMap()): ByteArray =
        executeBytesWithFailover("GET", path, query, null, null)

    suspend fun postJson(path: String, body: JSONObject? = null, query: Map<String, String?> = emptyMap()): String =
        executeWithFailover("POST", path, query, body?.toString() ?: "")

    suspend fun postRaw(
        path: String,
        body: ByteArray,
        contentType: String,
        query: Map<String, String?> = emptyMap(),
    ): String = String(
        executeBytesWithFailover("POST", path, query, body, contentType),
        Charsets.UTF_8,
    )

    suspend fun delete(path: String, query: Map<String, String?> = emptyMap()): String =
        executeWithFailover("DELETE", path, query, null)

    /**
     * Resolves a Jellyfin/Emby user UUID via `Users/Me` with `/Users` list fallback
     * so server API-key sessions work identically across Cinema, Music, and Desktop.
     */
    suspend fun resolveUserIdFallback(): Pair<String, String?>? {
        val me = runCatching { getJsonObject("/Users/Me") }.getOrNull()
        val meId = me?.optString("Id").orEmpty().trim()
        if (meId.isNotEmpty()) {
            return meId to me?.optString("Name")?.takeIf { it.isNotBlank() }
        }
        val list = runCatching { getJsonArray("/Users") }.getOrNull() ?: return null
        var firstAdmin: Pair<String, String?>? = null
        var firstAny: Pair<String, String?>? = null
        for (i in 0 until list.length()) {
            val obj = list.optJSONObject(i) ?: continue
            val id = obj.optString("Id").trim()
            if (id.isEmpty()) continue
            val name = obj.optString("Name").takeIf { it.isNotBlank() }
            if (firstAny == null) firstAny = id to name
            if (firstAdmin == null && obj.optJSONObject("Policy")?.optBoolean("IsAdministrator", false) == true) {
                firstAdmin = id to name
            }
        }
        return firstAdmin ?: firstAny
    }

    private fun applyDialectHeaders(builder: Request.Builder): Request.Builder {
        builder.header("Authorization", authHeader)
        if (isEmby) {
            builder.header("X-Emby-Authorization", authHeader)
            config.token?.takeIf { it.isNotBlank() }?.let { token ->
                builder.header("X-Emby-Token", token)
                builder.header("X-MediaBrowser-Token", token)
            }
        } else {
            config.token?.takeIf { it.isNotBlank() }?.let { token ->
                builder.header("X-Emby-Token", token)
            }
        }
        return builder
    }

    private suspend fun executeWithFailover(
        method: String,
        path: String,
        query: Map<String, String?>,
        jsonBody: String?,
    ): String {
        val raw = jsonBody?.toByteArray(Charsets.UTF_8)
        val contentType = if (method == "POST") jsonMediaType.toString() else null
        return String(executeBytesWithFailover(method, path, query, raw, contentType), Charsets.UTF_8)
    }

    private suspend fun executeBytesWithFailover(
        method: String,
        path: String,
        query: Map<String, String?>,
        bodyBytes: ByteArray?,
        contentType: String?,
    ): ByteArray = withContext(Dispatchers.IO) {
        val candidates = buildList {
            if (activeBaseUrl.isNotBlank()) add(activeBaseUrl)
            for (u in config.normalizedBaseUrls) {
                if (u != activeBaseUrl) add(u)
            }
        }
        if (candidates.isEmpty()) {
            throw IllegalStateException("No baseUrls configured for server ${config.id}")
        }
        var lastError: IOException? = null
        for (base in candidates) {
            val url = buildUrl(path, query, base)
            val builder = applyDialectHeaders(Request.Builder().url(url))
            when (method) {
                "GET" -> builder.get()
                "POST" -> {
                    val mediaType = (contentType ?: jsonMediaType.toString()).toMediaType()
                    builder.post((bodyBytes ?: ByteArray(0)).toRequestBody(mediaType))
                }
                "DELETE" -> builder.delete()
                else -> error("Unsupported HTTP method: $method")
            }
            try {
                httpClient.newCall(builder.build()).execute().use { resp ->
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    if (!resp.isSuccessful) {
                        throw CinemaHttpException(
                            statusCode = resp.code,
                            url = url,
                            responseBody = String(bytes, Charsets.UTF_8),
                        )
                    }
                    activeBaseUrl = base
                    return@withContext bytes
                }
            } catch (ex: CinemaHttpException) {
                if (ex.statusCode in 400..499) throw ex
                lastError = ex
            } catch (ex: IOException) {
                lastError = ex
            }
        }
        throw lastError ?: IOException("All failover URLs failed for $path")
    }
}
