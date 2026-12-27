// SPDX-License-Identifier: MIT
package de.faserf.agy.client

import de.faserf.network.FaserfHttpPool

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * REST client for `agy_headless.*` services, HA Web-UI deep links, QR handoff URIs,
 * Shared-Soul state sync, and optional short AI quips.
 */
class HaAgyServiceClient(
    private val httpClient: OkHttpClient = defaultClient(),
) {
    suspend fun callService(
        haUrl: String,
        haToken: String,
        service: String,
        data: JSONObject = JSONObject(),
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val base = haUrl.trim().trimEnd('/')
            val req = Request.Builder()
                .url("$base/api/services/agy_headless/$service")
                .header("Authorization", "Bearer $haToken")
                .post(data.toString().toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HA service agy_headless.$service returned HTTP ${resp.code}")
                true
            }
        }
    }

    suspend fun wakeNode(haUrl: String, haToken: String, entryId: String): Result<Boolean> =
        callService(haUrl, haToken, "wake_node", JSONObject().put("entry_id", entryId))

    suspend fun restartInstance(haUrl: String, haToken: String, entryId: String): Result<Boolean> =
        callService(haUrl, haToken, "restart_instance", JSONObject().put("entry_id", entryId))

    suspend fun refreshQuota(haUrl: String, haToken: String, entryId: String? = null): Result<Boolean> =
        callService(
            haUrl,
            haToken,
            "refresh_quota",
            JSONObject().apply { if (!entryId.isNullOrBlank()) put("entry_id", entryId) },
        )

    suspend fun resumeTask(haUrl: String, haToken: String, entryId: String, sessionId: String? = null): Result<Boolean> =
        callService(
            haUrl,
            haToken,
            "resume_task",
            JSONObject().put("entry_id", entryId).apply {
                if (!sessionId.isNullOrBlank()) put("conversation_id", sessionId)
            },
        )

    suspend fun compactSession(haUrl: String, haToken: String, entryId: String, sessionId: String): Result<Boolean> =
        callService(
            haUrl,
            haToken,
            "compact_session",
            JSONObject().put("entry_id", entryId).put("session_id", sessionId),
        )

    suspend fun answerSession(
        haUrl: String,
        haToken: String,
        sessionId: String,
        entryId: String? = null,
        text: String? = null,
        optionIndices: List<Int>? = null,
        approve: Boolean? = null,
        mode: String? = null,
        model: String? = null,
    ): Result<Boolean> = callService(
        haUrl,
        haToken,
        "answer_session",
        JSONObject().put("session_id", sessionId).apply {
            if (!entryId.isNullOrBlank()) put("entry_id", entryId)
            if (text != null) put("text", text)
            if (optionIndices != null) put("option_indices", JSONArray(optionIndices))
            if (approve != null) put("approve", approve)
            if (!mode.isNullOrBlank()) put("mode", mode)
            if (!model.isNullOrBlank()) put("model", model)
        },
    )

    suspend fun stopSession(haUrl: String, haToken: String, sessionId: String, entryId: String? = null): Result<Boolean> =
        callService(haUrl, haToken, "stop_session", JSONObject().put("session_id", sessionId).apply { if (!entryId.isNullOrBlank()) put("entry_id", entryId) })

    suspend fun archiveSession(haUrl: String, haToken: String, sessionId: String, entryId: String? = null, archived: Boolean = true): Result<Boolean> =
        callService(haUrl, haToken, "archive_session", JSONObject().put("session_id", sessionId).put("archived", archived).apply { if (!entryId.isNullOrBlank()) put("entry_id", entryId) })

    suspend fun handoffSession(haUrl: String, haToken: String, sessionId: String, target: String, entryId: String? = null): Result<Boolean> =
        callService(haUrl, haToken, "handoff_session", JSONObject().put("session_id", sessionId).put("target", target).apply { if (!entryId.isNullOrBlank()) put("entry_id", entryId) })

    suspend fun routeTask(
        haUrl: String,
        haToken: String,
        prompt: String,
        project: String? = null,
        autoWake: Boolean = true,
    ): Result<Boolean> {
        val data = JSONObject()
            .put("prompt", prompt)
            .put("auto_wake", autoWake)
        if (!project.isNullOrBlank()) {
            data.put("preferred_domains", JSONArray().put(project.trim()))
        }
        return callService(haUrl, haToken, "route_task", data)
    }

    suspend fun pullCompanionSoulJson(haUrl: String, haToken: String): Result<String?> = withContext(Dispatchers.IO) {
        runCatching {
            val base = haUrl.trim().trimEnd('/')
            val req = Request.Builder()
                .url("$base/api/states/${HaAgyWsClient.COMPANION_SOUL_ENTITY_ID}")
                .header("Authorization", "Bearer $haToken")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 404) return@use null
                if (!resp.isSuccessful) error("Soul pull HTTP ${resp.code}")
                val body = resp.body?.string().orEmpty()
                JSONObject(body).optJSONObject("attributes")?.optString("soul_json")?.takeIf { it.isNotBlank() }
            }
        }
    }

    suspend fun pushCompanionSoulJson(
        haUrl: String,
        haToken: String,
        soulJson: String,
        summaryState: String,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val base = haUrl.trim().trimEnd('/')
            val payload = JSONObject()
                .put("state", summaryState)
                .put(
                    "attributes",
                    JSONObject()
                        .put("friendly_name", "Antigravity Companion Soul")
                        .put("icon", "mdi:robot-happy")
                        .put("soul_json", soulJson),
                )
            val req = Request.Builder()
                .url("$base/api/states/${HaAgyWsClient.COMPANION_SOUL_ENTITY_ID}")
                .header("Authorization", "Bearer $haToken")
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Soul push HTTP ${resp.code}")
                true
            }
        }
    }

    suspend fun fetchShortAiQuip(
        haUrl: String,
        haToken: String,
        moodName: String,
        contextHint: String,
        lang: String,
        omniRouteUrl: String = "",
        omniRouteApiKey: String = "",
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val prompt = "You are a tiny cute zero-G floating robot companion. " +
                "Reply in ${if (lang == "de") "German" else "English"}, max 12 words, no quotes. " +
                "Mood: $moodName. Context: $contextHint."
            val text = if (omniRouteUrl.isNotBlank()) {
                val base = omniRouteUrl.trim().trimEnd('/')
                val body = JSONObject()
                    .put("model", "auto/fast")
                    .put("max_tokens", 48)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                val req = Request.Builder()
                    .url("$base/chat/completions")
                    .apply { if (omniRouteApiKey.isNotBlank()) header("Authorization", "Bearer $omniRouteApiKey") }
                    .post(body.toString().toRequestBody(JSON_MEDIA))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("Quip HTTP ${resp.code}")
                    JSONObject(resp.body?.string().orEmpty())
                        .optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
                }
            } else {
                val base = haUrl.trim().trimEnd('/')
                val req = Request.Builder()
                    .url("$base/api/services/agy_headless/execute_ai_task?return_response=true")
                    .header("Authorization", "Bearer $haToken")
                    .post(JSONObject().put("prompt", prompt).toString().toRequestBody(JSON_MEDIA))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HA quip HTTP ${resp.code}")
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    obj.optJSONObject("service_response")?.optString("text")
                        ?: obj.optString("text", "")
                }
            }
            val clean = text.trim().trim('"').replace("\n", " ").take(120)
            if (clean.isEmpty()) error("Empty quip")
            clean
        }
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun buildHaPanelUrl(
            haBaseUrl: String,
            entryId: String? = null,
            tab: String = "overview",
            sessionId: String? = null,
        ): String {
            val base = haBaseUrl.trim().trimEnd('/')
            val params = buildList {
                if (tab.isNotBlank()) add("tab=${enc(tab)}")
                if (!entryId.isNullOrBlank()) add("entry_id=${enc(entryId)}")
                if (!sessionId.isNullOrBlank()) add("session_id=${enc(sessionId)}")
            }
            return if (params.isEmpty()) "$base/agy-headless" else "$base/agy-headless?${params.joinToString("&")}"
        }

        fun buildPhoneHandoffUri(entryId: String? = null, sessionId: String? = null): String {
            val params = buildList {
                if (!entryId.isNullOrBlank()) add("entry_id=${enc(entryId)}")
                if (!sessionId.isNullOrBlank()) add("session_id=${enc(sessionId)}")
            }
            return if (params.isEmpty()) "faserf-app://agents" else "faserf-app://agents?${params.joinToString("&")}"
        }

        private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())

        fun defaultClient(): OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 4_000L, readTimeoutMs = 6_000L)
    }
}
