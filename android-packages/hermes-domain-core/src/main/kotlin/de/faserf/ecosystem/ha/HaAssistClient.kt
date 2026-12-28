// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.ha

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class HaAssistPipeline(
    val id: String,
    val name: String,
    val language: String = "",
    val conversationEngine: String = "",
    val preferred: Boolean = false,
)

data class HaAssistReply(
    val speech: String,
    val conversationId: String? = null,
    val responseType: String = "action_done",
    val affectedEntities: List<String> = emptyList(),
    val success: Boolean = true,
    val error: String? = null,
)

/**
 * Pure-JVM Home Assistant Assist client serving as the primary self-hosted voice & command
 * interface (routing through HA Assist pipelines to HA, Hermes, OmniRoute, etc.).
 */
class HaAssistClient(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    fun isConfigured(): Boolean =
        baseUrlProvider().trim().isNotBlank() && tokenProvider().trim().isNotBlank()

    suspend fun runConversation(
        text: String,
        pipelineId: String? = null,
        conversationId: String? = null,
        language: String = "de",
        agentId: String? = null,
    ): HaAssistReply = withContext(Dispatchers.IO) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) {
            return@withContext HaAssistReply(speech = "", success = false, error = "empty_query")
        }
        val base = baseUrlProvider().trim().trimEnd('/')
        val token = tokenProvider().trim()
        if (base.isBlank() || token.isBlank()) {
            return@withContext HaAssistReply(speech = "", success = false, error = "not_configured")
        }
        val resolvedAgent = agentId?.takeIf { it.isNotBlank() }
            ?: pipelineId?.takeIf { it.isNotBlank() }?.let { resolveConversationAgent(base, token, it) }

        val body = JSONObject()
            .put("text", cleanText)
            .put("language", language.ifBlank { "de" })
        conversationId?.takeIf { it.isNotBlank() }?.let { body.put("conversation_id", it) }
        resolvedAgent?.takeIf { it.isNotBlank() }?.let { body.put("agent_id", it) }

        val req = Request.Builder()
            .url("$base/api/conversation/process")
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()

        try {
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext HaAssistReply(
                        speech = "",
                        success = false,
                        error = "http_${resp.code}",
                    )
                }
                parseConversationResponse(raw)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ex: Exception) {
            HaAssistReply(speech = "", success = false, error = ex.message ?: "request_failed")
        }
    }

    /** Lists available HA Assist pipelines via REST fallback or empty list when unsupported. */
    suspend fun listPipelines(): List<HaAssistPipeline> = withContext(Dispatchers.IO) {
        val base = baseUrlProvider().trim().trimEnd('/')
        val token = tokenProvider().trim()
        if (base.isBlank() || token.isBlank()) return@withContext emptyList()
        val req = Request.Builder()
            .url("$base/api/config/assist_pipeline/pipelines")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val raw = resp.body?.string().orEmpty().trim()
                if (raw.startsWith("[")) {
                    parsePipelinesArray(JSONArray(raw), preferredId = null)
                } else {
                    val obj = JSONObject(raw)
                    val arr = obj.optJSONArray("pipelines") ?: JSONArray()
                    val preferred = obj.optString("preferred_pipeline").ifBlank { null }
                    parsePipelinesArray(arr, preferredId = preferred)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun resolveConversationAgent(base: String, token: String, pipelineId: String): String? {
        val pipelines = listPipelines()
        return pipelines.firstOrNull { it.id == pipelineId }?.conversationEngine?.takeIf { it.isNotBlank() }
    }

    companion object {
        fun parseConversationResponse(raw: String): HaAssistReply {
            val root = runCatching { JSONObject(raw) }.getOrNull()
                ?: return HaAssistReply(speech = "", success = false, error = "invalid_json")
            val convId = root.optString("conversation_id").takeIf { it.isNotBlank() }
            val resp = root.optJSONObject("response") ?: JSONObject()
            val responseType = resp.optString("response_type", "action_done")
            val speech = resp.optJSONObject("speech")
                ?.optJSONObject("plain")
                ?.optString("speech")
                .orEmpty()
                .trim()
            val affected = buildList {
                val data = resp.optJSONObject("data") ?: return@buildList
                val successArr = data.optJSONArray("success") ?: return@buildList
                for (i in 0 until successArr.length()) {
                    val item = successArr.optJSONObject(i) ?: continue
                    val name = item.optString("name").ifBlank { item.optString("id") }
                    if (name.isNotBlank()) add(name)
                }
            }
            val isError = responseType.equals("error", ignoreCase = true)
            return HaAssistReply(
                speech = speech,
                conversationId = convId,
                responseType = responseType,
                affectedEntities = affected,
                success = !isError,
                error = if (isError) speech.ifBlank { "assist_error" } else null,
            )
        }

        fun parsePipelinesArray(arr: JSONArray, preferredId: String?): List<HaAssistPipeline> = buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").ifBlank { continue }
                add(
                    HaAssistPipeline(
                        id = id,
                        name = o.optString("name", id).ifBlank { id },
                        language = o.optString("language"),
                        conversationEngine = o.optString("conversation_engine"),
                        preferred = id == preferredId,
                    ),
                )
            }
        }
    }
}
