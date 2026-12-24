// SPDX-License-Identifier: MIT
package de.faserf.googlehome

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class GeminiLlmConfig(
    val endpointUrl: String = "",
    val apiKey: String = "",
    val model: String = "auto/fast",
) {
    val isConfigured: Boolean get() = endpointUrl.isNotBlank() && apiKey.isNotBlank()
}

/**
 * Optional OpenAI-compatible HTTP escalation client (e.g. OmniRoute or Gemini proxy)
 * used by [GeminiForHomeEngine] when endpoint + API key are supplied.
 */
class GeminiLlmClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build(),
    private val onWarn: (String) -> Unit = {},
) {
    suspend fun complete(
        config: GeminiLlmConfig,
        systemPrompt: String,
        userPrompt: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalStateException("Gemini LLM endpoint not configured"))
        }
        runCatching {
            val base = config.endpointUrl.trim().trimEnd('/')
            val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
            val bodyJson = JSONObject().apply {
                put("model", config.model)
                put("temperature", 0.1)
                put("messages", JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemPrompt))
                    put(JSONObject().put("role", "user").put("content", userPrompt))
                })
            }
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${config.apiKey}")
                .header("Content-Type", "application/json")
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
            httpClient.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    error("LLM HTTP ${response.code}")
                }
                val root = JSONObject(text)
                root.getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
                    .trim()
            }
        }.onFailure { err ->
            onWarn("Gemini LLM escalation failed (${err::class.simpleName}): falling back to local parser")
        }
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
