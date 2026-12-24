package de.faserf.designsystem.glass

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import de.faserf.designsystem.tokens.FaserfGlassTokens
import kotlin.math.ceil

/** Process/screen-scoped hardware glass tier used to gate blurs, glows, and skeleton shimmer. */
val LocalFaserfGlassTier = staticCompositionLocalOf { FaserfGlassTier.TV_TONAL_GLASS }

@Composable
fun rememberAdaptiveGlassTier(
    context: Context = LocalContext.current,
    oledMode: Boolean = false,
    reduceMotion: Boolean = false,
): FaserfGlassTier = remember(context, oledMode, reduceMotion) {
    FaserfGlassTier.detect(context, oledMode = oledMode, reduceMotion = reduceMotion)
}

/**
 * Hooks `Window.OnFrameMetricsAvailableListener` to feed live frame durations into [governor]
 * and emit tier step-downs via [onTierChanged]. Detaches automatically on disposal.
 */
@Composable
fun AttachFrameTimeGovernor(
    governor: FrameTimeGovernor,
    window: Window? = null,
    onTierChanged: (FaserfGlassTier) -> Unit = {},
) {
    val context = LocalContext.current
    val latestCallback = rememberUpdatedState(onTierChanged)
    val resolvedWindow = remember(window, context) { window ?: context.findActivity()?.window }

    DisposableEffect(resolvedWindow, governor) {
        if (resolvedWindow == null) return@DisposableEffect onDispose {}
        val handler = Handler(Looper.getMainLooper())
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            val totalNs = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            if (totalNs > 0L) {
                val prev = governor.currentTier
                val next = governor.recordFrameMs(totalNs / 1_000_000f)
                if (next != prev) latestCallback.value(next)
            }
        }
        runCatching { resolvedWindow.addOnFrameMetricsAvailableListener(listener, handler) }
        onDispose {
            runCatching { resolvedWindow.removeOnFrameMetricsAvailableListener(listener) }
        }
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

/**
 * Rolling p95 frame-time governor that downgrades [FaserfGlassTier] when frame deltas
 * exceed [FaserfGlassTokens.FrameGovernorThresholdMs] (18 ms).
 */
class FrameTimeGovernor(
    private val windowSize: Int = 60,
    private val thresholdMs: Float = FaserfGlassTokens.FrameGovernorThresholdMs,
    private val initialTier: FaserfGlassTier = FaserfGlassTier.FROST_BLUR,
) {
    private val samples = ArrayDeque<Float>(windowSize)
    var currentTier: FaserfGlassTier = initialTier
        private set

    fun recordFrameMs(deltaMs: Float): FaserfGlassTier {
        if (deltaMs <= 0f || deltaMs.isNaN()) return currentTier
        if (samples.size >= windowSize) samples.removeFirst()
        samples.addLast(deltaMs)
        if (samples.size >= windowSize / 2 && p95Ms() > thresholdMs) {
            currentTier = currentTier.stepDown()
            samples.clear()
        }
        return currentTier
    }

    fun p95Ms(): Float {
        if (samples.isEmpty()) return 0f
        val sorted = samples.sorted()
        val idx = (ceil(sorted.size * 0.95).toInt() - 1).coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    fun reset(tier: FaserfGlassTier = initialTier) {
        samples.clear()
        currentTier = tier
    }
}
