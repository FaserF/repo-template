// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import de.faserf.ecosystem.logging.FaserfLogger
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.function.Consumer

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
 * Wraps Android 11+ `AppPredictionManager` (`@SystemApi`, accessed reflectively so builds stay
 * clean on the standard public Android SDK) with a `UsageStatsManager` recency/frequency fallback
 * for non-Pixel phones and Android TV.
 */
class AppPredictionBridge(private val context: Context) {
    private val app = context.applicationContext
    private var predictor: Any? = null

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
            val mgrClass = Class.forName("android.app.prediction.AppPredictionManager")
            val mgr = app.getSystemService(mgrClass) ?: return@runCatching false
            val builderClass = Class.forName("android.app.prediction.AppPredictionContext\$Builder")
            val builder = builderClass
                .getConstructor(Context::class.java, String::class.java)
                .newInstance(app, uiSurface)
            builderClass.getMethod("setPredictedTargetCount", Int::class.javaPrimitiveType)
                .invoke(builder, maxCount + excludedPackages.size)
            builderClass.getMethod("setExtras", Bundle::class.java)
                .invoke(builder, Bundle())
            val ctx = builderClass.getMethod("build").invoke(builder)

            val ctxClass = Class.forName("android.app.prediction.AppPredictionContext")
            val pred = predictor ?: mgrClass
                .getMethod("createAppPredictionSession", ctxClass)
                .invoke(mgr, ctx)
                .also { predictor = it }
                ?: return@runCatching false

            val predClass = Class.forName("android.app.prediction.AppPredictor")
            val executor = Executors.newSingleThreadExecutor()
            val callback = Consumer<List<Any>> { targets ->
                val mapped = targets.mapNotNull { target ->
                    runCatching {
                        target.javaClass.getMethod("getPackageName").invoke(target) as? String
                    }.getOrNull()
                }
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
            val callbackClass = Class.forName("android.app.prediction.AppPredictor\$Callback")
            val proxy = java.lang.reflect.Proxy.newProxyInstance(
                callbackClass.classLoader,
                arrayOf(callbackClass),
            ) { _, method, args ->
                if (method.name == "onTargetsAvailable" && args != null && args.isNotEmpty()) {
                    @Suppress("UNCHECKED_CAST")
                    callback.accept(args[0] as? List<Any> ?: emptyList())
                }
                null
            }
            predClass.getMethod("registerPredictionUpdates", Executor::class.java, callbackClass)
                .invoke(pred, executor, proxy)
            predClass.getMethod("requestPredictionUpdate").invoke(pred)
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
            predictor?.let { p ->
                p.javaClass.getMethod("destroy").invoke(p)
            }
        }
        predictor = null
    }

    companion object {
        private const val TAG = "AppPredictionBridge"
    }
}
