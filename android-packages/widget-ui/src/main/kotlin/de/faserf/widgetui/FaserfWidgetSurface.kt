// SPDX-License-Identifier: MIT
package de.faserf.widgetui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.faserf.common.widgets.GlobalWidgetThemeConfig
import de.faserf.common.widgets.ResolvedWidgetVisualConfig
import de.faserf.common.widgets.WidgetAccentMode
import de.faserf.common.widgets.WidgetDensity
import de.faserf.common.widgets.WidgetShapePreset
import de.faserf.common.widgets.WidgetSurfaceStyle
import de.faserf.common.widgets.WidgetVisualOverride

val LocalGlobalWidgetTheme = compositionLocalOf { GlobalWidgetThemeConfig() }

object WidgetStyleResolver {
    fun cornerRadiusDp(preset: WidgetShapePreset, isHero: Boolean = false): Float = when (preset) {
        WidgetShapePreset.EXPRESSIVE_ROUNDED -> if (isHero) 28f else 24f
        WidgetShapePreset.SQUIRCLE -> if (isHero) 30f else 26f
        WidgetShapePreset.SOFT_RECT -> if (isHero) 20f else 16f
        WidgetShapePreset.PILL -> if (isHero) 34f else 30f
        WidgetShapePreset.AUTO -> if (isHero) 28f else 22f
    }

    fun defaultPaddingDp(density: WidgetDensity, isHero: Boolean = false): Pair<Float, Float> = when (density) {
        WidgetDensity.COMPACT -> (if (isHero) 12f else 10f) to (if (isHero) 10f else 8f)
        WidgetDensity.BALANCED -> (if (isHero) 16f else 13f) to (if (isHero) 13f else 10f)
        WidgetDensity.RICH -> (if (isHero) 18f else 15f) to (if (isHero) 15f else 12f)
    }

    fun parseHexColor(hex: String, fallback: Color): Color {
        val clean = hex.trim().removePrefix("#")
        val parsed = when (clean.length) {
            6 -> "FF$clean".toLongOrNull(16)
            8 -> clean.toLongOrNull(16)
            else -> null
        } ?: return fallback
        return Color(parsed.toInt())
    }

    fun resolveAccent(
        visual: ResolvedWidgetVisualConfig,
        healthAccent: Color,
        colorScheme: ColorScheme,
    ): Color = when (visual.accentMode) {
        WidgetAccentMode.AUTO_HEALTH -> healthAccent
        WidgetAccentMode.WALLPAPER_DYNAMIC -> colorScheme.primary
        WidgetAccentMode.CUSTOM_HEX -> parseHexColor(visual.customAccentHex, colorScheme.primary)
        WidgetAccentMode.MONOCHROME -> colorScheme.onSurface
    }
}

fun WidgetShapePreset.toComposeShape(isHero: Boolean = false): Shape =
    RoundedCornerShape(WidgetStyleResolver.cornerRadiusDp(this, isHero).dp)

/**
 * Single unified surface container shared by Phone Home Grid widgets, Optional Top SmartSpace,
 * Cevlon Hub cards, and TV Bento Deck (`isTvFocusable = true`).
 */
@Composable
fun FaserfWidgetSurface(
    modifier: Modifier = Modifier,
    healthAccent: Color = MaterialTheme.colorScheme.primary,
    visualOverride: WidgetVisualOverride = WidgetVisualOverride(),
    globalTheme: GlobalWidgetThemeConfig = LocalGlobalWidgetTheme.current,
    isHero: Boolean = false,
    isEditing: Boolean = false,
    isTvFocusable: Boolean = false,
    ambientTint: Color? = null,
    contentPadding: PaddingValues? = null,
    verticalArrangement: Arrangement.Vertical? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.(ResolvedWidgetVisualConfig, Color) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val isDark = cs.surface.luminance() < 0.45f
    val visual = remember(visualOverride, globalTheme) { visualOverride.resolve(globalTheme) }
    val resolvedAccent = remember(visual, healthAccent, cs) {
        WidgetStyleResolver.resolveAccent(visual, healthAccent, cs)
    }
    val shape = remember(visual.shapePreset, isHero) { visual.shapePreset.toComposeShape(isHero) }
    val padding = contentPadding ?: remember(visual.density, isHero) {
        val (h, v) = WidgetStyleResolver.defaultPaddingDp(visual.density, isHero)
        PaddingValues(horizontal = h.dp, vertical = v.dp)
    }

    var focused by remember { mutableStateOf(false) }
    val focusScale by animateFloatAsState(
        targetValue = if (isTvFocusable && focused) 1.03f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "widgetFocusScale",
    )

    val base = if (isDark) cs.surfaceContainerHigh else cs.surfaceContainerLowest
    val washTint = ambientTint ?: resolvedAccent
    val bgBrush = when (visual.surfaceStyle) {
        WidgetSurfaceStyle.LIQUID_GLASS -> Brush.verticalGradient(
            listOf(
                base.copy(alpha = (visual.containerAlpha + 0.08f).coerceAtMost(0.86f)),
                base.copy(alpha = visual.containerAlpha.coerceIn(0.28f, 0.78f)),
            ),
        )
        WidgetSurfaceStyle.FROSTED -> Brush.verticalGradient(
            listOf(
                base.copy(alpha = (visual.containerAlpha + 0.16f).coerceAtMost(0.92f)),
                base.copy(alpha = (visual.containerAlpha + 0.08f).coerceAtMost(0.88f)),
            ),
        )
        WidgetSurfaceStyle.TONAL -> Brush.verticalGradient(
            listOf(
                cs.surfaceContainerHigh.copy(alpha = visual.containerAlpha.coerceIn(0.72f, 0.96f)),
                cs.surfaceContainerHighest.copy(alpha = (visual.containerAlpha + 0.04f).coerceIn(0.76f, 0.98f)),
            ),
        )
        WidgetSurfaceStyle.SOLID -> Brush.verticalGradient(
            listOf(
                if (isDark) cs.surfaceContainer else cs.surfaceContainerLowest,
                if (isDark) cs.surfaceContainerHigh else cs.surfaceContainerLow,
            ),
        )
        WidgetSurfaceStyle.CLEAR -> Brush.verticalGradient(
            listOf(Color.Black.copy(alpha = if (isDark) 0.22f else 0.08f), Color.Transparent),
        )
    }

    val borderWidth: Dp = when {
        isEditing || (isTvFocusable && focused) -> 2.dp
        visual.surfaceStyle == WidgetSurfaceStyle.CLEAR -> 0.dp
        else -> 1.dp
    }
    val borderColor = when {
        isEditing -> cs.primary
        isTvFocusable && focused -> cs.onSurface
        visual.surfaceStyle == WidgetSurfaceStyle.CLEAR -> Color.Transparent
        visual.surfaceStyle == WidgetSurfaceStyle.LIQUID_GLASS ->
            if (isDark) Color.White.copy(alpha = 0.20f) else cs.outlineVariant.copy(alpha = 0.50f)
        else -> if (isDark) Color.White.copy(alpha = 0.11f) else cs.outlineVariant.copy(alpha = 0.36f)
    }
    val specularRim = if (visual.surfaceStyle == WidgetSurfaceStyle.LIQUID_GLASS && borderWidth > 0.dp) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = if (isDark) 0.24f else 0.65f),
                if (isDark) Color.White.copy(alpha = 0.10f) else borderColor,
                if (isDark) Color.White.copy(alpha = 0.06f) else borderColor.copy(alpha = 0.50f),
            ),
        )
    } else null

    val borderMod = when {
        borderWidth <= 0.dp -> Modifier
        specularRim != null -> Modifier.border(borderWidth, specularRim, shape)
        else -> Modifier.border(BorderStroke(borderWidth, borderColor), shape)
    }
    val interactiveMod = when {
        onClick != null && isTvFocusable -> Modifier
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
        onClick != null -> Modifier.clickable(onClick = onClick)
        isTvFocusable -> Modifier.onFocusChanged { focused = it.isFocused }.focusable()
        else -> Modifier
    }

    val topSheenBrush = if (visual.surfaceStyle == WidgetSurfaceStyle.LIQUID_GLASS && isDark) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.07f),
            0.28f to Color.Transparent,
        )
    } else if (visual.surfaceStyle == WidgetSurfaceStyle.CLEAR && ambientTint != null) {
        Brush.verticalGradient(
            0f to washTint.copy(alpha = 0.10f),
            0.40f to Color.Transparent,
        )
    } else {
        null
    }
    val resolvedArrangement = verticalArrangement
        ?: Arrangement.spacedBy(if (visual.density == WidgetDensity.COMPACT) 4.dp else 6.dp)

    Surface(
        modifier = modifier
            .graphicsLayer {
                scaleX = focusScale
                scaleY = focusScale
            }
            .clip(shape)
            .then(interactiveMod)
            .then(borderMod),
        shape = shape,
        color = Color.Transparent,
        tonalElevation = if (visual.surfaceStyle == WidgetSurfaceStyle.CLEAR) 0.dp else 2.dp,
    ) {
        Column(
            modifier = Modifier
                .background(bgBrush)
                .let { mod ->
                    if (topSheenBrush != null) mod.background(topSheenBrush) else mod
                }
                .padding(padding),
            verticalArrangement = resolvedArrangement,
        ) {
            content(visual, resolvedAccent)
        }
    }
}
