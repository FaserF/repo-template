// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.common.CinemaHttpException
import de.faserf.cinemaproto.common.buildMediaBrowserAuthHeader
import de.faserf.cinemaproto.common.encodeQueryParam
import de.faserf.cinemaproto.common.normalizeBaseUrl
import de.faserf.cinemaproto.vault.MediaServerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Shared async OkHttp transport for Jellyfin & Emby REST endpoints with ordered base-URL failover.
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
            config.token?.let { put("api_key", it) }
            put("deviceId", config.deviceId)
        }
        val query = params.entries.joinToString("&") { "${encodeQueryParam(it.key)}=${encodeQueryParam(it.value)}" }
        return "$ws/socket?$query"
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
            val builder = Request.Builder()
                .url(url)
                .header("Authorization", authHeader)
                .header("X-Emby-Authorization", authHeader)
            config.token?.takeIf { it.isNotBlank() }?.let { token ->
                builder.header("X-Emby-Token", token)
                builder.header("X-MediaBrowser-Token", token)
            }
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
                // Do not retry client errors (4xx) across failover URLs.
                if (ex.statusCode in 400..499) throw ex
                lastError = ex
            } catch (ex: IOException) {
                lastError = ex
            }
        }
        throw lastError ?: IOException("All failover URLs failed for $path")
    }
}
