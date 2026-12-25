// SPDX-License-Identifier: MIT
package de.faserf.googlehome

import de.faserf.aitransport.OpenAiChatClient
import de.faserf.aitransport.OpenAiChatConfig
import de.faserf.network.FaserfHttpPool
import okhttp3.OkHttpClient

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
    httpClient: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 6_000L, readTimeoutMs = 12_000L),
    private val onWarn: (String) -> Unit = {},
) {
    private val chatClient = OpenAiChatClient(httpClient = httpClient)

    suspend fun complete(
        config: GeminiLlmConfig,
        systemPrompt: String,
        userPrompt: String,
    ): Result<String> {
        if (!config.isConfigured) {
            return Result.failure(IllegalStateException("Gemini LLM endpoint not configured"))
        }
        return chatClient.complete(
            config = OpenAiChatConfig(
                endpointUrl = config.endpointUrl,
                apiKey = config.apiKey,
                model = config.model,
                temperature = 0.1,
            ),
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
        ).onFailure { err ->
            onWarn("Gemini LLM escalation failed (${err::class.simpleName}): falling back to local parser")
        }
    }
}
