// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import android.app.prediction.AppPredictionContext
import android.app.prediction.AppPredictionManager
import android.app.prediction.AppPredictor
import android.app.prediction.AppTarget
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import de.faserf.ecosystem.logging.FaserfLogger
import java.util.concurrent.Executors

data class PredictedApp(
    val packageName: String,
    val score: Float,
    val source: AppPredictionSource,
)

enum class AppPredictionSource {
    PIXEL_APP_PREDICTION_MANAGER,
    USAGE_STATS_FALLBACK,
    EMPTY,
}

/**
 * Wraps Android 11+ `AppPredictionManager` (Pixel Launcher AI predictions) with a graceful
 * `UsageStatsManager` + recency/frequency fallback for non-Pixel phones and Android TV.
 */
class AppPredictionBridge(private val context: Context) {
    private val app = context.applicationContext
    private var predictor: AppPredictor? = null

    fun fetchSuggestions(
        uiSurface: String = "home",
        maxCount: Int = 6,
        excludedPackages: Set<String> = emptySet(),
        onResult: (List<PredictedApp>) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && tryPixelPredictor(uiSurface, maxCount, excludedPackages, onResult)) {
            return
        }
        onResult(fallbackUsageSuggestions(maxCount, excludedPackages))
    }

    private fun tryPixelPredictor(
        uiSurface: String,
        maxCount: Int,
        excludedPackages: Set<String>,
        onResult: (List<PredictedApp>) -> Unit,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return runCatching {
            val mgr = app.getSystemService(AppPredictionManager::class.java) ?: return@runCatching false
            val ctx = AppPredictionContext.Builder(app, uiSurface)
                .setPredictedTargetCount(maxCount + excludedPackages.size)
                .setExtras(Bundle())
                .build()
            val pred = predictor ?: mgr.createAppPredictionSession(ctx).also { predictor = it }
            val executor = Executors.newSingleThreadExecutor()
            pred.registerPredictionUpdates(executor) { targets: List<AppTarget> ->
                val mapped = targets
                    .map { it.packageName }
                    .distinct()
                    .filter { it.isNotBlank() && it !in excludedPackages && it != app.packageName }
                    .take(maxCount)
                    .mapIndexed { idx, pkg ->
                        PredictedApp(
                            packageName = pkg,
                            score = 1f - (idx * 0.08f).coerceAtMost(0.8f),
                            source = AppPredictionSource.PIXEL_APP_PREDICTION_MANAGER,
                        )
                    }
                if (mapped.isNotEmpty()) {
                    onResult(mapped)
                } else {
                    onResult(fallbackUsageSuggestions(maxCount, excludedPackages))
                }
            }
            pred.requestPredictionUpdate()
            true
        }.onFailure { err ->
            FaserfLogger.d(TAG, "AppPredictionManager unavailable, using fallback: ${err.message}")
        }.getOrDefault(false)
    }

    fun fallbackUsageSuggestions(
        maxCount: Int = 6,
        excludedPackages: Set<String> = emptySet(),
    ): List<PredictedApp> = runCatching {
        val usm = app.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return@runCatching emptyList()
        val now = System.currentTimeMillis()
        val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 7L * 86_400_000L, now)
            .orEmpty()
            .filter {
                it.totalTimeInForeground > 0L &&
                    it.packageName !in excludedPackages &&
                    it.packageName != app.packageName
            }
        val grouped = stats.groupBy { it.packageName }.mapValues { (_, list) ->
            list.sumOf { it.totalTimeInForeground }
        }
        val maxTime = grouped.values.maxOrNull()?.toFloat()?.coerceAtLeast(1f) ?: 1f
        grouped.entries
            .sortedByDescending { it.value }
            .take(maxCount)
            .map { (pkg, fgTime) ->
                PredictedApp(
                    packageName = pkg,
                    score = (fgTime.toFloat() / maxTime).coerceIn(0.1f, 1f),
                    source = AppPredictionSource.USAGE_STATS_FALLBACK,
                )
            }
    }.getOrDefault(emptyList())

    fun release() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                predictor?.destroy()
            }
        }
        predictor = null
    }

    companion object {
        private const val TAG = "AppPredictionBridge"
    }
}
