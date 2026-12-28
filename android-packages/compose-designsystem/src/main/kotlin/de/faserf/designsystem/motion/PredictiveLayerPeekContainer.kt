// SPDX-License-Identifier: MIT
package de.faserf.designsystem.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 120Hz Pixel-Launcher-grade Swipe-to-Home return spring controller.
 * Coordinates wallpaper zoom-out (`1.06f -> 1.0f`) and workspace icon scale/alpha wave
 * whenever `onNewIntent(ACTION_MAIN + CATEGORY_HOME)` or a Home gesture returns to page 0.
 */
@Stable
class PixelHomeReturnController(
    private val scope: CoroutineScope,
) {
    private val progressAnim = Animatable(1f)

    /** `0f` = fully expanded/returning, `1f` = settled cleanly on Home workspace. */
    val settleProgress: Float get() = progressAnim.value

    val wallpaperScale: Float get() = 1.0f + (1f - settleProgress).coerceIn(0f, 1f) * 0.06f
    val workspaceScale: Float get() = 0.945f + settleProgress.coerceIn(0f, 1f) * 0.055f
    val workspaceAlpha: Float get() = 0.72f + settleProgress.coerceIn(0f, 1f) * 0.28f

    fun triggerReturnBurst(reducedMotion: Boolean = false) {
        scope.launch {
            if (reducedMotion) {
                progressAnim.snapTo(1f)
                return@launch
            }
            progressAnim.snapTo(0.18f)
            progressAnim.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.84f,
                    stiffness = 420f,
                    visibilityThreshold = 0.001f,
                ),
            )
        }
    }
}

@Composable
fun rememberPixelHomeReturnController(scope: CoroutineScope): PixelHomeReturnController =
    remember(scope) { PixelHomeReturnController(scope) }

/**
 * Android 17 true multi-layer predictive back/home peek container.
 * Renders [underneathContent] LIVE behind [foregroundContent] during swipe progress,
 * scaling & un-dimming the next layer in real time while rounding & shifting the active layer.
 */
@Composable
fun PredictiveLayerPeekContainer(
    progress: Float,
    swipeEdge: Int,
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = false,
    underneathContent: (@Composable () -> Unit)? = null,
    foregroundContent: @Composable () -> Unit,
) {
    val p = progress.coerceIn(0f, 1f)
    val peeking = p > 0.005f
    val edgeDir = if (swipeEdge == 1) -1f else 1f

    Box(modifier = modifier.fillMaxSize()) {
        if (underneathContent != null && peeking) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (!reducedMotion) {
                            val s = 0.94f + 0.06f * p
                            scaleX = s
                            scaleY = s
                            alpha = 0.78f + 0.22f * p
                        }
                    },
            ) {
                underneathContent()
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = (0.34f * (1f - p)).coerceIn(0f, 0.34f))),
                )
            }
        }

        val cornerRadius = if (!reducedMotion && peeking) (28f * p).dp else 0.dp
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (peeking) {
                        if (reducedMotion) {
                            alpha = (1f - p * 0.25f).coerceIn(0.75f, 1f)
                        } else {
                            val fgScale = 1f - (0.11f * p)
                            scaleX = fgScale
                            scaleY = fgScale
                            translationX = edgeDir * p * 26.dp.toPx()
                            shadowElevation = 18.dp.toPx() * p
                            shape = RoundedCornerShape(cornerRadius)
                            clip = true
                        }
                    }
                }
                .then(if (peeking && !reducedMotion) Modifier.clip(RoundedCornerShape(cornerRadius)) else Modifier),
        ) {
            foregroundContent()
        }
    }
}
