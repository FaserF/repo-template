// SPDX-License-Identifier: MIT
package de.faserf.aitransport

import de.faserf.network.FaserfHttpPool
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
 * Configuration for an OpenAI/OmniRoute-compatible `/chat/completions` endpoint.
 */
data class OpenAiChatConfig(
    val endpointUrl: String,
    val apiKey: String? = null,
    val model: String = "auto/fast",
    val temperature: Double = 0.2,
    val maxTokens: Int? = null,
) {
    val resolvedUrl: String
        get() {
            val base = endpointUrl.trim().trimEnd('/')
            return if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
        }

    val isConfigured: Boolean
        get() = endpointUrl.isNotBlank() && !apiKey.isNullOrBlank()
}

/**
 * Unified pure-JVM OpenAI / OmniRoute `/chat/completions` client backed by [FaserfHttpPool].
 */
class OpenAiChatClient(
    private val httpClient: OkHttpClient = FaserfHttpPool.client(
        connectTimeoutMs = 6_000L,
        readTimeoutMs = 15_000L,
    ),
) {
    suspend fun complete(
        config: OpenAiChatConfig,
        systemPrompt: String? = null,
        userPrompt: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            completeBlocking(
                config = config,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                extraHeaders = extraHeaders,
            )
        }
    }

    fun completeBlocking(
        config: OpenAiChatConfig,
        systemPrompt: String? = null,
        userPrompt: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): String {
        val url = config.resolvedUrl
        require(url.isNotBlank()) { "Chat completions endpoint URL must not be blank" }
        val messages = JSONArray().apply {
            if (!systemPrompt.isNullOrBlank()) {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
            }
            put(JSONObject().put("role", "user").put("content", userPrompt))
        }
        val payload = JSONObject().apply {
            put("model", config.model)
            put("temperature", config.temperature)
            config.maxTokens?.let { put("max_tokens", it) }
            put("messages", messages)
        }
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
        config.apiKey?.trim()?.takeIf(String::isNotEmpty)?.let { key ->
            reqBuilder.header("Authorization", "Bearer $key")
        }
        extraHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("Chat completions HTTP ${resp.code}: $body")
            }
            val choices = JSONObject(body).optJSONArray("choices")
                ?: throw IOException("Chat completions response missing 'choices'")
            if (choices.length() == 0) {
                throw IOException("Chat completions returned empty 'choices'")
            }
            val content = choices.getJSONObject(0)
                .optJSONObject("message")
                ?.optString("content", "")
                .orEmpty()
                .trim()
            if (content.isEmpty()) {
                throw IOException("Chat completions returned empty message content")
            }
            return content
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /** Strips optional Markdown triple-backtick fences around structured JSON responses. */
        fun stripCodeFences(raw: String): String {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("```")) return trimmed
            val firstNewline = trimmed.indexOf('\n')
            val withoutOpen = if (firstNewline >= 0) trimmed.substring(firstNewline + 1) else trimmed.removePrefix("```")
            val closeIdx = withoutOpen.lastIndexOf("```")
            return (if (closeIdx >= 0) withoutOpen.substring(0, closeIdx) else withoutOpen).trim()
        }
    }
}
