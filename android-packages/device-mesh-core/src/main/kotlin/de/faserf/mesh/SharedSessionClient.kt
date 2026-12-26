// SPDX-License-Identifier: MIT
package de.faserf.mesh

import de.faserf.network.FaserfHttpPool
import de.faserf.network.toObjectList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

/**
 * Pure-JVM OkHttp client for Shareable Session host & guest endpoints.
 */
class SharedSessionClient(
    private val httpClient: OkHttpClient = FaserfHttpPool.client(
        connectTimeoutMs = 4_000L,
        readTimeoutMs = 8_000L,
        writeTimeoutMs = 8_000L,
    ),
) {
    suspend fun createSession(
        baseUrl: String,
        bearerToken: String = "",
        request: SharedSessionCreateRequest,
    ): Result<SharedSessionState> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val body = request.toJson().toString().toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder().url("$url/api/v1/sessions").post(body).applyAuth(bearerToken).build()
        executeJson(req).mapCatching(::parseSessionState)
    }

    suspend fun listSessions(
        baseUrl: String,
        bearerToken: String = "",
    ): Result<List<SharedSessionState>> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val req = Request.Builder().url("$url/api/v1/sessions").get().applyAuth(bearerToken).build()
        executeJson(req).mapCatching { json ->
            json.optJSONArray("sessions")?.toObjectList()?.map(SharedSessionState::fromJson).orEmpty()
        }
    }

    suspend fun getSession(
        baseUrl: String,
        sessionId: String,
        bearerToken: String = "",
    ): Result<SharedSessionState> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val req = Request.Builder().url("$url/api/v1/sessions/${enc(sessionId)}").get().applyAuth(bearerToken).build()
        executeJson(req).mapCatching(::parseSessionState)
    }

    suspend fun updateConfig(
        baseUrl: String,
        sessionId: String,
        config: SharedSessionConfig,
        password: String? = null,
        bearerToken: String = "",
    ): Result<SharedSessionState> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val payload = JSONObject().put("config", config.toJson())
        if (password != null) payload.put("password", password)
        val body = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder()
            .url("$url/api/v1/sessions/${enc(sessionId)}/config")
            .patch(body)
            .applyAuth(bearerToken)
            .build()
        executeJson(req).mapCatching(::parseSessionState)
    }

    suspend fun rotateLink(
        baseUrl: String,
        sessionId: String,
        bearerToken: String = "",
    ): Result<SharedSessionState> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val req = Request.Builder()
            .url("$url/api/v1/sessions/${enc(sessionId)}/rotate-link")
            .post(EMPTY_JSON)
            .applyAuth(bearerToken)
            .build()
        executeJson(req).mapCatching(::parseSessionState)
    }

    suspend fun approveGuest(
        baseUrl: String,
        sessionId: String,
        guestId: String,
        bearerToken: String = "",
    ): Result<SharedSessionState> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val req = Request.Builder()
            .url("$url/api/v1/sessions/${enc(sessionId)}/participants/${enc(guestId)}/approve")
            .post(EMPTY_JSON)
            .applyAuth(bearerToken)
            .build()
        executeJson(req).mapCatching(::parseSessionState)
    }

    suspend fun kickGuest(
        baseUrl: String,
        sessionId: String,
        guestId: String,
        bearerToken: String = "",
    ): Result<SharedSessionState> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val req = Request.Builder()
            .url("$url/api/v1/sessions/${enc(sessionId)}/participants/${enc(guestId)}/kick")
            .post(EMPTY_JSON)
            .applyAuth(bearerToken)
            .build()
        executeJson(req).mapCatching(::parseSessionState)
    }

    suspend fun updateGuestPermissions(
        baseUrl: String,
        sessionId: String,
        guestId: String,
        overrides: SharedSessionPermissionOverrides,
        bearerToken: String = "",
    ): Result<SharedSessionState> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val payload = JSONObject().put("permissionOverrides", overrides.toJson())
        val body = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder()
            .url("$url/api/v1/sessions/${enc(sessionId)}/participants/${enc(guestId)}/permissions")
            .patch(body)
            .applyAuth(bearerToken)
            .build()
        executeJson(req).mapCatching(::parseSessionState)
    }

    suspend fun endSession(
        baseUrl: String,
        sessionId: String,
        bearerToken: String = "",
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val req = Request.Builder()
            .url("$url/api/v1/sessions/${enc(sessionId)}")
            .delete()
            .applyAuth(bearerToken)
            .build()
        executeJson(req).map { Unit }
    }

    suspend fun getJoinPreview(
        baseUrl: String,
        shareToken: String,
    ): Result<SharedSessionJoinPreview> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val req = Request.Builder().url("$url/api/v1/join/${enc(shareToken)}").get().build()
        executeJson(req).mapCatching { json ->
            SharedSessionJoinPreview.fromJson(json.optJSONObject("preview") ?: json)
        }
    }

    suspend fun joinSession(
        baseUrl: String,
        shareToken: String,
        request: SharedSessionJoinRequest,
    ): Result<SharedSessionJoinResponse> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val body = request.toJson().toString().toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder().url("$url/api/v1/join/${enc(shareToken)}").post(body).build()
        executeJson(req).mapCatching(SharedSessionJoinResponse::fromJson)
    }

    suspend fun addToQueue(
        baseUrl: String,
        sessionId: String,
        item: SharedSessionQueueItem,
        token: String = "",
    ): Result<SharedSessionState> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val body = item.toJson().toString().toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder()
            .url("$url/api/v1/sessions/${enc(sessionId)}/queue")
            .post(body)
            .applyAuth(token)
            .build()
        executeJson(req).mapCatching(::parseSessionState)
    }

    suspend fun removeFromQueue(
        baseUrl: String,
        sessionId: String,
        itemId: String,
        token: String = "",
    ): Result<SharedSessionState> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val req = Request.Builder()
            .url("$url/api/v1/sessions/${enc(sessionId)}/queue/${enc(itemId)}")
            .delete()
            .applyAuth(token)
            .build()
        executeJson(req).mapCatching(::parseSessionState)
    }

    suspend fun reorderQueue(
        baseUrl: String,
        sessionId: String,
        fromIndex: Int,
        toIndex: Int,
        token: String = "",
    ): Result<SharedSessionState> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val payload = JSONObject().put("fromIndex", fromIndex).put("toIndex", toIndex)
        val body = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder()
            .url("$url/api/v1/sessions/${enc(sessionId)}/queue/reorder")
            .post(body)
            .applyAuth(token)
            .build()
        executeJson(req).mapCatching(::parseSessionState)
    }

    suspend fun sendPlaybackAction(
        baseUrl: String,
        sessionId: String,
        action: String,
        positionMs: Long? = null,
        volume: Double? = null,
        token: String = "",
    ): Result<SharedSessionState> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val payload = JSONObject().put("action", action)
        positionMs?.let { payload.put("positionMs", it.coerceAtLeast(0L)) }
        volume?.let { payload.put("volume", it.coerceIn(0.0, 1.0)) }
        val body = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder()
            .url("$url/api/v1/sessions/${enc(sessionId)}/playback")
            .post(body)
            .applyAuth(token)
            .build()
        executeJson(req).mapCatching(::parseSessionState)
    }

    suspend fun voteToSkip(
        baseUrl: String,
        sessionId: String,
        token: String = "",
    ): Result<SharedSessionState> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val req = Request.Builder()
            .url("$url/api/v1/sessions/${enc(sessionId)}/vote-skip")
            .post(EMPTY_JSON)
            .applyAuth(token)
            .build()
        executeJson(req).mapCatching(::parseSessionState)
    }

    suspend fun sendReaction(
        baseUrl: String,
        sessionId: String,
        emoji: String,
        token: String = "",
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val payload = JSONObject().put("emoji", emoji)
        val body = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder()
            .url("$url/api/v1/sessions/${enc(sessionId)}/reactions")
            .post(body)
            .applyAuth(token)
            .build()
        executeJson(req).map { Unit }
    }

    suspend fun searchCatalog(
        baseUrl: String,
        sessionId: String,
        query: String,
        provider: String? = null,
        token: String = "",
    ): Result<List<SharedSessionCatalogItem>> = withContext(Dispatchers.IO) {
        val url = requireBaseUrl(baseUrl) ?: return@withContext emptyBaseUrlFailure()
        val httpUrl = "$url/api/v1/sessions/${enc(sessionId)}/catalog".toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("q", query)
            ?.apply { if (!provider.isNullOrBlank()) addQueryParameter("provider", provider) }
            ?.build()
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid catalog URL"))
        val req = Request.Builder().url(httpUrl).get().applyAuth(token).build()
        executeJson(req).mapCatching { json ->
            json.optJSONArray("items")?.toObjectList()?.map(SharedSessionCatalogItem::fromJson).orEmpty()
        }
    }

    private fun parseSessionState(json: JSONObject): SharedSessionState =
        SharedSessionState.fromJson(json.optJSONObject("session") ?: json.optJSONObject("state") ?: json)

    private fun executeJson(request: Request): Result<JSONObject> = runCatching {
        httpClient.newCall(request).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("Shared session HTTP ${resp.code}: ${raw.take(200)}")
            }
            if (raw.isBlank()) JSONObject().put("ok", true) else JSONObject(raw)
        }
    }

    private fun requireBaseUrl(raw: String): String? = raw.trim().trimEnd('/').takeIf { it.isNotEmpty() }

    private fun <T> emptyBaseUrlFailure(): Result<T> =
        Result.failure(IllegalArgumentException("Shared session baseUrl is empty"))

    private fun enc(segment: String): String =
        java.net.URLEncoder.encode(segment.trim(), Charsets.UTF_8.name()).replace("+", "%20")

    private fun Request.Builder.applyAuth(token: String): Request.Builder = apply {
        if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}")
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val EMPTY_JSON = "{}".toRequestBody(JSON_MEDIA_TYPE)
    }
}
