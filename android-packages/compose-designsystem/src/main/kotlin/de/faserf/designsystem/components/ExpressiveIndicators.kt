// SPDX-License-Identifier: MIT
package de.faserf.designsystem.components

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.motion.FaserfTransitions
import kotlinx.coroutines.delay

@Composable
fun rememberReduceMotionEnabled(): Boolean {
    val context = LocalContext.current
    val tier = LocalFaserfGlassTier.current
    return remember(context, tier) {
        if (tier == FaserfGlassTier.OLED_ZERO_BLUR) return@remember true
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        am?.isTouchExplorationEnabled == true
    }
}

/**
 * Material 3 Expressive wavy circular progress ring. Flattens cleanly when reduce-motion or
 * OLED zero-blur mode is active. Pass `progress = null` for indeterminate streaming state.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FaserfWavyProgressRing(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    wavelength: Dp = 30.dp,
    strokeWidth: Dp = 10.dp,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
) {
    val reduceMotion = rememberReduceMotionEnabled()
    val stroke = with(LocalDensity.current) { Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round) }
    val waveScale = if (reduceMotion) 0f else 1f
    val color by animateColorAsState(
        targetValue = accentColor,
        animationSpec = tween(FaserfTransitions.DEFAULT_DURATION_MS),
        label = "wavy_ring_color",
    )

    if (progress != null) {
        CircularWavyProgressIndicator(
            progress = progress,
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            stroke = stroke,
            trackStroke = stroke,
            amplitude = { WavyProgressIndicatorDefaults.indicatorAmplitude(it) * waveScale },
            wavelength = wavelength,
        )
    } else if (reduceMotion) {
        CircularProgressIndicator(
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            strokeWidth = strokeWidth,
            strokeCap = StrokeCap.Round,
        )
    } else {
        CircularWavyProgressIndicator(
            modifier = modifier,
            color = color,
            trackColor = trackColor,
            stroke = stroke,
            trackStroke = stroke,
            amplitude = waveScale,
            wavelength = wavelength,
        )
    }
}

/**
 * Crossfades text smoothly on updates; bypasses animation immediately when TalkBack / reduce-motion
 * is active so screen readers never announce stale labels.
 */
@Composable
fun CrossfadeText(
    text: String?,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    transitionSpec: androidx.compose.animation.AnimatedContentTransitionScope<*>.() -> ContentTransform =
        FaserfTransitions.fadeCrossfade(),
    label: String = "crossfade_text",
) {
    val reduceMotion = rememberReduceMotionEnabled()
    if (reduceMotion) {
        if (text != null) {
            Text(text, modifier = modifier, style = style, color = color, fontWeight = fontWeight, textAlign = textAlign)
        }
        return
    }
    AnimatedContent(targetState = text, transitionSpec = transitionSpec, modifier = modifier, label = label) { value ->
        if (value != null) {
            Text(value, style = style, color = color, fontWeight = fontWeight, textAlign = textAlign)
        }
    }
}

/** Branded pulsing badge with 300ms anti-flash delay for fast operations. */
@Composable
fun FaserfPulsingLogoIndicator(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 96.dp,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    delayed: Boolean = false,
) {
    var visible by remember { mutableStateOf(!delayed) }
    if (!visible) {
        LaunchedEffect(Unit) {
            delay(300L)
            visible = true
        }
        Spacer(modifier.size(size))
        return
    }

    val reduceMotion = rememberReduceMotionEnabled()
    val scale: Float
    val alpha: Float
    if (reduceMotion) {
        scale = 1f
        alpha = 1f
    } else {
        val transition = rememberInfiniteTransition(label = "faserf_logo_pulse")
        scale = transition.animateFloat(
            initialValue = 0.86f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "pulse_scale",
        ).value
        alpha = transition.animateFloat(
            initialValue = 0.55f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "pulse_alpha",
        ).value
    }

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            }
            .background(accentColor.copy(alpha = 0.16f), CircleShape)
            .border(1.5.dp, accentColor.copy(alpha = 0.45f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(size * 0.46f))
    }
}

@Composable
fun FaserfPulsingLogoWithCaption(
    icon: ImageVector,
    caption: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    counter: String? = null,
    size: Dp = 104.dp,
    accentColor: Color = MaterialTheme.colorScheme.primary,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        FaserfPulsingLogoIndicator(icon = icon, size = size, accentColor = accentColor)
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!counter.isNullOrBlank()) {
                CrossfadeText(
                    text = counter,
                    style = MaterialTheme.typography.labelLarge,
                    color = accentColor,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    transitionSpec = FaserfTransitions.counterTransitionSpec,
                )
            }
            CrossfadeText(
                text = caption,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            if (!subtitle.isNullOrBlank()) {
                CrossfadeText(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
