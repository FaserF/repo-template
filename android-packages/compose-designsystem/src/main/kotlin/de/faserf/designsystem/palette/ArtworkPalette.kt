package de.faserf.designsystem.palette

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.palette.graphics.Palette
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.designsystem.tokens.FaserfGlassTokens
import kotlin.math.abs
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
    val meshStops: List<Color>,
) {
    companion object {
        val Default = FaserfArtworkPalette(
            dominant = FaserfEcoAccents.App.accent,
            vibrant = FaserfEcoAccents.Jellyfin.accent,
            muted = FaserfDarkColors.Surface2,
            background = FaserfDarkColors.Bg,
            onDominant = Color(0xFFF8FAFC),
            onVibrant = Color(0xFFF8FAFC),
            meshStops = listOf(
                Color(0xFF1D4ED8), Color(0xFF6D28D9), Color(0xFF0F766E),
                Color(0xFF334155), Color(0xFF4338CA), Color(0xFF0E7490),
            ),
        )
    }
}

/**
 * Pure color math + 6-stop mesh synthesis per Wave 6A spec 01 (`PlayerColorExtractor`).
 */
object ArtworkPaletteExtractor {
    private const val LIGHT_TEXT = 0xFFF8FAFC.toInt()
    private const val DARK_TEXT = 0xFF090A0D.toInt()
    private val VALUE_TARGETS = floatArrayOf(0.82f, 0.74f, 0.68f, 0.60f, 0.86f, 0.70f)

    private fun linear(c: Int): Double {
        val s = c.coerceIn(0, 255) / 255.0
        return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    fun relativeLuminanceArgb(argb: Int): Double =
        0.2126 * linear((argb ushr 16) and 0xFF) +
            0.7152 * linear((argb ushr 8) and 0xFF) +
            0.0722 * linear(argb and 0xFF)

    fun contrastRatioArgb(fgArgb: Int, bgArgb: Int): Double {
        val l1 = relativeLuminanceArgb(fgArgb)
        val l2 = relativeLuminanceArgb(bgArgb)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    fun pickBestForegroundArgb(bgArgb: Int, minContrast: Double = FaserfGlassTokens.ArtworkMinContrast): Int {
        val light = contrastRatioArgb(LIGHT_TEXT, bgArgb)
        val dark = contrastRatioArgb(DARK_TEXT, bgArgb)
        val pref = if (light >= dark) LIGHT_TEXT else DARK_TEXT
        return if (max(light, dark) >= minContrast) pref else if (light >= dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
    }

    fun isNearGrayHsv(s: Float, v: Float): Boolean = s < 0.15f || v < 0.08f

    fun isSimilarArgb(a: Int, b: Int): Boolean {
        val dR = abs(((a ushr 16) and 0xFF) - ((b ushr 16) and 0xFF))
        val dG = abs(((a ushr 8) and 0xFF) - ((b ushr 8) and 0xFF))
        val dB = abs((a and 0xFF) - (b and 0xFF))
        return dR < 28 && dG < 28 && dB < 28
    }

    fun neutralGrayStopsArgb(baseValue: Float = 0.10f): List<Int> {
        val v = baseValue.coerceIn(0.08f, 0.30f)
        return VALUE_TARGETS.mapIndexed { idx, _ ->
            val ch = ((v + idx * 0.06f).coerceIn(0f, 0.85f) * 255).toInt()
            (0xFF shl 24) or (ch shl 16) or (ch shl 8) or ch
        }
    }

    fun ensureContrastBackgroundArgb(
        bgArgb: Int,
        preferredFgArgb: Int = LIGHT_TEXT,
        minContrast: Double = FaserfGlassTokens.ArtworkMinContrast,
    ): Int {
        if (contrastRatioArgb(preferredFgArgb, bgArgb) >= minContrast) return bgArgb
        val darken = relativeLuminanceArgb(preferredFgArgb) > 0.5
        var r = (bgArgb ushr 16) and 0xFF
        var g = (bgArgb ushr 8) and 0xFF
        var b = bgArgb and 0xFF
        repeat(24) {
            if (darken) { r = (r * 0.85).toInt(); g = (g * 0.85).toInt(); b = (b * 0.85).toInt() }
            else {
                r = min(255, r + ((255 - r) * 0.18).toInt().coerceAtLeast(1))
                g = min(255, g + ((255 - g) * 0.18).toInt().coerceAtLeast(1))
                b = min(255, b + ((255 - b) * 0.18).toInt().coerceAtLeast(1))
            }
            val cand = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            if (contrastRatioArgb(preferredFgArgb, cand) >= minContrast) return cand
        }
        return if (darken) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }

    fun fromBitmap(bitmap: Bitmap): FaserfArtworkPalette {
        val scaled = Bitmap.createScaledBitmap(bitmap, 200, 200, true)
        val palette = Palette.from(scaled).resizeBitmapArea(8000).maximumColorCount(32).generate()
        val dom = palette.getDominantColor(FaserfEcoAccents.App.accent.toArgb())
        val vib = palette.getVibrantColor(dom)
        val muted = palette.getMutedColor(FaserfDarkColors.Surface2.toArgb())
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(dom, hsv)
        val stops = if (isNearGrayHsv(hsv[1], hsv[2])) {
            neutralGrayStopsArgb(hsv[2]).map(::Color)
        } else {
            val raw = palette.swatches.sortedByDescending { it.population }.map { it.rgb }
            val dedup = mutableListOf<Int>()
            raw.forEach { rgb -> if (dedup.none { isSimilarArgb(it, rgb) }) dedup.add(rgb) }
            val shifts = floatArrayOf(25f, -25f, 55f, -55f, 120f, -120f)
            while (dedup.size < 6) {
                val shift = shifts[dedup.size % shifts.size]
                val h = ((hsv[0] + shift) % 360f + 360f) % 360f
                val s = max(0.62f, (hsv[1] * 1.08f).coerceAtMost(1f))
                val v = VALUE_TARGETS[dedup.size].coerceIn(0.38f, 0.90f)
                dedup.add(android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)))
            }
            dedup.take(6).map(::Color)
        }
        val bg = ensureContrastBackgroundArgb(
            bgArgb = ((0xFF shl 24) or ((((dom ushr 16) and 0xFF) * 0.18f).toInt() shl 16) or
                ((((dom ushr 8) and 0xFF) * 0.18f).toInt() shl 8) or ((dom and 0xFF) * 0.18f).toInt()),
        )
        return FaserfArtworkPalette(
            dominant = Color(dom),
            vibrant = Color(vib),
            muted = Color(muted),
            background = Color(bg),
            onDominant = Color(pickBestForegroundArgb(dom)),
            onVibrant = Color(pickBestForegroundArgb(vib)),
            meshStops = stops,
        )
    }
}
