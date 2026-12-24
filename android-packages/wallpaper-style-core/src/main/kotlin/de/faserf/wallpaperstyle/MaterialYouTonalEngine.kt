// SPDX-License-Identifier: MIT
package de.faserf.wallpaperstyle

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure-Kotlin Material You tonal palette generator inspired by Material Color Utilities.
 * Works identically on Android Phone, Android TV, and Windows/Linux/macOS Desktop.
 */
object MaterialYouTonalEngine {

    val CURATED_BASIC_SEEDS: List<BasicColorSeed> = listOf(
        BasicColorSeed("pixel_blue", "Pixel Blue", 0xFF4C8DF6.toInt()),
        BasicColorSeed("sage_green", "Sage Green", 0xFF5FA777.toInt()),
        BasicColorSeed("lavender", "Lavender", 0xFF9B7EDE.toInt()),
        BasicColorSeed("coral_rose", "Coral Rose", 0xFFE56B70.toInt()),
        BasicColorSeed("amber_gold", "Amber Gold", 0xFFE6A23C.toInt()),
        BasicColorSeed("ocean_teal", "Ocean Teal", 0xFF2FA8A8.toInt()),
        BasicColorSeed("crimson_berry", "Crimson Berry", 0xFFD94E78.toInt()),
        BasicColorSeed("slate_mono", "Slate Mono", 0xFF7B8794.toInt()),
    )

    const val DEFAULT_SEED_ARGB: Int = 0xFF4C8DF6.toInt()

    fun resolveSeedArgb(config: MaterialYouConfig): Int = when (config.colorSource) {
        MaterialYouColorSource.BASIC_COLOR -> config.selectedSeedArgb
        MaterialYouColorSource.WALLPAPER_EXTRACT -> {
            config.extractedSeeds.getOrNull(config.selectedWallpaperSwatchIndex)
                ?: config.extractedSeeds.firstOrNull()
                ?: config.selectedSeedArgb
        }
        MaterialYouColorSource.SYSTEM_DYNAMIC -> {
            config.extractedSeeds.firstOrNull() ?: config.selectedSeedArgb
        }
    }

    fun generate(
        seedArgb: Int,
        darkTheme: Boolean,
        style: MaterialYouPaletteStyle = MaterialYouPaletteStyle.TONAL_SPOT,
        contrast: MaterialYouContrast = MaterialYouContrast.STANDARD,
    ): MonetPaletteArgb {
        val hsl = rgbToHsl(seedArgb)
        val baseHue = hsl[0]
        val baseSat = hsl[1].coerceIn(0.08, 0.90)

        val (pSat, sHue, sSat, tHue, tSat, nSat) = when (style) {
            MaterialYouPaletteStyle.TONAL_SPOT -> StyleSpec(
                pSat = baseSat.coerceIn(0.32, 0.68),
                sHue = wrapHue(baseHue),
                sSat = (baseSat * 0.42).coerceIn(0.12, 0.34),
                tHue = wrapHue(baseHue + 52.0),
                tSat = (baseSat * 0.56).coerceIn(0.20, 0.46),
                nSat = (baseSat * 0.14).coerceIn(0.04, 0.12),
            )
            MaterialYouPaletteStyle.VIBRANT -> StyleSpec(
                pSat = baseSat.coerceIn(0.55, 0.92),
                sHue = wrapHue(baseHue + 18.0),
                sSat = (baseSat * 0.65).coerceIn(0.26, 0.58),
                tHue = wrapHue(baseHue + 96.0),
                tSat = (baseSat * 0.78).coerceIn(0.35, 0.72),
                nSat = (baseSat * 0.18).coerceIn(0.05, 0.16),
            )
            MaterialYouPaletteStyle.EXPRESSIVE -> StyleSpec(
                pSat = baseSat.coerceIn(0.46, 0.84),
                sHue = wrapHue(baseHue + 120.0),
                sSat = (baseSat * 0.55).coerceIn(0.22, 0.48),
                tHue = wrapHue(baseHue - 105.0),
                tSat = (baseSat * 0.66).coerceIn(0.28, 0.60),
                nSat = (baseSat * 0.22).coerceIn(0.06, 0.18),
            )
            MaterialYouPaletteStyle.MONOCHROME -> StyleSpec(
                pSat = 0.02,
                sHue = baseHue,
                sSat = 0.01,
                tHue = baseHue,
                tSat = 0.03,
                nSat = 0.01,
            )
        }

        val c = contrast.delta
        val nvSat = (nSat * 1.45).coerceIn(0.02, 0.22)

        return if (darkTheme) {
            val primary = tone(baseHue, pSat, (0.78 + c * 0.55).coerceAtMost(0.95))
            val onPrimary = tone(baseHue, pSat, (0.16 - c * 0.45).coerceAtLeast(0.04))
            val primaryContainer = tone(baseHue, pSat, (0.28 - c * 0.30).coerceAtLeast(0.18))
            val onPrimaryContainer = tone(baseHue, pSat, (0.91 + c * 0.40).coerceAtMost(0.99))
            val secondary = tone(sHue, sSat, (0.77 + c * 0.50).coerceAtMost(0.94))
            val onSecondary = tone(sHue, sSat, (0.16 - c * 0.40).coerceAtLeast(0.05))
            val secondaryContainer = tone(sHue, sSat, (0.26 - c * 0.25).coerceAtLeast(0.16))
            val onSecondaryContainer = tone(sHue, sSat, (0.90 + c * 0.40).coerceAtMost(0.98))
            val tertiary = tone(tHue, tSat, (0.79 + c * 0.45).coerceAtMost(0.95))
            val onTertiary = tone(tHue, tSat, (0.17 - c * 0.40).coerceAtLeast(0.05))
            val tertiaryContainer = tone(tHue, tSat, (0.29 - c * 0.25).coerceAtLeast(0.19))
            val onTertiaryContainer = tone(tHue, tSat, (0.92 + c * 0.35).coerceAtMost(0.99))
            val bgTone = (0.06 - c * 0.16).coerceAtLeast(0.02)
            val background = tone(baseHue, nSat, bgTone)
            val onBackground = tone(baseHue, nSat, (0.91 + c * 0.42).coerceAtMost(0.99))
            val surface = tone(baseHue, nSat, bgTone)
            val onSurface = onBackground
            val surfaceVariant = tone(baseHue, nvSat, (0.22 - c * 0.15).coerceAtLeast(0.16))
            val onSurfaceVariant = tone(baseHue, nvSat, (0.76 + c * 0.55).coerceAtMost(0.93))
            MonetPaletteArgb(
                primary = primary,
                onPrimary = onPrimary,
                primaryContainer = primaryContainer,
                onPrimaryContainer = onPrimaryContainer,
                secondary = secondary,
                onSecondary = onSecondary,
                secondaryContainer = secondaryContainer,
                onSecondaryContainer = onSecondaryContainer,
                tertiary = tertiary,
                onTertiary = onTertiary,
                tertiaryContainer = tertiaryContainer,
                onTertiaryContainer = onTertiaryContainer,
                background = background,
                onBackground = onBackground,
                surface = surface,
                onSurface = onSurface,
                surfaceVariant = surfaceVariant,
                onSurfaceVariant = onSurfaceVariant,
                surfaceContainerLowest = tone(baseHue, nSat, (0.03 - c * 0.10).coerceAtLeast(0.01)),
                surfaceContainerLow = tone(baseHue, nSat, (0.09 - c * 0.10).coerceAtLeast(0.06)),
                surfaceContainer = tone(baseHue, nSat, (0.12 - c * 0.08).coerceAtLeast(0.09)),
                surfaceContainerHigh = tone(baseHue, nSat, (0.16 - c * 0.05).coerceAtLeast(0.13)),
                surfaceContainerHighest = tone(baseHue, nSat, (0.21 - c * 0.04).coerceAtLeast(0.18)),
                inverseSurface = tone(baseHue, nSat, (0.90 + c * 0.35).coerceAtMost(0.98)),
                inverseOnSurface = tone(baseHue, nSat, (0.14 - c * 0.30).coerceAtLeast(0.05)),
                outline = tone(baseHue, nvSat, (0.56 + c * 0.60).coerceAtMost(0.76)),
                outlineVariant = tone(baseHue, nvSat, (0.28 + c * 0.35).coerceAtMost(0.42)),
                scrim = 0xFF000000.toInt(),
            )
        } else {
            val primary = tone(baseHue, pSat, (0.40 - c * 0.72).coerceAtLeast(0.18))
            val onPrimary = tone(baseHue, pSat, (0.98 + c * 0.10).coerceAtMost(1.0))
            val primaryContainer = tone(baseHue, pSat, (0.89 - c * 0.18).coerceAtLeast(0.80))
            val onPrimaryContainer = tone(baseHue, pSat, (0.14 - c * 0.40).coerceAtLeast(0.03))
            val secondary = tone(sHue, sSat, (0.40 - c * 0.65).coerceAtLeast(0.20))
            val onSecondary = tone(sHue, sSat, 0.99)
            val secondaryContainer = tone(sHue, sSat, (0.90 - c * 0.18).coerceAtLeast(0.81))
            val onSecondaryContainer = tone(sHue, sSat, (0.15 - c * 0.40).coerceAtLeast(0.04))
            val tertiary = tone(tHue, tSat, (0.39 - c * 0.65).coerceAtLeast(0.19))
            val onTertiary = tone(tHue, tSat, 0.99)
            val tertiaryContainer = tone(tHue, tSat, (0.90 - c * 0.15).coerceAtLeast(0.82))
            val onTertiaryContainer = tone(tHue, tSat, (0.15 - c * 0.40).coerceAtLeast(0.04))
            val bgTone = (0.97 + c * 0.16).coerceAtMost(0.995)
            val background = tone(baseHue, nSat, bgTone)
            val onBackground = tone(baseHue, nSat, (0.11 - c * 0.35).coerceAtLeast(0.02))
            val surface = tone(baseHue, nSat, bgTone)
            val onSurface = onBackground
            val surfaceVariant = tone(baseHue, nvSat, (0.90 - c * 0.10).coerceAtLeast(0.84))
            val onSurfaceVariant = tone(baseHue, nvSat, (0.32 - c * 0.65).coerceAtLeast(0.14))
            MonetPaletteArgb(
                primary = primary,
                onPrimary = onPrimary,
                primaryContainer = primaryContainer,
                onPrimaryContainer = onPrimaryContainer,
                secondary = secondary,
                onSecondary = onSecondary,
                secondaryContainer = secondaryContainer,
                onSecondaryContainer = onSecondaryContainer,
                tertiary = tertiary,
                onTertiary = onTertiary,
                tertiaryContainer = tertiaryContainer,
                onTertiaryContainer = onTertiaryContainer,
                background = background,
                onBackground = onBackground,
                surface = surface,
                onSurface = onSurface,
                surfaceVariant = surfaceVariant,
                onSurfaceVariant = onSurfaceVariant,
                surfaceContainerLowest = 0xFFFFFFFF.toInt(),
                surfaceContainerLow = tone(baseHue, nSat, (0.955 + c * 0.10).coerceAtMost(0.99)),
                surfaceContainer = tone(baseHue, nSat, (0.935 + c * 0.08).coerceAtMost(0.975)),
                surfaceContainerHigh = tone(baseHue, nSat, (0.910 + c * 0.05).coerceAtMost(0.955)),
                surfaceContainerHighest = tone(baseHue, nSat, (0.880 + c * 0.02).coerceAtMost(0.93)),
                inverseSurface = tone(baseHue, nSat, (0.18 - c * 0.30).coerceAtLeast(0.08)),
                inverseOnSurface = tone(baseHue, nSat, 0.96),
                outline = tone(baseHue, nvSat, (0.48 - c * 0.60).coerceAtLeast(0.24)),
                outlineVariant = tone(baseHue, nvSat, (0.78 - c * 0.45).coerceAtLeast(0.58)),
                scrim = 0xFF000000.toInt(),
            )
        }
    }

    /** WCAG 2.1 contrast ratio between two opaque ARGB colors (1.0 .. 21.0). */
    fun contrastRatio(fgArgb: Int, bgArgb: Int): Double {
        val l1 = relativeLuminance(fgArgb)
        val l2 = relativeLuminance(bgArgb)
        val bright = max(l1, l2)
        val dark = min(l1, l2)
        return (bright + 0.05) / (dark + 0.05)
    }

    private fun relativeLuminance(argb: Int): Double {
        fun channel(v: Int): Double {
            val s = (v and 0xFF) / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(argb ushr 16) + 0.7152 * channel(argb ushr 8) + 0.0722 * channel(argb)
    }

    private fun tone(hueDeg: Double, sat: Double, lightness: Double): Int =
        hslToArgb(wrapHue(hueDeg), sat.coerceIn(0.0, 1.0), lightness.coerceIn(0.0, 1.0))

    private fun wrapHue(h: Double): Double = ((h % 360.0) + 360.0) % 360.0

    private fun rgbToHsl(argb: Int): DoubleArray {
        val r = ((argb ushr 16) and 0xFF) / 255.0
        val g = ((argb ushr 8) and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0
        val maxV = max(r, max(g, b))
        val minV = min(r, min(g, b))
        val l = (maxV + minV) / 2.0
        val d = maxV - minV
        if (d < 1e-6) return doubleArrayOf(0.0, 0.0, l)
        val s = if (l > 0.5) d / (2.0 - maxV - minV) else d / (maxV + minV)
        val h = when (maxV) {
            r -> ((g - b) / d + (if (g < b) 6.0 else 0.0)) * 60.0
            g -> ((b - r) / d + 2.0) * 60.0
            else -> ((r - g) / d + 4.0) * 60.0
        }
        return doubleArrayOf(wrapHue(h), s, l)
    }

    private fun hslToArgb(hDeg: Double, s: Double, l: Double): Int {
        val c = (1.0 - abs(2.0 * l - 1.0)) * s
        val x = c * (1.0 - abs((hDeg / 60.0) % 2.0 - 1.0))
        val m = l - c / 2.0
        val (r1, g1, b1) = when {
            hDeg < 60.0 -> Triple(c, x, 0.0)
            hDeg < 120.0 -> Triple(x, c, 0.0)
            hDeg < 180.0 -> Triple(0.0, c, x)
            hDeg < 240.0 -> Triple(0.0, x, c)
            hDeg < 300.0 -> Triple(x, 0.0, c)
            else -> Triple(c, 0.0, x)
        }
        val r = ((r1 + m) * 255.0).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255.0).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255.0).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private data class StyleSpec(
        val pSat: Double,
        val sHue: Double,
        val sSat: Double,
        val tHue: Double,
        val tSat: Double,
        val nSat: Double,
    )
}

/** Shared JSON codec for cross-device Wallpaper & Material You backup/sync. */
object WallpaperStyleJsonCodec {
    fun encodeConfig(config: MaterialYouConfig): JSONObject = JSONObject()
        .put("themeMode", config.themeMode.name)
        .put("colorSource", config.colorSource.name)
        .put("paletteStyle", config.paletteStyle.name)
        .put("contrast", config.contrast.name)
        .put("selectedSeedArgb", config.selectedSeedArgb)
        .put("selectedWallpaperSwatchIndex", config.selectedWallpaperSwatchIndex)
        .put("extractedSeeds", JSONArray(config.extractedSeeds))

    fun decodeConfig(json: JSONObject): MaterialYouConfig {
        val seeds = mutableListOf<Int>()
        val arr = json.optJSONArray("extractedSeeds")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                seeds.add(arr.optInt(i))
            }
        }
        return MaterialYouConfig(
            themeMode = parseEnum(json.optString("themeMode"), MaterialYouThemeMode.SYSTEM),
            colorSource = parseEnum(json.optString("colorSource"), MaterialYouColorSource.WALLPAPER_EXTRACT),
            paletteStyle = parseEnum(json.optString("paletteStyle"), MaterialYouPaletteStyle.TONAL_SPOT),
            contrast = parseEnum(json.optString("contrast"), MaterialYouContrast.STANDARD),
            selectedSeedArgb = json.optInt("selectedSeedArgb", MaterialYouTonalEngine.DEFAULT_SEED_ARGB),
            selectedWallpaperSwatchIndex = json.optInt("selectedWallpaperSwatchIndex", 0).coerceAtLeast(0),
            extractedSeeds = seeds,
        )
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String, fallback: T): T =
        enumValues<T>().firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: fallback
}
