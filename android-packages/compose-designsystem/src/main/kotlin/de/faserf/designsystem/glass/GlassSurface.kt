package de.faserf.designsystem.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfGlassTokens
import de.faserf.designsystem.tokens.FaserfLightColors
import de.faserf.designsystem.tokens.FaserfOledColors
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.designsystem.tokens.LocalFaserfIsOled

object FaserfGlass {
    val Fill = FaserfDarkColors.Surface2.copy(alpha = 0.72f)
    val FillSubtle = FaserfDarkColors.Surface2.copy(alpha = 0.48f)
    val FillStrong = FaserfDarkColors.Surface3.copy(alpha = 0.88f)
    val Hairline = FaserfDarkColors.Border
    val HairlineStrong = FaserfDarkColors.BorderStrong
    val RadiusPill = 999.dp
    val RadiusXl = 28.dp
    val RadiusLg = 20.dp
    val RadiusMd = 16.dp
    val RadiusSm = 12.dp

    /** Resolves a Light/Dark/OLED token fill for [tier]. */
    fun fillFor(tier: FaserfGlassTier, darkTheme: Boolean, oled: Boolean): Color = when {
        tier == FaserfGlassTier.OLED_ZERO_BLUR || (darkTheme && oled) -> FaserfOledColors.Surface
        darkTheme -> FaserfDarkColors.Surface2.copy(alpha = 0.82f)
        else -> FaserfLightColors.Surface.copy(alpha = 0.88f)
    }

    /** Resolves a Light/Dark/OLED hairline border color. */
    fun hairlineFor(darkTheme: Boolean, oled: Boolean): Color = when {
        darkTheme && oled -> FaserfOledColors.Border
        darkTheme -> FaserfDarkColors.Border
        else -> FaserfLightColors.BorderStrong.copy(alpha = 0.24f)
    }
}

/**
 * Tier-aware tonal glass surface. Zero live RenderEffect blur on TV / OLED tiers.
 * Inherits active [MaterialTheme.colorScheme] tonal surfaces so Monet Light, Dark, and OLED stay unified.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    tier: FaserfGlassTier = LocalFaserfGlassTier.current,
    shape: Shape = RoundedCornerShape(FaserfGlass.RadiusLg),
    fill: Color = Color.Unspecified,
    borderColor: Color = Color.Unspecified,
    borderWidth: Dp = 1.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val isDark = LocalFaserfIsDark.current
    val isOled = LocalFaserfIsOled.current
    val scheme = MaterialTheme.colorScheme
    val resolvedFill = when {
        fill != Color.Unspecified -> fill
        tier == FaserfGlassTier.OLED_ZERO_BLUR || (isDark && isOled) -> scheme.surfaceContainerLow
        isDark -> scheme.surfaceContainerHigh.copy(alpha = 0.82f)
        else -> scheme.surfaceContainerHigh.copy(alpha = 0.90f)
    }
    val resolvedBorder = when {
        borderColor != Color.Unspecified -> borderColor
        isDark && isOled -> scheme.outlineVariant.copy(alpha = 0.36f)
        else -> scheme.outlineVariant.copy(alpha = 0.28f)
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(resolvedFill, shape)
            .border(borderWidth, resolvedBorder, shape),
        content = content,
    )
}

/**
 * Anti-banding TV diagonal scrim overlay (prevents 8-bit panel radial banding).
 */
@Composable
fun TvAntiBandingScrim(
    modifier: Modifier = Modifier,
    tintColor: Color = FaserfDarkColors.Bg,
) {
    Box(
        modifier = modifier.background(
            Brush.linearGradient(
                colors = listOf(
                    tintColor.copy(alpha = FaserfGlassTokens.TvWashAlpha),
                    Color.Black.copy(alpha = FaserfGlassTokens.TvScrimAlpha),
                ),
                start = Offset(600f, 0f),
                end = Offset(0f, 1080f),
            ),
        ),
    )
}

/**
 * Ref-counted demand-driven shimmer clock state. Zero frame ticks occur while [subscribers] == 0.
 */
@Stable
class SkeletonClockState {
    private val _phase = mutableFloatStateOf(-0.8f)
    val phase: State<Float> get() = _phase
    var subscribers by mutableIntStateOf(0)
        private set

    fun acquire() {
        subscribers++
    }

    fun release() {
        if (subscribers > 0) subscribers--
    }

    internal fun setPhase(value: Float) {
        _phase.floatValue = value
    }
}

/**
 * Single shared shimmer animation phase (`State<Float>?`) for all [FaserfSkeleton] widgets inside
 * a [FaserfSkeletonClockProvider]. `null` disables shimmer (used on `OLED_ZERO_BLUR` / static mode).
 */
val LocalSkeletonPhase = compositionLocalOf<State<Float>?> { null }

/** Ref-counted demand-driven clock holder provided by [FaserfSkeletonClockProvider]. */
val LocalSkeletonClock = compositionLocalOf<SkeletonClockState?> { null }

/**
 * Provides ONE demand-driven animation clock for all descendant [FaserfSkeleton] instances.
 * The frame loop runs ONLY while at least 1 [FaserfSkeleton] is mounted, lifecycle is `STARTED`,
 * Power Saver mode is OFF, reduced motion is OFF, and [tier] is neither
 * [FaserfGlassTier.OLED_ZERO_BLUR] nor low-GPU [FaserfGlassTier.TV_TONAL_GLASS].
 */
@Composable
fun FaserfSkeletonClockProvider(
    tier: FaserfGlassTier = LocalFaserfGlassTier.current,
    content: @Composable () -> Unit,
) {
    // Skip lifecycle, PowerSave BroadcastReceiver, and reduced-motion observers on static/TV tiers.
    if (tier == FaserfGlassTier.OLED_ZERO_BLUR || tier == FaserfGlassTier.TV_TONAL_GLASS) {
        CompositionLocalProvider(
            LocalSkeletonClock provides null,
            LocalSkeletonPhase provides null,
            content = content,
        )
        return
    }
    val clock = remember { SkeletonClockState() }
    val isStarted = rememberIsLifecycleAtLeast(Lifecycle.State.STARTED)
    val powerSave = rememberIsPowerSaveMode()
    val reducedMotion = rememberIsReducedMotion()
    val enabled = !powerSave && !reducedMotion
    val shouldRun = enabled && isStarted && clock.subscribers > 0

    LaunchedEffect(shouldRun, clock) {
        if (!shouldRun) return@LaunchedEffect
        val durationNanos = 1_350_000_000f
        val startNanos = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val t = ((now - startNanos) % durationNanos.toLong()) / durationNanos
                clock.setPhase(-0.8f + t * 2.6f)
            }
        }
    }

    CompositionLocalProvider(
        LocalSkeletonClock provides if (enabled) clock else null,
        LocalSkeletonPhase provides if (enabled) clock.phase else null,
        content = content,
    )
}

/**
 * Tier-aware skeleton placeholder. Registers with [LocalSkeletonClock] only while mounted and
 * reads [LocalSkeletonPhase] strictly inside `drawBehind` so shimmer ticks never recompose.
 */
@Composable
fun FaserfSkeleton(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(FaserfGlass.RadiusMd),
    baseColor: Color = FaserfDarkColors.Surface2,
    highlightColor: Color = FaserfDarkColors.Surface3,
) {
    val tier = LocalFaserfGlassTier.current
    val clock = LocalSkeletonClock.current
    val sharedPhase = LocalSkeletonPhase.current
    val reducedMotion = rememberIsReducedMotion()
    val staticFallback = reducedMotion ||
        tier == FaserfGlassTier.OLED_ZERO_BLUR ||
        tier == FaserfGlassTier.TV_TONAL_GLASS ||
        sharedPhase == null
    if (staticFallback) {
        Box(modifier = modifier.clip(shape).background(baseColor, shape))
        return
    }
    DisposableEffect(clock) {
        clock?.acquire()
        onDispose { clock?.release() }
    }
    Box(
        modifier = modifier
            .clip(shape)
            .drawBehind {
                val shift = sharedPhase.value
                val width = size.width.coerceAtLeast(1f)
                val band = (width * 0.65f).coerceIn(120f, 320f)
                val startX = shift * width
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(baseColor, highlightColor, baseColor),
                        start = Offset(startX - band, 0f),
                        end = Offset(startX + band, size.height * 0.35f),
                    ),
                )
            },
    )
}
