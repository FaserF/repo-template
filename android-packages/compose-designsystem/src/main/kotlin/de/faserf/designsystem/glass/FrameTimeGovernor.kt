package de.faserf.designsystem.glass

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import de.faserf.designsystem.tokens.FaserfGlassTokens
import java.util.Arrays
import kotlin.math.ceil

/** Process/screen-scoped hardware glass tier used to gate blurs, glows, and skeleton shimmer. */
val LocalFaserfGlassTier = staticCompositionLocalOf { FaserfGlassTier.TV_TONAL_GLASS }

/** Live Power Saver mode observer backed by `ACTION_POWER_SAVE_MODE_CHANGED`. */
@Composable
fun rememberIsPowerSaveMode(context: Context = LocalContext.current): Boolean {
    val powerManager = remember(context) {
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    var isPowerSave by remember(powerManager) {
        mutableStateOf(powerManager?.isPowerSaveMode == true)
    }
    DisposableEffect(context, powerManager) {
        if (powerManager == null) return@DisposableEffect onDispose {}
        isPowerSave = powerManager.isPowerSaveMode
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) {
                    isPowerSave = powerManager.isPowerSaveMode
                }
            }
        }
        val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        runCatching { context.applicationContext.registerReceiver(receiver, filter) }
        onDispose {
            runCatching { context.applicationContext.unregisterReceiver(receiver) }
        }
    }
    return isPowerSave
}

/** Tracks whether the current [LocalLifecycleOwner] is at least in [minState]. */
@Composable
fun rememberIsLifecycleAtLeast(minState: Lifecycle.State = Lifecycle.State.RESUMED): Boolean {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var active by remember(lifecycle, minState) {
        mutableStateOf(lifecycle.currentState.isAtLeast(minState))
    }
    DisposableEffect(lifecycle, minState) {
        val observer = LifecycleEventObserver { _, _ ->
            active = lifecycle.currentState.isAtLeast(minState)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return active
}

@Composable
fun rememberAdaptiveGlassTier(
    context: Context = LocalContext.current,
    oledMode: Boolean = false,
    reduceMotion: Boolean = false,
): FaserfGlassTier {
    val powerSave = rememberIsPowerSaveMode(context)
    return remember(context, oledMode, reduceMotion, powerSave) {
        if (powerSave) {
            FaserfGlassTier.OLED_ZERO_BLUR
        } else {
            FaserfGlassTier.detect(context, oledMode = oledMode, reduceMotion = reduceMotion)
        }
    }
}

/**
 * Hooks `Window.OnFrameMetricsAvailableListener` to feed live frame durations into [governor]
 * and emit tier step-downs via [onTierChanged]. Detaches automatically on `ON_PAUSE`,
 * convergence (`governor.isConverged`), or disposal; re-attaches on `ON_RESUME` or [resampleKey].
 */
@Composable
fun AttachFrameTimeGovernor(
    governor: FrameTimeGovernor,
    window: Window? = null,
    resampleKey: Any? = Unit,
    onTierChanged: (FaserfGlassTier) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latestCallback = rememberUpdatedState(onTierChanged)
    val resolvedWindow = remember(window, context) { window ?: context.findActivity()?.window }

    DisposableEffect(resolvedWindow, governor, lifecycle, resampleKey) {
        if (resolvedWindow == null) return@DisposableEffect onDispose {}
        val handler = Handler(Looper.getMainLooper())
        var attached = false

        lateinit var listener: Window.OnFrameMetricsAvailableListener
        fun detach() {
            if (!attached) return
            attached = false
            runCatching { resolvedWindow.removeOnFrameMetricsAvailableListener(listener) }
        }
        fun attach() {
            if (attached || governor.isConverged) return
            attached = true
            runCatching { resolvedWindow.addOnFrameMetricsAvailableListener(listener, handler) }
                .onFailure { attached = false }
        }

        listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            val totalNs = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            if (totalNs > 0L) {
                val prev = governor.currentTier
                val next = governor.recordFrameMs(totalNs / 1_000_000f)
                if (next != prev) latestCallback.value(next)
                if (governor.isConverged) detach()
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> attach()
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> detach()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) attach()

        onDispose {
            lifecycle.removeObserver(observer)
            detach()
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
 * Zero-allocation rolling p95 frame-time governor using fixed [FloatArray] ring/scratch buffers.
 * Downgrades [FaserfGlassTier] when p95 exceeds [FaserfGlassTokens.FrameGovernorThresholdMs]
 * and marks [isConverged] once settled at the lowest tier or after [convergeAfterWindows] healthy windows.
 */
class FrameTimeGovernor(
    private val windowSize: Int = 60,
    private val thresholdMs: Float = FaserfGlassTokens.FrameGovernorThresholdMs,
    private val initialTier: FaserfGlassTier = FaserfGlassTier.FROST_BLUR,
    private val convergeAfterWindows: Int = 3,
) {
    private val safeWindow = windowSize.coerceAtLeast(4)
    private val ring = FloatArray(safeWindow)
    private val scratch = FloatArray(safeWindow)
    private var head = 0
    private var count = 0
    private var healthyWindows = 0

    var currentTier: FaserfGlassTier = initialTier
        private set

    var isConverged: Boolean = initialTier == FaserfGlassTier.OLED_ZERO_BLUR
        private set

    fun recordFrameMs(deltaMs: Float): FaserfGlassTier {
        if (deltaMs <= 0f || deltaMs.isNaN() || isConverged) return currentTier
        ring[head] = deltaMs
        head = (head + 1) % safeWindow
        if (count < safeWindow) count++
        if (count >= safeWindow / 2) {
            if (p95Ms() > thresholdMs) {
                currentTier = currentTier.stepDown()
                healthyWindows = 0
                clearBuffer()
                if (currentTier == FaserfGlassTier.OLED_ZERO_BLUR) isConverged = true
            } else if (count == safeWindow) {
                healthyWindows++
                clearBuffer()
                if (healthyWindows >= convergeAfterWindows.coerceAtLeast(1)) {
                    isConverged = true
                }
            }
        }
        return currentTier
    }

    fun p95Ms(): Float {
        if (count == 0) return 0f
        System.arraycopy(ring, 0, scratch, 0, count)
        Arrays.sort(scratch, 0, count)
        val idx = (ceil(count * 0.95).toInt() - 1).coerceIn(0, count - 1)
        return scratch[idx]
    }

    fun requestResample() {
        clearBuffer()
        healthyWindows = 0
        isConverged = currentTier == FaserfGlassTier.OLED_ZERO_BLUR
    }

    fun reset(tier: FaserfGlassTier = initialTier) {
        clearBuffer()
        healthyWindows = 0
        currentTier = tier
        isConverged = tier == FaserfGlassTier.OLED_ZERO_BLUR
    }

    private fun clearBuffer() {
        head = 0
        count = 0
    }
}
