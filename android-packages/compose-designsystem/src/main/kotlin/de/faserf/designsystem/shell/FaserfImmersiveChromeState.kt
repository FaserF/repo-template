// SPDX-License-Identifier: MIT
package de.faserf.designsystem.shell

import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.abs

/** Two-stage iOS 26-style scroll-reactive bottom bar display stage. */
enum class FaserfBottomBarStage { EXPANDED, COMPACT, HIDDEN }

/** Action orb rendered beside the floating pill bar (e.g. Search, Compose, Add). */
@Immutable
data class FaserfPillActionOrb(
    val icon: ImageVector,
    val contentDescription: String,
    val onClick: () -> Unit,
    val selected: Boolean = false,
    val badgeCount: Int = 0,
)

/** Returns true when system animator duration scale is disabled (reduced motion). */
fun isFaserfReducedMotionEnabled(context: Context): Boolean = runCatching {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}.getOrDefault(false)

/** Pure scroll-minimize policy helper (also unit-tested directly). */
object FloatingPillMinimizePolicy {
    const val HIDE_THRESHOLD_PX = 36f
    const val SHOW_THRESHOLD_PX = -18f

    const val COMPACT_THRESHOLD_DP = 36f
    const val FULL_HIDE_THRESHOLD_DP = 140f
    const val REVEAL_THRESHOLD_DP = 18f
    const val BOTTOM_OVERSCROLL_REVEAL_DP = 12f

    fun nextMinimized(
        currentMinimized: Boolean,
        accumulatedDeltaY: Float,
        forceVisible: Boolean = false,
    ): Boolean = when {
        forceVisible -> false
        accumulatedDeltaY > HIDE_THRESHOLD_PX -> true
        accumulatedDeltaY < SHOW_THRESHOLD_PX -> false
        else -> currentMinimized
    }

    fun nextStage(
        current: FaserfBottomBarStage,
        accumulatedDownPx: Float,
        accumulatedUpPx: Float,
        forceExpanded: Boolean = false,
        compactThresholdPx: Float = COMPACT_THRESHOLD_DP,
        hideThresholdPx: Float = FULL_HIDE_THRESHOLD_DP,
        showThresholdPx: Float = REVEAL_THRESHOLD_DP,
    ): FaserfBottomBarStage = when {
        forceExpanded || accumulatedUpPx >= showThresholdPx -> FaserfBottomBarStage.EXPANDED
        accumulatedDownPx >= hideThresholdPx -> FaserfBottomBarStage.HIDDEN
        accumulatedDownPx >= compactThresholdPx && current == FaserfBottomBarStage.EXPANDED ->
            FaserfBottomBarStage.COMPACT
        else -> current
    }

    fun indexForDragX(dragX: Float, totalWidth: Float, itemCount: Int): Int {
        if (itemCount <= 0 || totalWidth <= 0f) return 0
        return ((dragX / totalWidth) * itemCount).toInt().coerceIn(0, itemCount - 1)
    }

    fun lensStretchX(dragVelocityFraction: Float): Float =
        1f + (abs(dragVelocityFraction).coerceIn(0f, 1f) * 0.10f)
}

/** Reactive chrome controller driving two-stage floating pill auto-minimize & fade on vertical scroll. */
@Stable
class FaserfImmersiveChromeState(
    initialStage: FaserfBottomBarStage = FaserfBottomBarStage.EXPANDED,
    initialEnabled: Boolean = true,
) {
    constructor(initialMinimized: Boolean) : this(
        initialStage = if (initialMinimized) FaserfBottomBarStage.COMPACT else FaserfBottomBarStage.EXPANDED,
    )

    private var _enabled = initialEnabled
    var enabled: Boolean
        get() = _enabled
        set(value) {
            if (_enabled != value) {
                _enabled = value
                if (!value) reveal()
            }
        }

    var stage by mutableStateOf(if (initialEnabled) initialStage else FaserfBottomBarStage.EXPANDED)
        private set

    val minimized: Boolean get() = stage != FaserfBottomBarStage.EXPANDED
    val isCompact: Boolean get() = stage == FaserfBottomBarStage.COMPACT
    val isHidden: Boolean get() = stage == FaserfBottomBarStage.HIDDEN

    private var accumulatedDownPx = 0f
    private var accumulatedUpPx = 0f
    private var compactThresholdPx = FloatingPillMinimizePolicy.COMPACT_THRESHOLD_DP
    private var hideThresholdPx = FloatingPillMinimizePolicy.FULL_HIDE_THRESHOLD_DP
    private var showThresholdPx = FloatingPillMinimizePolicy.REVEAL_THRESHOLD_DP
    private var bottomOverscrollRevealPx = FloatingPillMinimizePolicy.BOTTOM_OVERSCROLL_REVEAL_DP

    fun updateDensity(density: Float) {
        val scale = density.coerceAtLeast(0.5f)
        compactThresholdPx = FloatingPillMinimizePolicy.COMPACT_THRESHOLD_DP * scale
        hideThresholdPx = FloatingPillMinimizePolicy.FULL_HIDE_THRESHOLD_DP * scale
        showThresholdPx = FloatingPillMinimizePolicy.REVEAL_THRESHOLD_DP * scale
        bottomOverscrollRevealPx = FloatingPillMinimizePolicy.BOTTOM_OVERSCROLL_REVEAL_DP * scale
    }

    val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource,
        ): Offset {
            if (!_enabled) return Offset.Zero
            if (abs(consumed.x) > abs(consumed.y) && abs(available.x) > abs(available.y)) {
                return Offset.Zero
            }
            if (consumed.y == 0f && available.y > 4f) {
                reveal()
                return Offset.Zero
            }
            if (consumed.y == 0f && -available.y >= bottomOverscrollRevealPx) {
                reveal()
                return Offset.Zero
            }
            val consumedDown = -consumed.y
            if (consumedDown > 0f) {
                accumulatedUpPx = 0f
                accumulatedDownPx += consumedDown
                stage = FloatingPillMinimizePolicy.nextStage(
                    current = stage,
                    accumulatedDownPx = accumulatedDownPx,
                    accumulatedUpPx = 0f,
                    forceExpanded = false,
                    compactThresholdPx = compactThresholdPx,
                    hideThresholdPx = hideThresholdPx,
                    showThresholdPx = showThresholdPx,
                )
            } else if (consumedDown < 0f) {
                accumulatedDownPx = 0f
                accumulatedUpPx += -consumedDown
                if (accumulatedUpPx >= showThresholdPx) {
                    reveal()
                }
            }
            return Offset.Zero
        }
    }

    fun reveal() {
        accumulatedDownPx = 0f
        accumulatedUpPx = 0f
        stage = FaserfBottomBarStage.EXPANDED
    }

    fun compact() {
        if (!_enabled) return
        accumulatedUpPx = 0f
        stage = FaserfBottomBarStage.COMPACT
    }

    fun hide() {
        if (!_enabled) return
        accumulatedUpPx = 0f
        stage = FaserfBottomBarStage.HIDDEN
    }

    fun minimize() = compact()

    fun onVerticalScrollIndex(index: Int, offsetPx: Int) {
        if (index == 0 && offsetPx <= 24) reveal()
    }
}

val LocalFaserfImmersiveChrome = compositionLocalOf<FaserfImmersiveChromeState?> { null }

/** Global user setting toggle controlling automatic scroll-reactive bottom bar fading. */
val LocalFaserfAutoHideBottomBarEnabled = compositionLocalOf { true }

@Composable
fun rememberFaserfImmersiveChromeState(enabled: Boolean = true): FaserfImmersiveChromeState {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val globalEnabled = LocalFaserfAutoHideBottomBarEnabled.current
    val touchExploration = remember(context) {
        runCatching {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            am?.isTouchExplorationEnabled == true
        }.getOrDefault(false)
    }
    val effectiveEnabled = enabled && globalEnabled && !touchExploration
    val state = remember { FaserfImmersiveChromeState(initialEnabled = effectiveEnabled) }
    state.enabled = effectiveEnabled
    state.updateDensity(density)
    return state
}
