// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import android.content.Context
import de.faserf.aitransport.OpenAiChatClient
import de.faserf.aitransport.OpenAiChatConfig
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

enum class AiExecutionTier {
    ON_DEVICE_NPU_MANAGER,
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

/** Optional extension allowing an [OnDeviceNanoAdapter] to report whether NPU Manager or AICore handled the call. */
interface TierReportingOnDeviceAdapter : OnDeviceNanoAdapter {
    fun lastExecutionTier(): AiExecutionTier
}

/** Optional OmniRoute cloud fallback invoked ONLY when local AI is unavailable and opted in. */
interface OmniRouteFallbackAdapter {
    fun isConfigured(): Boolean
    suspend fun generate(request: AiSummaryRequest): Result<String>
}

class DefaultAiCoreDetector(private val context: Context) : TierReportingOnDeviceAdapter {
    private val runtime = PixelAiCoreRuntime(context.applicationContext)

    fun probeCapabilities(): PixelAiCapabilityReport = runtime.probeCapabilities()

    override fun lastExecutionTier(): AiExecutionTier = runtime.lastTier()

    override fun isAvailable(): Boolean = runtime.hasOnDeviceAccelerator()

    override suspend fun generate(request: AiSummaryRequest): Result<String> =
        runtime.generateOnDevice(request, GenAiTaskKind.SUMMARIZATION).map { it.first }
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
        val userPrompt = buildString {
            append(request.prompt)
            if (request.contextLines.isNotEmpty()) {
                append("\nContext:\n")
                request.contextLines.forEach { append("- ").append(it).append('\n') }
            }
        }
        OpenAiChatClient(httpClient = client).complete(
            config = OpenAiChatConfig(
                endpointUrl = baseUrlProvider(),
                apiKey = apiKeyProvider(),
                model = modelProvider().ifBlank { "auto/fast" },
                maxTokens = 120,
            ),
            systemPrompt = "Return a concise one-sentence SmartSpace summary.",
            userPrompt = userPrompt,
        )
    }

    companion object {
        private val defaultClient: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 5_000, readTimeoutMs = 12_000)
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
                val tier = (nanoAdapter as? TierReportingOnDeviceAdapter)?.lastExecutionTier()
                    ?.takeIf { it == AiExecutionTier.ON_DEVICE_NPU_MANAGER || it == AiExecutionTier.ON_DEVICE_AICORE_NANO }
                    ?: AiExecutionTier.ON_DEVICE_AICORE_NANO
                return AiSummaryResult(localRes.getOrThrow().trim(), tier)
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
        return AiSummaryResult(PixelAiCoreRuntime.extractiveSummarize(request), AiExecutionTier.ON_DEVICE_HEURISTIC)
    }
}
