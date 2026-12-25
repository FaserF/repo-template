package de.faserf.designsystem.dpad

import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.designsystem.tokens.LocalFaserfIsOled
import kotlinx.coroutines.launch

/**
 * Returns `true` when Android's global `ANIMATOR_DURATION_SCALE` is `0f` (reduced motion enabled).
 */
@Composable
fun rememberIsReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
}

/**
 * Unified TV D-Pad + touch focus modifier with:
 * - [BringIntoViewRequester] auto-scrolling on focus
 * - OLED awareness (`OLED_ZERO_BLUR` / [LocalFaserfIsOled])
 * - Shape-matched border and optional non-OLED glow halo
 * - Android `ANIMATOR_DURATION_SCALE == 0` reduced-motion guard
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.faserfFocus(
    shape: Shape = RoundedCornerShape(14.dp),
    accent: Color = FaserfTvTokens.FocusFill,
    borderWidth: Dp = FaserfTvTokens.FocusBorderDp.dp,
    focusedScale: Float = FaserfTvTokens.FocusScale,
    focused: Boolean? = null,
    glassTier: FaserfGlassTier? = null,
    onFocusChange: ((Boolean) -> Unit)? = null,
): Modifier = composed {
    var selfFocused by remember { mutableStateOf(false) }
    val isFocused = focused ?: selfFocused
    val tier = glassTier ?: LocalFaserfGlassTier.current
    val isOled = tier == FaserfGlassTier.OLED_ZERO_BLUR || LocalFaserfIsOled.current
    val reducedMotion = rememberIsReducedMotion()
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()

    val scale by animateFloatAsState(
        targetValue = if (isFocused && !reducedMotion) focusedScale else 1f,
        animationSpec = when {
            reducedMotion -> snap()
            isOled -> FaserfMotion.fastTween()
            else -> FaserfMotion.spatialSnappy()
        },
        label = "tv_focus_scale",
    )
    val ringAlpha by animateFloatAsState(
        targetValue = if (isFocused) 1f else 0f,
        animationSpec = if (reducedMotion) snap() else FaserfMotion.fastTween(),
        label = "tv_focus_ring",
    )

    this
        .bringIntoViewRequester(requester)
        .onFocusChanged { state ->
            val now = state.isFocused || state.hasFocus
            if (now != selfFocused) {
                selfFocused = now
                onFocusChange?.invoke(now)
                if (now) scope.launch { requester.bringIntoView() }
            }
        }
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            shadowElevation = if (isFocused && !isOled && !reducedMotion) 14f else 0f
            this.shape = shape
            clip = false
        }
        .drawBehind {
            if (ringAlpha > 0.01f && !isOled) {
                val outline = shape.createOutline(size, layoutDirection, this)
                drawOutline(
                    outline = outline,
                    brush = Brush.verticalGradient(
                        listOf(
                            accent.copy(alpha = FaserfTvTokens.FocusGlowAlpha * ringAlpha),
                            accent.copy(alpha = 0.08f * ringAlpha),
                        ),
                    ),
                    style = Stroke(width = borderWidth.toPx() * 2.2f),
                )
            }
        }
        .border(width = borderWidth, color = accent.copy(alpha = ringAlpha), shape = shape)
}

/** Routes DPAD_DOWN from a top tab directly into [contentEntryRequester] (zero 1.dp targets). */
fun Modifier.explicitTabDownEntry(contentEntryRequester: FocusRequester): Modifier =
    onPreviewKeyEvent { ev ->
        if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionDown) {
            runCatching { contentEntryRequester.requestFocus() }.isSuccess
        } else {
            false
        }
    }

/** Centers focused cards inside TV LazyRows / LazyColumns. */
@OptIn(ExperimentalFoundationApi::class)
fun centeredBringIntoViewSpec(anchorFraction: Float = 0.35f): BringIntoViewSpec =
    object : BringIntoViewSpec {
        override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
            val targetOffset = containerSize * anchorFraction - size / 2f
            return offset - targetOffset
        }
    }

/**
 * Provides TV 35% pivot scrolling for descendant `LazyRow`, `LazyColumn`, and `LazyVerticalGrid`
 * containers via [LocalBringIntoViewSpec].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProvideFaserfTvPivotScroll(
    anchorFraction: Float = 0.35f,
    content: @Composable () -> Unit,
) {
    val bringIntoViewSpec = remember(anchorFraction) { centeredBringIntoViewSpec(anchorFraction) }
    CompositionLocalProvider(
        LocalBringIntoViewSpec provides bringIntoViewSpec,
        content = content,
    )
}
