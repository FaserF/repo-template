package de.faserf.designsystem.palette

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.palette.graphics.Palette
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.designsystem.tokens.FaserfGlassTokens
import kotlin.math.abs
import kotlin.math.floor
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
 * Pure-JVM color math + 6-stop mesh synthesis per Wave 6A spec 01 (`PlayerColorExtractor`).
 * Zero `android.graphics.Color` calls in pure math so JUnit runs without Robolectric.
 */
object ArtworkPaletteExtractor {
    private const val LIGHT_TEXT = 0xFFF8FAFC.toInt()
    private const val DARK_TEXT = 0xFF090A0D.toInt()
    private const val MAX_CACHE_ENTRIES = 64
    private val VALUE_TARGETS = floatArrayOf(0.82f, 0.74f, 0.68f, 0.60f, 0.86f, 0.70f)
    private val HUE_SHIFTS = floatArrayOf(25f, -25f, 55f, -55f, 120f, -120f, 180f, 150f, -150f)

    private val paletteCache = object : LinkedHashMap<String, FaserfArtworkPalette>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FaserfArtworkPalette>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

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

    fun argbToHsv(argb: Int): FloatArray {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val hue = when {
            delta <= 1e-5f -> 0f
            maxC == r -> 60f * (((g - b) / delta) % 6f)
            maxC == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }
        val sat = if (maxC <= 1e-5f) 0f else delta / maxC
        return floatArrayOf(hue, sat, maxC)
    }

    fun hsvToArgb(h: Float, s: Float, v: Float): Int {
        val hue = ((h % 360f) + 360f) % 360f
        val sat = s.coerceIn(0f, 1f)
        val valC = v.coerceIn(0f, 1f)
        val c = valC * sat
        val x = c * (1f - abs((hue / 60f) % 2f - 1f))
        val m = valC - c
        val (r1, g1, b1) = when (floor(hue / 60f).toInt() % 6) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun isNearGrayHsv(s: Float, v: Float): Boolean = s < 0.15f || v < 0.08f

    fun isSimilarArgb(a: Int, b: Int): Boolean {
        val dR = abs(((a ushr 16) and 0xFF) - ((b ushr 16) and 0xFF))
        val dG = abs(((a ushr 8) and 0xFF) - ((b ushr 8) and 0xFF))
        val dB = abs((a and 0xFF) - (b and 0xFF))
        if (dR < 28 && dG < 28 && dB < 28) return true
        val ha = argbToHsv(a)
        val hb = argbToHsv(b)
        val rawHueDiff = abs(ha[0] - hb[0])
        val dHue = min(rawHueDiff, 360f - rawHueDiff)
        return dHue < 12f && abs(ha[1] - hb[1]) < 0.12f && abs(ha[2] - hb[2]) < 0.12f
    }

    fun neutralGrayStopsArgb(baseValue: Float = 0.10f): List<Int> {
        val v = baseValue.coerceIn(0.08f, 0.30f)
        return VALUE_TARGETS.mapIndexed { idx, _ ->
            val ch = ((v + idx * 0.06f).coerceIn(0f, 0.85f) * 255).toInt()
            (0xFF shl 24) or (ch shl 16) or (ch shl 8) or ch
        }
    }

    fun vibrancyWeightedScore(rgb: Int, population: Int): Float {
        val hsv = argbToHsv(rgb)
        return population.coerceAtLeast(1) * (0.7f + 1.3f * hsv[1])
    }

    fun synthesizeMeshStopsArgb(dominantArgb: Int, populationSwatches: List<Pair<Int, Int>>): List<Int> {
        val baseHsv = argbToHsv(dominantArgb)
        if (isNearGrayHsv(baseHsv[1], baseHsv[2])) return neutralGrayStopsArgb(baseHsv[2])
        val ranked = populationSwatches
            .sortedByDescending { (rgb, pop) -> vibrancyWeightedScore(rgb, pop) }
            .map { it.first }
        val dedup = mutableListOf<Int>()
        for (rgb in ranked) {
            if (dedup.none { isSimilarArgb(it, rgb) }) dedup.add(rgb)
            if (dedup.size >= 6) break
        }
        var shiftIdx = 0
        while (dedup.size < 6 && shiftIdx < HUE_SHIFTS.size * 2) {
            val shift = HUE_SHIFTS[shiftIdx % HUE_SHIFTS.size]
            val h = ((baseHsv[0] + shift) % 360f + 360f) % 360f
            val s = max(0.62f, (baseHsv[1] * 1.08f).coerceAtMost(1f))
            val v = VALUE_TARGETS[dedup.size % VALUE_TARGETS.size].coerceIn(0.38f, 0.90f)
            val cand = hsvToArgb(h, s, v)
            if (dedup.none { isSimilarArgb(it, cand) } || shiftIdx >= HUE_SHIFTS.size) dedup.add(cand)
            shiftIdx++
        }
        return dedup.take(6)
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

    fun getCached(cacheKey: String): FaserfArtworkPalette? = synchronized(paletteCache) { paletteCache[cacheKey] }

    fun fromBitmap(bitmap: Bitmap, cacheKey: String? = null): FaserfArtworkPalette {
        if (!cacheKey.isNullOrBlank()) getCached(cacheKey)?.let { return it }
        val scaled = Bitmap.createScaledBitmap(bitmap, 200, 200, true)
        val palette = Palette.from(scaled).resizeBitmapArea(8000).maximumColorCount(32).generate()
        val dom = palette.getDominantColor(FaserfEcoAccents.App.accent.toArgb())
        val vib = palette.getVibrantColor(dom)
        val muted = palette.getMutedColor(FaserfDarkColors.Surface2.toArgb())
        val stops = synthesizeMeshStopsArgb(dom, palette.swatches.map { it.rgb to it.population }).map(::Color)
        val bg = ensureContrastBackgroundArgb(
            bgArgb = ((0xFF shl 24) or ((((dom ushr 16) and 0xFF) * 0.18f).toInt() shl 16) or
                ((((dom ushr 8) and 0xFF) * 0.18f).toInt() shl 8) or ((dom and 0xFF) * 0.18f).toInt()),
        )
        val result = FaserfArtworkPalette(
            dominant = Color(dom), vibrant = Color(vib), muted = Color(muted), background = Color(bg),
            onDominant = Color(pickBestForegroundArgb(dom)), onVibrant = Color(pickBestForegroundArgb(vib)),
            meshStops = stops,
        )
        if (!cacheKey.isNullOrBlank()) synchronized(paletteCache) { paletteCache[cacheKey] = result }
        return result
    }
}
