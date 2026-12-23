package de.faserf.core.design

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class FaserfArtworkPalette(
    val dominant: Color,
    val vibrant: Color,
    val muted: Color,
    val background: Color,
    val onDominant: Color,
    val onVibrant: Color,
    val onBackground: Color,
) {
    companion object {
        val Default = FaserfArtworkPalette(
            dominant = FaserfEcoAccents.App.accent,
            vibrant = FaserfEcoAccents.Jellyfin.accent,
            muted = FaserfDarkColors.Surface2,
            background = FaserfDarkColors.Bg,
            onDominant = Color(0xFFF8FAFC),
            onVibrant = Color(0xFFF8FAFC),
            onBackground = FaserfDarkColors.Text,
        )
    }
}

/**
 * Pure color math + AndroidX Palette extraction guaranteeing >= [FaserfArtworkTokens.MinContrast]
 * WCAG foreground contrast against extracted artwork surfaces.
 */
object ArtworkPaletteExtractor {
    private val LightTextArgb = 0xFFF8FAFC.toInt()
    private val DarkTextArgb = 0xFF090A0D.toInt()

    private fun linearChannel(c: Int): Double {
        val s = (c.coerceIn(0, 255)) / 255.0
        return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    fun relativeLuminanceArgb(argb: Int): Double {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return 0.2126 * linearChannel(r) + 0.7152 * linearChannel(g) + 0.0722 * linearChannel(b)
    }

    fun contrastRatioArgb(fgArgb: Int, bgArgb: Int): Double {
        val l1 = relativeLuminanceArgb(fgArgb)
        val l2 = relativeLuminanceArgb(bgArgb)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    fun pickBestForegroundArgb(
        bgArgb: Int,
        minContrast: Double = FaserfArtworkTokens.MinContrast,
    ): Int {
        val lightRatio = contrastRatioArgb(LightTextArgb, bgArgb)
        val darkRatio = contrastRatioArgb(DarkTextArgb, bgArgb)
        val preferred = if (lightRatio >= darkRatio) LightTextArgb else DarkTextArgb
        if (max(lightRatio, darkRatio) >= minContrast) return preferred
        return if (lightRatio >= darkRatio) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
    }

    /**
     * Adjusts background RGB brightness monotonically until [preferredFgArgb] achieves
     * at least [minContrast] contrast ratio. Safe for JVM unit tests (no Android ColorUtils dependency).
     */
    fun ensureContrastBackgroundArgb(
        bgArgb: Int,
        preferredFgArgb: Int = LightTextArgb,
        minContrast: Double = FaserfArtworkTokens.MinContrast,
    ): Int {
        if (contrastRatioArgb(preferredFgArgb, bgArgb) >= minContrast) return bgArgb
        val fgLum = relativeLuminanceArgb(preferredFgArgb)
        val targetDarker = fgLum > 0.5
        var r = (bgArgb ushr 16) and 0xFF
        var g = (bgArgb ushr 8) and 0xFF
        var b = bgArgb and 0xFF
        for (step in 0 until 24) {
            if (targetDarker) {
                r = (r * 0.85).toInt()
                g = (g * 0.85).toInt()
                b = (b * 0.85).toInt()
            } else {
                r = min(255, r + ((255 - r) * 0.18).toInt().coerceAtLeast(1))
                g = min(255, g + ((255 - g) * 0.18).toInt().coerceAtLeast(1))
                b = min(255, b + ((255 - b) * 0.18).toInt().coerceAtLeast(1))
            }
            val candidate = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            if (contrastRatioArgb(preferredFgArgb, candidate) >= minContrast) {
                return candidate
            }
        }
        return if (targetDarker) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }

    fun blendArgb(baseArgb: Int, tintArgb: Int, alpha: Float): Int {
        val t = alpha.coerceIn(0f, 1f)
        val br = (baseArgb ushr 16) and 0xFF
        val bg = (baseArgb ushr 8) and 0xFF
        val bb = baseArgb and 0xFF
        val tr = (tintArgb ushr 16) and 0xFF
        val tg = (tintArgb ushr 8) and 0xFF
        val tb = tintArgb and 0xFF
        val r = (br + (tr - br) * t).toInt().coerceIn(0, 255)
        val g = (bg + (tg - bg) * t).toInt().coerceIn(0, 255)
        val b = (bb + (tb - bb) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun fromBitmap(bitmap: Bitmap): FaserfArtworkPalette {
        val palette = Palette.from(bitmap).maximumColorCount(16).generate()
        val baseBg = FaserfDarkColors.Bg.toArgb()
        val domRaw = palette.getDominantColor(FaserfEcoAccents.App.accent.toArgb())
        val vibRaw = palette.getVibrantColor(domRaw)
        val mutedRaw = palette.getMutedColor(FaserfDarkColors.Surface2.toArgb())
        val safeBg = ensureContrastBackgroundArgb(
            bgArgb = blendArgb(baseBg, domRaw, FaserfArtworkTokens.TonalSurfaceAlpha),
            preferredFgArgb = FaserfDarkColors.Text.toArgb(),
            minContrast = FaserfArtworkTokens.MinContrast,
        )
        val onDom = pickBestForegroundArgb(domRaw)
        val onVib = pickBestForegroundArgb(vibRaw)
        val onBg = pickBestForegroundArgb(safeBg)
        return FaserfArtworkPalette(
            dominant = Color(domRaw),
            vibrant = Color(vibRaw),
            muted = Color(mutedRaw),
            background = Color(safeBg),
            onDominant = Color(onDom),
            onVibrant = Color(onVib),
            onBackground = Color(onBg),
        )
    }

    fun ensureReadableAccent(color: Color, bg: Color = FaserfDarkColors.Bg): Color {
        val cArgb = color.toArgb()
        val bgArgb = bg.toArgb()
        if (contrastRatioArgb(cArgb, bgArgb) >= FaserfArtworkTokens.MinContrast) return color
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(cArgb, hsl)
        val lighten = relativeLuminanceArgb(bgArgb) < 0.5
        repeat(16) {
            hsl[2] = if (lighten) min(0.95f, hsl[2] + 0.05f) else max(0.08f, hsl[2] - 0.05f)
            val candidate = ColorUtils.HSLToColor(hsl)
            if (contrastRatioArgb(candidate, bgArgb) >= FaserfArtworkTokens.MinContrast) {
                return Color(candidate)
            }
        }
        return if (lighten) Color(0xFFE2E8F0) else Color(0xFF0F172A)
    }
}
