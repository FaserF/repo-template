package de.faserf.designsystem.dpad

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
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
import de.faserf.designsystem.motion.LocalFaserfSpatialDepthMode
import de.faserf.designsystem.motion.faserfSpatialTiltImpulse
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.designsystem.tokens.LocalFaserfIsOled
import de.faserf.tokens.FaserfSpatialTokens
import de.faserf.tokens.SpatialDepthMode
import kotlinx.coroutines.launch

/**
 * Returns `true` when Android's global `ANIMATOR_DURATION_SCALE` is `0f` (reduced motion enabled),
 * observing live changes via [ContentObserver] on the content resolver.
 */
@Composable
fun rememberIsReducedMotion(): Boolean {
    val context = LocalContext.current
    val resolver = remember(context) { context.contentResolver }
    fun readScale(): Boolean = runCatching {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

    var reduced by remember(resolver) { mutableStateOf(readScale()) }
    DisposableEffect(resolver) {
        reduced = readScale()
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = readScale()
            }
        }
        runCatching { resolver.registerContentObserver(uri, false, observer) }
        onDispose {
            runCatching { resolver.unregisterContentObserver(observer) }
        }
    }
    return reduced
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
    spatialDepthMode: SpatialDepthMode? = null,
    onFocusChange: ((Boolean) -> Unit)? = null,
): Modifier = composed {
    var selfFocused by remember { mutableStateOf(false) }
    val isFocused = focused ?: selfFocused
    val tier = glassTier ?: LocalFaserfGlassTier.current
    val isOled = tier == FaserfGlassTier.OLED_ZERO_BLUR || LocalFaserfIsOled.current
    val reducedMotion = rememberIsReducedMotion()
    val depthMode = spatialDepthMode ?: LocalFaserfSpatialDepthMode.current
    val depthIntensity = FaserfSpatialTokens.resolveEffectiveIntensity(
        mode = depthMode,
        isOled = isOled,
        reducedMotion = reducedMotion,
    )
    val depthSpec = FaserfSpatialTokens.specFor(depthMode)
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
        .faserfSpatialTiltImpulse(focused = isFocused, mode = depthMode)
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            shadowElevation = if (isFocused && depthIntensity > 0f) {
                (depthSpec.elevationDp * 1.4f * depthIntensity).dp.toPx()
            } else if (isFocused && !isOled && !reducedMotion) {
                14f
            } else {
                0f
            }
            if (isFocused && depthIntensity > 0f) {
                ambientShadowColor = Color.Black.copy(alpha = depthSpec.shadowAlphaAmbient * depthIntensity)
                spotShadowColor = Color.Black.copy(alpha = depthSpec.shadowAlphaKey * depthIntensity)
            }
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
                            Color.White.copy(alpha = (FaserfSpatialTokens.RimAlphaDark * 2.2f * depthIntensity * ringAlpha).coerceIn(0f, 0.55f))
                                .takeIf { depthIntensity > 0f }
                                ?: accent.copy(alpha = FaserfTvTokens.FocusGlowAlpha * ringAlpha),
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
fun Modifier.explicitTabDownEntry(
    contentEntryRequester: FocusRequester,
    cooldownMs: Long = DpadNavigationGuard.HEADER_DOWN_COOLDOWN_MS,
): Modifier = composed {
    val guard = remember(cooldownMs) { DpadNavigationGuard(cooldownMs = cooldownMs) }
    onPreviewKeyEvent { ev ->
        when (
            guard.evaluate(
                key = ev.key,
                isKeyDown = ev.type == KeyEventType.KeyDown,
                repeatCount = ev.nativeKeyEvent.repeatCount,
                handledKeys = setOf(Key.DirectionDown),
            )
        ) {
            DpadKeyDecision.ALLOW -> {
                runCatching { contentEntryRequester.requestFocus() }
                true
            }
            DpadKeyDecision.CONSUME_SUPPRESSED -> true
            DpadKeyDecision.IGNORE -> false
        }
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

/**
 * Unified TV D-Pad + touch clickable modifier that guarantees `.focusable()`,
 * DPAD_CENTER / ENTER / NUMPAD_ENTER activation, and a crisp [faserfFocus] ring.
 */
fun Modifier.faserfTvClickable(
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(14.dp),
    accent: Color = FaserfTvTokens.FocusFill,
    focusedScale: Float = FaserfTvTokens.FocusScale,
    onFocusChange: ((Boolean) -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = this
    .faserfFocus(
        shape = shape,
        accent = accent,
        focusedScale = focusedScale,
        onFocusChange = onFocusChange,
    )
    .onPreviewKeyEvent { ev ->
        if (enabled && ev.type == KeyEventType.KeyDown &&
            (ev.key == Key.DirectionCenter || ev.key == Key.Enter || ev.key == Key.NumPadEnter)
        ) {
            onClick()
            true
        } else {
            false
        }
    }
    .focusable(enabled = enabled)
    .clickable(enabled = enabled, onClick = onClick)
