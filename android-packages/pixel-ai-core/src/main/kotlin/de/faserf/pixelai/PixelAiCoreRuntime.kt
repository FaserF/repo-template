// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** LiteRT / NPU delegate selection descriptor for Tensor G5 / Android 17 QPR3–18 runtimes. */
enum class LiteRtDelegateTarget {
    ANDROID_NPU_MANAGER,
    AICORE_TPU,
    GPU_FP16,
    CPU_XNNPACK,
}

/** Task hint selecting the matching ML Kit GenAI reflective entry point. */
enum class GenAiTaskKind {
    PROMPT,
    SUMMARIZATION,
    PROOFREADING,
    REWRITING,
}

/** Capability probe snapshot returned by [PixelAiCoreRuntime]. */
data class PixelAiCapabilityReport(
    val npuManagerPresent: Boolean,
    val npuServiceAvailable: Boolean,
    val aiCorePackageInstalled: Boolean,
    val mlKitGenAiPresent: Boolean,
    val availableGenAiTasks: Set<GenAiTaskKind>,
    val liteRtDelegate: LiteRtDelegateTarget,
    val inferenceBudget: InferenceBudget,
    val activeTier: AiExecutionTier,
)

/**
 * Reflection/SPI bridge slot for Android 18 Beta `android.hardware.npu.NpuManager`.
 * Callers or vendor plugins may register a concrete [NpuDelegate] without linking against API 38 stubs.
 */
interface NpuDelegate {
    fun isReady(): Boolean
    suspend fun generate(request: AiSummaryRequest, delegateTarget: LiteRtDelegateTarget): Result<String>
}

/**
 * Reflection/SPI bridge slot for Pixel 10 Pro / Android 17 QPR3 AICore & ML Kit GenAI APIs.
 */
interface AiCoreGenAiDelegate {
    fun isReady(): Boolean
    suspend fun generate(request: AiSummaryRequest, task: GenAiTaskKind): Result<String>
}

/**
 * Real 4-tier runtime detector & execution dispatcher replacing the unconditional stub:
 * 1. `ON_DEVICE_NPU_MANAGER`: reflective Android 18 Beta `NpuManager` (`npu` service) + delegate slot.
 * 2. `ON_DEVICE_AICORE_NANO`: AICore / ML Kit GenAI reflective/SPI bridge (`Generation`, `Summarization`,
 *    `Proofreading`, `Rewriting`) with LiteRT delegate selection and safe downloading/unbound fallback.
 * 3. `ON_DEVICE_HEURISTIC`: deterministic offline extractive summarizer/classifier (API 26+).
 * 4. `OMNIROUTE_FALLBACK`: opt-in cloud fallback via [HttpOmniRouteFallback] (`OpenAiChatClient`).
 */
class PixelAiCoreRuntime(
    private val context: Context,
    private val npuDelegate: NpuDelegate? = null,
    private val aiCoreDelegate: AiCoreGenAiDelegate? = null,
) {
    private val app = context.applicationContext

    @Volatile
    private var lastExecutionTier: AiExecutionTier = AiExecutionTier.ON_DEVICE_HEURISTIC

    fun lastTier(): AiExecutionTier = lastExecutionTier

    fun probeCapabilities(): PixelAiCapabilityReport {
        val profile = runCatching { TensorG5HardwareProfile.probe(app) }.getOrNull()
        val budget = profile?.budget ?: InferenceBudget.THROTTLED_BATCH
        val npuClass = classExists(NPU_MANAGER_CLASS)
        val npuService = runCatching { app.getSystemService(NPU_SERVICE_NAME) != null }.getOrDefault(false)
        val aiCoreInstalled = isAiCoreInstalled(app)
        val tasks = GenAiTaskKind.entries.filterTo(linkedSetOf()) { task ->
            classExists(genAiClassFor(task))
        }
        val mlKitPresent = tasks.isNotEmpty()
        val delegate = selectLiteRtDelegate(npuClass && npuService, aiCoreInstalled, budget)
        val activeTier = resolveActiveTier(
            budget = budget,
            npuReady = (npuDelegate?.isReady() == true) || (npuClass && npuService),
            aiCoreReady = (aiCoreDelegate?.isReady() == true) || aiCoreInstalled || mlKitPresent,
        )
        return PixelAiCapabilityReport(
            npuManagerPresent = npuClass,
            npuServiceAvailable = npuService,
            aiCorePackageInstalled = aiCoreInstalled,
            mlKitGenAiPresent = mlKitPresent,
            availableGenAiTasks = tasks,
            liteRtDelegate = delegate,
            inferenceBudget = budget,
            activeTier = activeTier,
        )
    }

    /** Returns true when either the NPU Manager or AICore / ML Kit GenAI tier can be probed/invoked. */
    fun hasOnDeviceAccelerator(): Boolean {
        val report = probeCapabilities()
        return report.inferenceBudget != InferenceBudget.CLOUD_OR_HEURISTIC_ONLY &&
            (report.npuServiceAvailable || report.aiCorePackageInstalled || report.mlKitGenAiPresent ||
                npuDelegate?.isReady() == true || aiCoreDelegate?.isReady() == true)
    }

    /** Executes Tier 1 (NPU Manager) then Tier 2 (AICore / ML Kit GenAI) with clean failure result. */
    suspend fun generateOnDevice(
        request: AiSummaryRequest,
        task: GenAiTaskKind = GenAiTaskKind.SUMMARIZATION,
    ): Result<Pair<String, AiExecutionTier>> = withContext(Dispatchers.Default) {
        val report = probeCapabilities()
        if (report.inferenceBudget == InferenceBudget.CLOUD_OR_HEURISTIC_ONLY) {
            return@withContext Result.failure(
                IllegalStateException("On-device inference deferred due to thermal/memory budget"),
            )
        }

        // Tier 1: Android 18 Beta NpuManager / registered NpuDelegate
        if (npuDelegate != null && npuDelegate.isReady()) {
            val npuRes = npuDelegate.generate(request, report.liteRtDelegate)
            val text = npuRes.getOrNull()?.trim().orEmpty()
            if (npuRes.isSuccess && text.isNotEmpty()) {
                lastExecutionTier = AiExecutionTier.ON_DEVICE_NPU_MANAGER
                return@withContext Result.success(text to AiExecutionTier.ON_DEVICE_NPU_MANAGER)
            }
        } else if (report.npuManagerPresent && report.npuServiceAvailable) {
            val reflectiveNpu = tryReflectiveNpuSummary(request)
            if (reflectiveNpu != null) {
                lastExecutionTier = AiExecutionTier.ON_DEVICE_NPU_MANAGER
                return@withContext Result.success(reflectiveNpu to AiExecutionTier.ON_DEVICE_NPU_MANAGER)
            }
        }

        // Tier 2: Pixel 10 Pro / Android 17 QPR3 AICore & ML Kit GenAI
        if (aiCoreDelegate != null && aiCoreDelegate.isReady()) {
            val aiRes = aiCoreDelegate.generate(request, task)
            val text = aiRes.getOrNull()?.trim().orEmpty()
            if (aiRes.isSuccess && text.isNotEmpty()) {
                lastExecutionTier = AiExecutionTier.ON_DEVICE_AICORE_NANO
                return@withContext Result.success(text to AiExecutionTier.ON_DEVICE_AICORE_NANO)
            }
        } else if (report.mlKitGenAiPresent) {
            val reflectiveGenAi = tryReflectiveMlKitGenAi(task, request)
            if (reflectiveGenAi != null) {
                lastExecutionTier = AiExecutionTier.ON_DEVICE_AICORE_NANO
                return@withContext Result.success(reflectiveGenAi to AiExecutionTier.ON_DEVICE_AICORE_NANO)
            }
        }

        lastExecutionTier = AiExecutionTier.ON_DEVICE_HEURISTIC
        val reason = when {
            report.aiCorePackageInstalled && !report.mlKitGenAiPresent ->
                "AICore installed but ML Kit GenAI client model/bridge not yet bound"
            report.mlKitGenAiPresent ->
                "ML Kit GenAI model downloading or feature status unavailable"
            else ->
                "No bound NPU or AICore GenAI runtime on this device"
        }
        Result.failure(IllegalStateException(reason))
    }

    private fun tryReflectiveNpuSummary(request: AiSummaryRequest): String? = runCatching {
        val service = app.getSystemService(NPU_SERVICE_NAME) ?: return null
        val method = service.javaClass.methods.firstOrNull { m ->
            m.name == "runTextInference" && m.parameterTypes.size == 1 && m.parameterTypes[0] == String::class.java
        } ?: return null
        val prompt = formatPrompt(request)
        (method.invoke(service, prompt) as? String)?.trim()?.takeIf(String::isNotEmpty)
    }.getOrNull()

    private fun tryReflectiveMlKitGenAi(task: GenAiTaskKind, request: AiSummaryRequest): String? = runCatching {
        val className = genAiClassFor(task)
        val cls = Class.forName(className)
        val clientGetter = cls.methods.firstOrNull { it.name == "getClient" && it.parameterTypes.isEmpty() }
            ?: return null
        val client = clientGetter.invoke(null) ?: return null
        val checkStatus = client.javaClass.methods.firstOrNull {
            it.name == "checkFeatureStatus" && it.parameterTypes.isEmpty()
        }
        if (checkStatus != null) {
            // Only proceed when feature status resolves synchronously to AVAILABLE (3) or DOWNLOADABLE check passes.
            val status = checkStatus.invoke(client)
            val statusName = status?.toString().orEmpty()
            if (statusName.contains("UNAVAILABLE", ignoreCase = true) ||
                statusName.contains("DOWNLOADING", ignoreCase = true)
            ) {
                return null
            }
        }
        val runMethod = client.javaClass.methods.firstOrNull { m ->
            m.name == "generateContent" && m.parameterTypes.size == 1 && m.parameterTypes[0] == String::class.java
        } ?: return null
        (runMethod.invoke(client, formatPrompt(request)) as? String)?.trim()?.takeIf(String::isNotEmpty)
    }.getOrNull()

    companion object {
        const val NPU_MANAGER_CLASS = "android.hardware.npu.NpuManager"
        const val NPU_SERVICE_NAME = "npu"
        const val AICORE_PACKAGE = "com.google.android.aicore"

        const val MLKIT_GENAI_PROMPT = "com.google.mlkit.genai.prompt.Generation"
        const val MLKIT_GENAI_SUMMARIZATION = "com.google.mlkit.genai.summarization.Summarization"
        const val MLKIT_GENAI_PROOFREADING = "com.google.mlkit.genai.proofreading.Proofreading"
        const val MLKIT_GENAI_REWRITING = "com.google.mlkit.genai.rewriting.Rewriting"

        fun genAiClassFor(task: GenAiTaskKind): String = when (task) {
            GenAiTaskKind.PROMPT -> MLKIT_GENAI_PROMPT
            GenAiTaskKind.SUMMARIZATION -> MLKIT_GENAI_SUMMARIZATION
            GenAiTaskKind.PROOFREADING -> MLKIT_GENAI_PROOFREADING
            GenAiTaskKind.REWRITING -> MLKIT_GENAI_REWRITING
        }

        fun selectLiteRtDelegate(
            npuAvailable: Boolean,
            aiCoreInstalled: Boolean,
            budget: InferenceBudget,
        ): LiteRtDelegateTarget = when {
            budget == InferenceBudget.CLOUD_OR_HEURISTIC_ONLY -> LiteRtDelegateTarget.CPU_XNNPACK
            npuAvailable && budget == InferenceBudget.FULL_NPU_CONCURRENT -> LiteRtDelegateTarget.ANDROID_NPU_MANAGER
            aiCoreInstalled -> LiteRtDelegateTarget.AICORE_TPU
            budget == InferenceBudget.FULL_NPU_CONCURRENT -> LiteRtDelegateTarget.GPU_FP16
            else -> LiteRtDelegateTarget.CPU_XNNPACK
        }

        fun resolveActiveTier(
            budget: InferenceBudget,
            npuReady: Boolean,
            aiCoreReady: Boolean,
        ): AiExecutionTier = when {
            budget == InferenceBudget.CLOUD_OR_HEURISTIC_ONLY -> AiExecutionTier.ON_DEVICE_HEURISTIC
            npuReady -> AiExecutionTier.ON_DEVICE_NPU_MANAGER
            aiCoreReady -> AiExecutionTier.ON_DEVICE_AICORE_NANO
            else -> AiExecutionTier.ON_DEVICE_HEURISTIC
        }

        /** Deterministic offline extractive summarizer/classifier (always works API 26+). */
        fun extractiveSummarize(request: AiSummaryRequest): String {
            val cleaned = request.contextLines.map { it.trim() }.filter { it.isNotEmpty() }
            if (cleaned.isEmpty()) return request.prompt.trim().take(120)
            if (cleaned.size == 1) return cleaned.first().take(140)
            val promptTokens = tokenize(request.prompt)
            val ranked = cleaned.withIndex().sortedByDescending { (idx, line) ->
                val lineTokens = tokenize(line)
                val overlap = lineTokens.count { it in promptTokens }
                val urgencyBoost = if (URGENCY_KEYWORDS.any { it in line.lowercase() }) 2 else 0
                overlap * 3 + urgencyBoost - idx
            }
            return ranked.take(2).map { it.value }.joinToString(" • ").take(160)
        }

        /** Simple keyword classifier returning a stable category tag without network access. */
        fun classifyOffline(text: String): String {
            val lower = text.lowercase()
            return when {
                URGENCY_KEYWORDS.any { it in lower } -> "alert"
                TRANSIT_KEYWORDS.any { it in lower } -> "transit"
                HOME_KEYWORDS.any { it in lower } -> "smarthome"
                WEATHER_KEYWORDS.any { it in lower } -> "weather"
                MEDIA_KEYWORDS.any { it in lower } -> "media"
                else -> "general"
            }
        }

        private fun formatPrompt(request: AiSummaryRequest): String = buildString {
            append(request.prompt.trim())
            if (request.contextLines.isNotEmpty()) {
                append('\n')
                request.contextLines.forEach { line ->
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty()) append("- ").append(trimmed).append('\n')
                }
            }
        }

        private fun tokenize(text: String): Set<String> =
            text.lowercase()
                .split(Regex("[^a-z0-9äöüß]+"))
                .filter { it.length >= 3 }
                .toSet()

        private fun classExists(className: String): Boolean = runCatching {
            Class.forName(className, false, PixelAiCoreRuntime::class.java.classLoader)
            true
        }.getOrDefault(false)

        private fun isAiCoreInstalled(context: Context): Boolean = runCatching {
            context.packageManager.getPackageInfo(AICORE_PACKAGE, PackageManager.GET_META_DATA)
            true
        }.getOrDefault(false)

        private val URGENCY_KEYWORDS = setOf("alert", "alarm", "critical", "error", "warning", "urgent", "fault")
        private val TRANSIT_KEYWORDS = setOf("train", "bus", "delay", "ice", "station", "track", "gleis", "bahn")
        private val HOME_KEYWORDS = setOf("light", "door", "lock", "climate", "sensor", "heater", "washer", "dryer")
        private val WEATHER_KEYWORDS = setOf("rain", "storm", "wind", "snow", "temp", "uv", "forecast")
        private val MEDIA_KEYWORDS = setOf("playing", "track", "album", "movie", "episode", "spotify", "jellyfin")
    }
}
