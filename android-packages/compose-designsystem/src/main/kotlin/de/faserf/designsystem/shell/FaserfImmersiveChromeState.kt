// SPDX-License-Identifier: MIT
package de.faserf.designsystem.shell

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
import kotlin.math.abs

/** Action orb rendered beside the floating pill bar (e.g. Search, Compose, Add). */
@Immutable
data class FaserfPillActionOrb(
    val icon: ImageVector,
    val contentDescription: String,
    val onClick: () -> Unit,
    val selected: Boolean = false,
    val badgeCount: Int = 0,
)

/** Pure scroll-minimize policy helper (also unit-tested directly). */
object FloatingPillMinimizePolicy {
    const val HIDE_THRESHOLD_PX = 36f
    const val SHOW_THRESHOLD_PX = -18f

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

    fun indexForDragX(dragX: Float, totalWidth: Float, itemCount: Int): Int {
        if (itemCount <= 0 || totalWidth <= 0f) return 0
        return ((dragX / totalWidth) * itemCount).toInt().coerceIn(0, itemCount - 1)
    }

    fun lensStretchX(dragVelocityFraction: Float): Float =
        1f + (abs(dragVelocityFraction).coerceIn(0f, 1f) * 0.10f)
}

/** Reactive chrome controller driving floating pill auto-minimize on vertical scroll. */
@Stable
class FaserfImmersiveChromeState(initialMinimized: Boolean = false) {
    var minimized by mutableStateOf(initialMinimized)
        private set
    private var accumulatedDeltaY = 0f

    val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            val dy = -available.y
            if (dy == 0f) return Offset.Zero
            if ((dy > 0f && accumulatedDeltaY < 0f) || (dy < 0f && accumulatedDeltaY > 0f)) {
                accumulatedDeltaY = 0f
            }
            accumulatedDeltaY += dy
            val next = FloatingPillMinimizePolicy.nextMinimized(minimized, accumulatedDeltaY)
            if (next != minimized) {
                minimized = next
                accumulatedDeltaY = 0f
            }
            return Offset.Zero
        }
    }

    fun reveal() {
        accumulatedDeltaY = 0f
        minimized = false
    }

    fun minimize() {
        accumulatedDeltaY = 0f
        minimized = true
    }

    fun onVerticalScrollIndex(index: Int, offsetPx: Int) {
        if (index == 0 && offsetPx <= 24) reveal()
    }
}

val LocalFaserfImmersiveChrome = compositionLocalOf<FaserfImmersiveChromeState?> { null }

@Composable
fun rememberFaserfImmersiveChromeState(): FaserfImmersiveChromeState =
    remember { FaserfImmersiveChromeState() }
