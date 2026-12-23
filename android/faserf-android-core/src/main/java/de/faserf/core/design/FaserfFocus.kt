package de.faserf.core.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Unified TV D-Pad + touch focus modifier: animated scale, accent hairline ring,
 * subtle elevation glow, and automatic bring-into-view scrolling.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.faserfFocus(
    shape: Shape = RoundedCornerShape(FaserfGlass.RadiusMd),
    accent: Color = FaserfEcoAccents.App.accentTextDark,
    focusedScale: Float = FaserfFocusTokens.Scale,
    onFocusChange: ((Boolean) -> Unit)? = null,
): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val scale by animateFloatAsState(
        targetValue = if (focused) focusedScale else 1f,
        animationSpec = FaserfMotion.snappy(),
        label = "faserf_focus_scale",
    )
    val ringAlpha by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = FaserfMotion.fastTween(),
        label = "faserf_focus_ring",
    )

    this
        .bringIntoViewRequester(requester)
        .onFocusChanged { state ->
            val now = state.isFocused || state.hasFocus
            if (now != focused) {
                focused = now
                onFocusChange?.invoke(now)
                if (now) {
                    scope.launch { requester.bringIntoView() }
                }
            }
        }
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            shadowElevation = if (focused) 12f else 0f
            this.shape = shape
            clip = false
        }
        .border(
            width = FaserfFocusTokens.RingWidthDp.dp,
            color = accent.copy(alpha = ringAlpha),
            shape = shape,
        )
}

/**
 * Centers focused cards inside TV LazyRows / LazyColumns (Google TV / Projectivy feel).
 */
@OptIn(ExperimentalFoundationApi::class)
fun centeredBringIntoViewSpec(anchorFraction: Float = 0.35f): BringIntoViewSpec =
    object : BringIntoViewSpec {
        override fun calculateScrollDistance(
            offset: Float,
            size: Float,
            containerSize: Float,
        ): Float {
            val targetOffset = containerSize * anchorFraction - size / 2f
            return offset - targetOffset
        }
    }
