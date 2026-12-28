// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import kotlinx.coroutines.withTimeoutOrNull

/**
 * On-device query intelligence powered by Tensor G5 / AICore Gemini Nano (when present)
 * with strict 120ms latency budget and graceful deterministic fallback on non-Pixel hardware.
 */
class OnDeviceQueryIntelligence(
    context: Context,
    private val runtime: PixelAiCoreRuntime = PixelAiCoreRuntime(context),
) {
    fun capabilities(): PixelAiCapabilityReport = runtime.probeCapabilities()

    /**
     * Classifies ambiguous queries into one of `HA_ASSIST`, `GOOGLE_WEB`, `GOOGLE_AI`, or `GEMINI`
     * using AICore/NPU when ready; returns `null` when unavailable or exceeding budget.
     */
    suspend fun classifyIntentHint(query: String): String? {
        val q = query.trim()
        if (q.length < 4) return null
        val cap = runtime.probeCapabilities()
        if (cap.activeTier == AiExecutionTier.ON_DEVICE_HEURISTIC) return null
        return withTimeoutOrNull(INTENT_TIMEOUT_MS) {
            val req = AiSummaryRequest(
                prompt = "Reply with exactly ONE label: HA_ASSIST (home device control/timers), GOOGLE_WEB (fresh/live/weather/news/prices), GOOGLE_AI (short lookup), or GEMINI (complex reasoning/analysis). Query: $q",
            )
            val result = runtime.generateOnDevice(req, GenAiTaskKind.PROMPT).getOrNull()?.first ?: return@withTimeoutOrNull null
            val raw = result.trim().uppercase()
            when {
                "HA_ASSIST" in raw -> "HA_ASSIST"
                "GOOGLE_WEB" in raw -> "GOOGLE_WEB"
                "GOOGLE_AI" in raw -> "GOOGLE_AI"
                "GEMINI" in raw -> "GEMINI"
                else -> null
            }
        }
    }

    /** Summarizes long search snippets or notification previews strictly on-device when possible. */
    suspend fun summarizeSnippet(title: String, body: String): String? {
        if (body.length < 60) return null
        return withTimeoutOrNull(SUMMARY_TIMEOUT_MS) {
            runtime.generateOnDevice(
                AiSummaryRequest(prompt = "Summarize concisely in 2 sentences.", contextLines = listOf(title, body)),
                GenAiTaskKind.SUMMARIZATION,
            ).getOrNull()?.first?.takeIf { it.isNotBlank() }
        }
    }

    companion object {
        private const val INTENT_TIMEOUT_MS = 120L
        private const val SUMMARY_TIMEOUT_MS = 900L

        /** Builds an offline-preferring SpeechRecognizer intent feeding HA Assist with minimal latency. */
        fun buildOfflineAssistSpeechIntent(languageTag: String = "de-DE"): Intent =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
    }
}
