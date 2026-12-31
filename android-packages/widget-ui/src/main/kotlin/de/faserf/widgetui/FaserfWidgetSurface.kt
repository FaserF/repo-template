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
import de.faserf.common.widgets.WidgetDomainArchetype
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
    archetype: WidgetDomainArchetype? = null,
    customBackgroundBrush: Brush? = null,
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
    val isBespoke = visual.surfaceStyle == WidgetSurfaceStyle.AUTO_BESPOKE && archetype != null
    val bgBrush = when {
        customBackgroundBrush != null && (isBespoke || visual.surfaceStyle == WidgetSurfaceStyle.AUTO_BESPOKE) ->
            customBackgroundBrush
        isBespoke -> bespokeBrushFor(archetype!!, cs, isDark, washTint, visual.containerAlpha)
        visual.surfaceStyle == WidgetSurfaceStyle.AUTO_BESPOKE || visual.surfaceStyle == WidgetSurfaceStyle.LIQUID_GLASS -> Brush.verticalGradient(
            listOf(
                base.copy(alpha = (visual.containerAlpha + 0.08f).coerceAtMost(0.86f)),
                base.copy(alpha = visual.containerAlpha.coerceIn(0.28f, 0.78f)),
            ),
        )
        visual.surfaceStyle == WidgetSurfaceStyle.FROSTED -> Brush.verticalGradient(
            listOf(
                base.copy(alpha = (visual.containerAlpha + 0.16f).coerceAtMost(0.92f)),
                base.copy(alpha = (visual.containerAlpha + 0.08f).coerceAtMost(0.88f)),
            ),
        )
        visual.surfaceStyle == WidgetSurfaceStyle.TONAL -> Brush.verticalGradient(
            listOf(
                cs.surfaceContainerHigh.copy(alpha = visual.containerAlpha.coerceIn(0.72f, 0.96f)),
                cs.surfaceContainerHighest.copy(alpha = (visual.containerAlpha + 0.04f).coerceIn(0.76f, 0.98f)),
            ),
        )
        visual.surfaceStyle == WidgetSurfaceStyle.SOLID -> Brush.verticalGradient(
            listOf(
                if (isDark) cs.surfaceContainer else cs.surfaceContainerLowest,
                if (isDark) cs.surfaceContainerHigh else cs.surfaceContainerLow,
            ),
        )
        else -> Brush.verticalGradient(
            listOf(Color.Black.copy(alpha = if (isDark) 0.22f else 0.08f), Color.Transparent),
        )
    }

    val borderWidth: Dp = when {
        isEditing || (isTvFocusable && focused) -> 2.dp
        visual.surfaceStyle == WidgetSurfaceStyle.CLEAR -> 0.dp
        isBespoke && archetype == WidgetDomainArchetype.HERO_AMBIENT -> 0.dp
        isBespoke && archetype == WidgetDomainArchetype.SMART_HOME_MATRIX -> 0.5.dp
        else -> 1.dp
    }
    val borderColor = when {
        isEditing -> cs.primary
        isTvFocusable && focused -> cs.onSurface
        visual.surfaceStyle == WidgetSurfaceStyle.CLEAR -> Color.Transparent
        isBespoke && archetype == WidgetDomainArchetype.AI_PROMPT -> cs.primary.copy(alpha = if (isDark) 0.42f else 0.34f)
        isBespoke && archetype == WidgetDomainArchetype.TRANSIT_BOARD -> Color.White.copy(alpha = if (isDark) 0.12f else 0.24f)
        isBespoke && archetype == WidgetDomainArchetype.QUIET_STRIP -> cs.outlineVariant.copy(alpha = if (isDark) 0.22f else 0.35f)
        isBespoke && archetype == WidgetDomainArchetype.SMART_HOME_MATRIX -> cs.outlineVariant.copy(alpha = if (isDark) 0.18f else 0.32f)
        isBespoke && archetype == WidgetDomainArchetype.CALENDAR_EDITORIAL -> cs.outlineVariant.copy(alpha = if (isDark) 0.24f else 0.42f)
        isBespoke && archetype == WidgetDomainArchetype.INFRA_TELEMETRY -> washTint.copy(alpha = if (isDark) 0.26f else 0.32f)
        isBespoke && archetype == WidgetDomainArchetype.WEATHER_ATMOSPHERE -> Color.White.copy(alpha = if (isDark) 0.20f else 0.48f)
        visual.surfaceStyle == WidgetSurfaceStyle.LIQUID_GLASS || visual.surfaceStyle == WidgetSurfaceStyle.AUTO_BESPOKE ->
            if (isDark) Color.White.copy(alpha = 0.20f) else cs.outlineVariant.copy(alpha = 0.50f)
        else -> if (isDark) Color.White.copy(alpha = 0.11f) else cs.outlineVariant.copy(alpha = 0.36f)
    }
    val useSpecularRim = borderWidth > 0.dp && (
        visual.surfaceStyle == WidgetSurfaceStyle.LIQUID_GLASS ||
            (isBespoke && (archetype == WidgetDomainArchetype.WEATHER_ATMOSPHERE || archetype == WidgetDomainArchetype.MEDIA_ARTWORK))
        )
    val specularRim = if (useSpecularRim) {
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

    val topSheenBrush = if ((visual.surfaceStyle == WidgetSurfaceStyle.LIQUID_GLASS || (isBespoke && archetype == WidgetDomainArchetype.WEATHER_ATMOSPHERE)) && isDark) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.08f),
            0.30f to Color.Transparent,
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
        tonalElevation = if (visual.surfaceStyle == WidgetSurfaceStyle.CLEAR || (isBespoke && archetype == WidgetDomainArchetype.HERO_AMBIENT)) 0.dp else 2.dp,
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

private fun bespokeBrushFor(
    archetype: WidgetDomainArchetype,
    cs: ColorScheme,
    isDark: Boolean,
    tint: Color,
    alpha: Float,
): Brush = when (archetype) {
    WidgetDomainArchetype.HERO_AMBIENT -> Brush.verticalGradient(
        listOf(Color.Black.copy(alpha = if (isDark) 0.18f else 0.04f), Color.Transparent),
    )
    WidgetDomainArchetype.WEATHER_ATMOSPHERE -> Brush.linearGradient(
        listOf(
            tint.copy(alpha = if (isDark) 0.48f else 0.28f),
            (if (isDark) Color(0xFF0F172A) else cs.surfaceContainerLowest).copy(alpha = if (isDark) 0.86f else 0.90f),
        ),
    )
    WidgetDomainArchetype.TRANSIT_BOARD -> Brush.verticalGradient(
        listOf(
            (if (isDark) Color(0xFF0B111C) else Color(0xFF152033)).copy(alpha = 0.92f),
            (if (isDark) Color(0xFF111B2B) else Color(0xFF1E2D45)).copy(alpha = 0.88f),
        ),
    )
    WidgetDomainArchetype.MEDIA_ARTWORK -> Brush.verticalGradient(
        listOf(
            tint.copy(alpha = if (isDark) 0.34f else 0.20f),
            (if (isDark) Color(0xFF0B0E14) else cs.surfaceContainerHigh).copy(alpha = 0.92f),
        ),
    )
    WidgetDomainArchetype.SMART_HOME_MATRIX -> Brush.verticalGradient(
        listOf(
            cs.surfaceContainer.copy(alpha = if (isDark) 0.36f else 0.56f),
            cs.surfaceContainerLow.copy(alpha = if (isDark) 0.28f else 0.48f),
        ),
    )
    WidgetDomainArchetype.AI_PROMPT -> Brush.horizontalGradient(
        listOf(
            cs.primaryContainer.copy(alpha = if (isDark) 0.42f else 0.60f),
            cs.tertiaryContainer.copy(alpha = if (isDark) 0.30f else 0.48f),
        ),
    )
    WidgetDomainArchetype.INFRA_TELEMETRY -> Brush.verticalGradient(
        listOf(
            tint.copy(alpha = if (isDark) 0.16f else 0.12f),
            cs.surfaceContainer.copy(alpha = alpha.coerceIn(0.60f, 0.86f)),
        ),
    )
    WidgetDomainArchetype.CALENDAR_EDITORIAL -> Brush.verticalGradient(
        listOf(
            cs.surfaceContainerHigh.copy(alpha = if (isDark) 0.78f else 0.92f),
            cs.surfaceContainer.copy(alpha = if (isDark) 0.72f else 0.88f),
        ),
    )
    WidgetDomainArchetype.QUIET_STRIP -> Brush.horizontalGradient(
        listOf(
            cs.surfaceContainerHigh.copy(alpha = if (isDark) 0.42f else 0.62f),
            cs.surfaceContainerLow.copy(alpha = if (isDark) 0.30f else 0.48f),
        ),
    )
}
