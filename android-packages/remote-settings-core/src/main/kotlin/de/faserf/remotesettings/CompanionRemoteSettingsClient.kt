// SPDX-License-Identifier: MIT
package de.faserf.remotesettings

import de.faserf.network.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

/**
 * Pure-JVM OkHttp client for direct LAN/Tailscale Companion v2 remote settings endpoints:
 * - `GET /api/v1/settings/schema`
 * - `POST /api/v1/settings/mutate`
 */
class CompanionRemoteSettingsClient(
    private val httpClient: OkHttpClient = FaserfHttpPool.client(
        connectTimeoutMs = 3_000L,
        readTimeoutMs = 8_000L,
        writeTimeoutMs = 8_000L,
    ),
) {
    suspend fun fetchSchema(
        baseUrl: String,
        bearerToken: String,
    ): Result<RemoteSettingsSchema> = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Companion baseUrl is empty"))
        }
        val reqBuilder = Request.Builder().url("$cleanBase/api/v1/settings/schema").get()
        if (bearerToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${bearerToken.trim()}")
        }
        executeJson(reqBuilder.build()).mapCatching { json ->
            val schemaJson = json.optJSONObject("schema") ?: json
            RemoteSettingsSchema.fromJson(schemaJson).copy(transport = TRANSPORT_COMPANION_DIRECT)
        }
    }

    suspend fun mutate(
        baseUrl: String,
        bearerToken: String,
        request: RemoteSettingsMutationRequest,
    ): Result<RemoteSettingsMutationResponse> = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Companion baseUrl is empty"))
        }
        val body = request.toJson().toString().toRequestBody(JSON_MEDIA_TYPE)
        val reqBuilder = Request.Builder().url("$cleanBase/api/v1/settings/mutate").post(body)
        if (bearerToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${bearerToken.trim()}")
        }
        executeJson(reqBuilder.build()).mapCatching { json ->
            RemoteSettingsMutationResponse.fromJson(json)
        }
    }

    private fun executeJson(request: Request): Result<JSONObject> = runCatching {
        httpClient.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("HTTP ${resp.code}: ${text.take(200)}")
            }
            if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

    companion object {
        const val TRANSPORT_COMPANION_DIRECT = "companion_direct"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
