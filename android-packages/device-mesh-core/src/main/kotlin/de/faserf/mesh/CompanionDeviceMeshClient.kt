// SPDX-License-Identifier: MIT
package de.faserf.mesh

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
 * Pure-JVM OkHttp client for direct LAN/Tailscale Companion v2 mesh endpoints:
 * - `GET  /api/v1/mesh/activity`
 * - `POST /api/v1/mesh/connect`
 * - `POST /api/v1/mesh/handoff`
 * - `POST /api/v1/mesh/file`
 */
class CompanionDeviceMeshClient(
    private val httpClient: OkHttpClient = FaserfHttpPool.client(
        connectTimeoutMs = 3_000L,
        readTimeoutMs = 6_000L,
        writeTimeoutMs = 8_000L,
    ),
) {
    suspend fun fetchActivity(
        baseUrl: String,
        bearerToken: String = "",
    ): Result<MeshActivityState?> = withContext(Dispatchers.IO) {
        val url = normalizeBaseUrl(baseUrl) ?: return@withContext Result.failure(
            IllegalArgumentException("Companion baseUrl is empty"),
        )
        val req = Request.Builder().url("$url/api/v1/mesh/activity").get().applyAuth(bearerToken).build()
        executeJson(req).mapCatching { json ->
            val act = json.optJSONObject("activity") ?: json.takeIf { it.has("appId") }
            act?.let(MeshActivityState::fromJson)
        }
    }

    suspend fun sendConnectCommand(
        baseUrl: String,
        bearerToken: String = "",
        command: MeshConnectCommand,
    ): Result<MeshHandoffAck> = withContext(Dispatchers.IO) {
        val url = normalizeBaseUrl(baseUrl) ?: return@withContext Result.failure(
            IllegalArgumentException("Companion baseUrl is empty"),
        )
        val body = command.toJson().toString().toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder().url("$url/api/v1/mesh/connect").post(body).applyAuth(bearerToken).build()
        executeJson(req).mapCatching { json ->
            MeshHandoffAck.fromJson(json).let { ack ->
                if (ack.handoffId.isBlank()) {
                    ack.copy(handoffId = command.requestId, targetDeviceId = command.targetDeviceId, transport = TRANSPORT_COMPANION)
                } else {
                    ack.copy(transport = TRANSPORT_COMPANION)
                }
            }
        }
    }

    suspend fun dispatchHandoff(
        baseUrl: String,
        bearerToken: String = "",
        envelope: MeshHandoffEnvelope,
    ): Result<MeshHandoffAck> = withContext(Dispatchers.IO) {
        val url = normalizeBaseUrl(baseUrl) ?: return@withContext Result.failure(
            IllegalArgumentException("Companion baseUrl is empty"),
        )
        val body = envelope.toJson().toString().toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder().url("$url/api/v1/mesh/handoff").post(body).applyAuth(bearerToken).build()
        executeJson(req).mapCatching { json ->
            MeshHandoffAck.fromJson(json).let { ack ->
                if (ack.handoffId.isBlank()) {
                    ack.copy(handoffId = envelope.handoffId, targetDeviceId = envelope.targetDeviceId, transport = TRANSPORT_COMPANION)
                } else {
                    ack.copy(transport = TRANSPORT_COMPANION)
                }
            }
        }
    }

    suspend fun uploadFileDrop(
        baseUrl: String,
        bearerToken: String = "",
        fileName: String,
        mimeType: String,
        fileBase64: String,
        sourceDeviceId: String,
    ): Result<MeshHandoffAck> = withContext(Dispatchers.IO) {
        val url = normalizeBaseUrl(baseUrl) ?: return@withContext Result.failure(
            IllegalArgumentException("Companion baseUrl is empty"),
        )
        val payload = JSONObject()
            .put("fileName", fileName)
            .put("mimeType", mimeType)
            .put("fileBase64", fileBase64)
            .put("sourceDeviceId", sourceDeviceId)
        val body = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder().url("$url/api/v1/mesh/file").post(body).applyAuth(bearerToken).build()
        executeJson(req).mapCatching { json ->
            MeshHandoffAck(
                handoffId = json.optString("handoffId", fileName),
                targetDeviceId = json.optString("targetDeviceId"),
                ok = json.optBoolean("ok", true),
                message = json.optString("message", "File delivered"),
                transport = TRANSPORT_COMPANION,
            )
        }
    }

    private fun executeJson(request: Request): Result<JSONObject> = runCatching {
        httpClient.newCall(request).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("Companion mesh HTTP ${resp.code}: ${raw.take(200)}")
            }
            if (raw.isBlank()) JSONObject().put("ok", true) else JSONObject(raw)
        }
    }

    private fun normalizeBaseUrl(raw: String): String? = raw.trim().trimEnd('/').takeIf { it.isNotEmpty() }

    private fun Request.Builder.applyAuth(token: String): Request.Builder = apply {
        if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}")
    }

    companion object {
        const val TRANSPORT_COMPANION = "companion_direct"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
