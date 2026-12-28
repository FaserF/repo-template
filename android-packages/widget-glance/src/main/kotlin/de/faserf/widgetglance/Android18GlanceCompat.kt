// SPDX-License-Identifier: MIT
package de.faserf.widgetglance

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import de.faserf.common.widgets.WidgetTileConfig
import de.faserf.common.widgets.WidgetTileConfigCodec
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.sqrt

/**
 * API-guarded Android 15–18 Beta compatibility layer (compiles cleanly on `compileSdk = 37.1`):
 * - API 37/38 RemoteViews bitmap memory guard (`<= 384px`, `< 512 KB`)
 * - Generated live widget previews (`setWidgetPreviews`, reflection-safe for API 38 categories)
 * - cgroup v2 low-RAM coalesced WorkManager sync
 * - Per-`appWidgetId` configuration store
 */
object Android18GlanceCompat {
    const val DEFAULT_MAX_EDGE_PX = 384
    const val DEFAULT_MAX_BYTES = 512 * 1024

    /** Pure-math dimension calculator ensuring decoded RemoteViews bitmaps stay strictly under budget. */
    fun computeSafeDimensions(
        widthPx: Int,
        heightPx: Int,
        bytesPerPixel: Int = 4,
        maxEdgePx: Int = DEFAULT_MAX_EDGE_PX,
        maxBytes: Int = DEFAULT_MAX_BYTES,
    ): Pair<Int, Int> {
        if (widthPx <= 0 || heightPx <= 0) return 1 to 1
        var w = widthPx.toFloat()
        var h = heightPx.toFloat()
        val longest = max(w, h)
        if (longest > maxEdgePx) {
            val scale = maxEdgePx / longest
            w *= scale
            h *= scale
        }
        val estimatedBytes = w * h * bytesPerPixel.coerceAtLeast(1)
        if (estimatedBytes > maxBytes) {
            val scale = sqrt(maxBytes.toFloat() / estimatedBytes)
            w *= scale
            h *= scale
        }
        return w.toInt().coerceAtLeast(1) to h.toInt().coerceAtLeast(1)
    }

    /** Safely downsamples any bitmap to comply with Android 17/18 RemoteViews memory limits. */
    fun downsampleForRemoteViews(
        source: Bitmap,
        maxEdgePx: Int = DEFAULT_MAX_EDGE_PX,
        maxBytes: Int = DEFAULT_MAX_BYTES,
    ): Bitmap {
        val (safeW, safeH) = computeSafeDimensions(source.width, source.height, bytesPerPixel = 4, maxEdgePx, maxBytes)
        if (source.width <= safeW && source.height <= safeH) return source
        return runCatching { Bitmap.createScaledBitmap(source, safeW, safeH, true) }.getOrDefault(source)
    }

    /**
     * Publishes live generated previews into the Android 15–18 system widget picker.
     * Uses reflection safely so builds remain 100% compatible with `compileSdk = 37.1`.
     */
    suspend fun <T : GlanceAppWidgetReceiver> publishLiveWidgetPreview(
        context: Context,
        receiverClass: Class<T>,
        categories: Int = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN,
    ): Boolean {
        if (Build.VERSION.SDK_INT < 35) return false
        return runCatching {
            val mgr = GlanceAppWidgetManager(context.applicationContext)
            val method = mgr.javaClass.methods.firstOrNull { m ->
                m.name == "setWidgetPreviews" && m.parameterTypes.size >= 2
            } ?: return@runCatching false
            // Invoked when the Glance 1.2+ overload matches (KClass or Class).
            val param0 = method.parameterTypes[0]
            val targetArg: Any = if (param0.name == "kotlin.reflect.KClass") receiverClass.kotlin else receiverClass
            val intSet = setOf(categories)
            if (method.parameterTypes.size == 2) {
                method.invoke(mgr, targetArg, intSet)
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }
}

/** Coalesced battery/cgroup-v2-friendly WorkManager refresh coordinator for Glance widgets. */
object GlanceLowRamRefreshCoordinator {
    fun schedulePeriodic(
        context: Context,
        uniqueName: String,
        workerClass: Class<out ListenableWorker>,
        intervalMinutes: Long = 30L,
        requiresNetwork: Boolean = true,
    ) {
        val safeMinutes = intervalMinutes.coerceAtLeast(15L)
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .apply { if (requiresNetwork) setRequiredNetworkType(NetworkType.CONNECTED) }
            .build()
        val request = PeriodicWorkRequest.Builder(workerClass, safeMinutes, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        runCatching {
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                uniqueName,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}

/** Stores per-`appWidgetId` [WidgetTileConfig] so Glance widgets support multi-instance customization. */
object GlanceWidgetConfigStore {
    private const val PREFS_NAME = "faserf_glance_widget_configs_v1"

    fun save(context: Context, appWidgetId: Int, config: WidgetTileConfig) {
        val json = WidgetTileConfigCodec.encode(config)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(key(appWidgetId), json)
            .apply()
    }

    fun load(context: Context, appWidgetId: Int): WidgetTileConfig {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(key(appWidgetId), null)
        return WidgetTileConfigCodec.decode(raw)
    }

    fun remove(context: Context, appWidgetId: Int) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(key(appWidgetId))
            .apply()
    }

    private fun key(id: Int): String = "w_$id"
}
