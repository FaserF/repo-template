// SPDX-License-Identifier: MIT
package de.faserf.widgetglance

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceTheme
import androidx.glance.unit.ColorProvider
import de.faserf.common.widgets.GlobalWidgetThemeConfig
import de.faserf.common.widgets.WidgetShapePreset
import de.faserf.common.widgets.WidgetSurfaceStyle
import de.faserf.common.widgets.WidgetVisualOverride

data class FaserfGlanceStyle(
    val background: ColorProvider,
    val surfaceVariant: ColorProvider,
    val textPrimary: ColorProvider,
    val textSecondary: ColorProvider,
    val cornerRadius: Dp,
)

/** Maps shared `WidgetSurfaceStyle` / `WidgetShapePreset` tokens to Glance-safe ColorProviders. */
object FaserfGlanceTheme {
    fun cornerRadius(preset: WidgetShapePreset): Dp = when (preset) {
        WidgetShapePreset.EXPRESSIVE_ROUNDED -> 24.dp
        WidgetShapePreset.SQUIRCLE -> 26.dp
        WidgetShapePreset.SOFT_RECT -> 16.dp
        WidgetShapePreset.PILL -> 30.dp
        WidgetShapePreset.AUTO -> 22.dp
    }

    fun resolveStyle(
        override: WidgetVisualOverride = WidgetVisualOverride(),
        global: GlobalWidgetThemeConfig = GlobalWidgetThemeConfig(),
    ): FaserfGlanceStyle {
        val v = override.resolve(global)
        val radius = cornerRadius(v.shapePreset)
        val bgColor = when (v.surfaceStyle) {
            WidgetSurfaceStyle.CLEAR -> Color(0x440F172A)
            WidgetSurfaceStyle.LIQUID_GLASS -> Color(0xAA0F172A)
            WidgetSurfaceStyle.FROSTED -> Color(0xCC111827)
            WidgetSurfaceStyle.TONAL -> Color(0xE01E293B)
            WidgetSurfaceStyle.SOLID -> Color(0xFF0F172A)
        }
        return FaserfGlanceStyle(
            background = ColorProvider(bgColor),
            surfaceVariant = ColorProvider(Color(0x33FFFFFF)),
            textPrimary = ColorProvider(Color(0xFFF8FAFC)),
            textSecondary = ColorProvider(Color(0xB8CBD5E1)),
            cornerRadius = radius,
        )
    }

    val defaultAccent = Color(0xFF38BDF8)
    val okAccent = Color(0xFF34D399)
    val warnAccent = Color(0xFFF59E0B)
    val errorAccent = Color(0xFFF87171)
}
