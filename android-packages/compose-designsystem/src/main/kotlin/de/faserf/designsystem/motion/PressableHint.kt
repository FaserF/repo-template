package de.faserf.designsystem.motion

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import de.faserf.designsystem.tokens.FaserfMotionTokens
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Triggers [onPrefetch] once a pointer rests inside touchSlop for 80 ms before click release.
 */
fun Modifier.pressHint(onPrefetch: () -> Unit): Modifier = pointerInput(onPrefetch) {
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var fired = false
        coroutineScope {
            val job = launch {
                delay(FaserfMotionTokens.PressHintMs)
                fired = true
                onPrefetch()
            }
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed || (change.position - down.position).getDistance() > slop) {
                    if (!fired) job.cancel()
                    break
                }
            }
            job.cancel()
        }
    }
}

/**
 * Signature Wave 6A glyph swap (`0.6f -> 1f`, `damping = 0.55f`, `120ms` alpha crossfade).
 */
@Composable
fun <T> GlyphSwap(
    targetState: T,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    AnimatedContent(
        targetState = targetState,
        modifier = modifier,
        transitionSpec = {
            (fadeIn(tween(120)) + scaleIn(initialScale = 0.6f, animationSpec = spring(dampingRatio = 0.55f, stiffness = 420f)))
                .togetherWith(fadeOut(tween(120)) + scaleOut(targetScale = 0.6f, animationSpec = tween(120)))
        },
        label = "faserf_glyph_swap",
    ) { state ->
        content(state)
    }
}

/**
 * Scales artwork down to `0.86f` when paused via the generated `pauseShrink` spring.
 */
@Composable
fun Modifier.pauseShrink(isPlaying: Boolean): Modifier {
    val scale by animateFloatAsState(
        targetValue = if (isPlaying) 1f else FaserfMotionTokens.PauseShrinkTarget,
        animationSpec = FaserfMotion.pauseShrink(),
        label = "faserf_pause_shrink",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
