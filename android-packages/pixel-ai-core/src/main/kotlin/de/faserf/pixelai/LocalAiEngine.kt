// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

enum class AiExecutionTier {
    ON_DEVICE_AICORE_NANO,
    ON_DEVICE_HEURISTIC,
    OMNIROUTE_FALLBACK,
}

data class AiSummaryRequest(
    val prompt: String,
    val contextLines: List<String> = emptyList(),
    val requireCloudReasoning: Boolean = false,
)

data class AiSummaryResult(
    val text: String,
    val tier: AiExecutionTier,
)

/** Abstraction for an on-device AICore / Gemini Nano runtime (injected or reflected). */
interface OnDeviceNanoAdapter {
    fun isAvailable(): Boolean
    suspend fun generate(request: AiSummaryRequest): Result<String>
}

/** Optional OmniRoute cloud fallback invoked ONLY when local AI is unavailable and opted in. */
interface OmniRouteFallbackAdapter {
    fun isConfigured(): Boolean
    suspend fun generate(request: AiSummaryRequest): Result<String>
}

class DefaultAiCoreDetector(private val context: Context) : OnDeviceNanoAdapter {
    private val app = context.applicationContext

    override fun isAvailable(): Boolean = runCatching {
        app.packageManager.getPackageInfo("com.google.android.aicore", PackageManager.GET_META_DATA)
        true
    }.getOrDefault(false)

    override suspend fun generate(request: AiSummaryRequest): Result<String> =
        // Reflection/ML Kit GenAI bridge slot: returns unavailable unless AICore client lib is bundled
        Result.failure(UnsupportedOperationException("AICore GenAI client adapter not bound on this build"))
}

class HttpOmniRouteFallback(
    private val baseUrlProvider: () -> String,
    private val apiKeyProvider: () -> String,
    private val modelProvider: () -> String = { "auto/fast" },
    private val client: OkHttpClient = defaultClient,
) : OmniRouteFallbackAdapter {
    override fun isConfigured(): Boolean =
        baseUrlProvider().trim().startsWith("http") && apiKeyProvider().trim().isNotEmpty()

    override suspend fun generate(request: AiSummaryRequest): Result<String> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(IllegalStateException("OmniRoute not configured"))
        runCatching {
            val base = baseUrlProvider().trim().trimEnd('/')
            val messages = JSONArray()
                .put(JSONObject().put("role", "system").put("content", "Return a concise one-sentence SmartSpace summary."))
                .put(
                    JSONObject().put("role", "user").put(
                        "content",
                        buildString {
                            append(request.prompt)
                            if (request.contextLines.isNotEmpty()) {
                                append("\nContext:\n")
                                request.contextLines.forEach { append("- ").append(it).append('\n') }
                            }
                        },
                    ),
                )
            val body = JSONObject()
                .put("model", modelProvider().ifBlank { "auto/fast" })
                .put("messages", messages)
                .put("max_tokens", 120)
                .toString()
                .toRequestBody(JSON_MEDIA_TYPE)
            val req = Request.Builder()
                .url("$base/chat/completions")
                .header("Authorization", "Bearer ${apiKeyProvider().trim()}")
                .header("Content-Type", "application/json")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "OmniRoute HTTP ${resp.code}" }
                val root = JSONObject(resp.body?.string().orEmpty())
                val content = root.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                    .orEmpty()
                    .trim()
                check(content.isNotEmpty()) { "Empty OmniRoute response" }
                content
            }
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }
}

/**
 * Tiered local-first AI router:
 * 1. On-device AICore / Gemini Nano (when available & not explicitly cloud-forced).
 * 2. OmniRoute fallback (ONLY when enabled AND either cloud requested or local unavailable).
 * 3. Deterministic zero-network heuristic summary (always succeeds).
 */
class LocalAiEngine(
    private val nanoAdapter: OnDeviceNanoAdapter,
    private val omniRouteAdapter: OmniRouteFallbackAdapter? = null,
    private val preferLocal: () -> Boolean = { true },
    private val omniRouteFallbackEnabled: () -> Boolean = { false },
) {
    suspend fun summarize(request: AiSummaryRequest): AiSummaryResult {
        var localFailed = false
        if (!request.requireCloudReasoning && preferLocal() && nanoAdapter.isAvailable()) {
            val localRes = nanoAdapter.generate(request)
            if (localRes.isSuccess && localRes.getOrNull().orEmpty().isNotBlank()) {
                return AiSummaryResult(localRes.getOrThrow().trim(), AiExecutionTier.ON_DEVICE_AICORE_NANO)
            }
            localFailed = true
        }
        val allowCloud = omniRouteFallbackEnabled() && omniRouteAdapter?.isConfigured() == true
        if (allowCloud && (request.requireCloudReasoning || !nanoAdapter.isAvailable() || localFailed)) {
            val cloudRes = omniRouteAdapter!!.generate(request)
            if (cloudRes.isSuccess && cloudRes.getOrNull().orEmpty().isNotBlank()) {
                return AiSummaryResult(cloudRes.getOrThrow().trim(), AiExecutionTier.OMNIROUTE_FALLBACK)
            }
        }
        return AiSummaryResult(buildHeuristicSummary(request), AiExecutionTier.ON_DEVICE_HEURISTIC)
    }

    private fun buildHeuristicSummary(request: AiSummaryRequest): String {
        val cleaned = request.contextLines.map { it.trim() }.filter { it.isNotEmpty() }
        return when {
            cleaned.isEmpty() -> request.prompt.trim().take(120)
            cleaned.size == 1 -> cleaned.first().take(140)
            else -> cleaned.take(2).joinToString(" • ").take(160)
        }
    }
}
