// SPDX-License-Identifier: MIT
package de.faserf.wallpaperstyle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MaterialYouTonalEngineTest {

    @Test
    fun generatesAllStylesAndThemes() {
        val seed = 0xFF4C8DF6.toInt()
        for (style in MaterialYouPaletteStyle.entries) {
            for (contrast in MaterialYouContrast.entries) {
                val dark = MaterialYouTonalEngine.generate(seed, darkTheme = true, style = style, contrast = contrast)
                val light = MaterialYouTonalEngine.generate(seed, darkTheme = false, style = style, contrast = contrast)
                assertNotEquals("Dark and light backgrounds must differ for $style/$contrast", dark.background, light.background)
                assertTrue(
                    "Dark primary/onPrimary contrast must be readable for $style/$contrast",
                    MaterialYouTonalEngine.contrastRatio(dark.primary, dark.onPrimary) >= 4.5,
                )
                assertTrue(
                    "Light primary/onPrimary contrast must be readable for $style/$contrast",
                    MaterialYouTonalEngine.contrastRatio(light.primary, light.onPrimary) >= 4.5,
                )
            }
        }
    }

    @Test
    fun contrastRatioIncreasesWithContrastSetting() {
        val seed = 0xFF5FA777.toInt()
        for (darkTheme in listOf(true, false)) {
            val std = MaterialYouTonalEngine.generate(seed, darkTheme, contrast = MaterialYouContrast.STANDARD)
            val med = MaterialYouTonalEngine.generate(seed, darkTheme, contrast = MaterialYouContrast.MEDIUM)
            val high = MaterialYouTonalEngine.generate(seed, darkTheme, contrast = MaterialYouContrast.HIGH)
            val cStd = MaterialYouTonalEngine.contrastRatio(std.onSurface, std.surface)
            val cMed = MaterialYouTonalEngine.contrastRatio(med.onSurface, med.surface)
            val cHigh = MaterialYouTonalEngine.contrastRatio(high.onSurface, high.surface)
            assertTrue("Expected MEDIUM >= STANDARD ($cMed >= $cStd)", cMed >= cStd - 0.01)
            assertTrue("Expected HIGH >= MEDIUM ($cHigh >= $cMed)", cHigh >= cMed - 0.01)
        }
    }

    @Test
    fun jsonCodecRoundTripsConfig() {
        val original = MaterialYouConfig(
            themeMode = MaterialYouThemeMode.DARK,
            colorSource = MaterialYouColorSource.BASIC_COLOR,
            paletteStyle = MaterialYouPaletteStyle.EXPRESSIVE,
            contrast = MaterialYouContrast.HIGH,
            selectedSeedArgb = 0xFFE56B70.toInt(),
            selectedWallpaperSwatchIndex = 2,
            extractedSeeds = listOf(0xFF112233.toInt(), 0xFF445566.toInt(), 0xFF778899.toInt()),
        )
        val decoded = WallpaperStyleJsonCodec.decodeConfig(WallpaperStyleJsonCodec.encodeConfig(original))
        assertEquals(original, decoded)
    }

    @Test
    fun catalogCoversAllCollectionsWithoutDuplicates() {
        val ids = WallpaperCatalogRegistry.entries.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
        for (collection in WallpaperCollectionId.entries) {
            assertTrue("Collection $collection must not be empty", WallpaperCatalogRegistry.byCollection(collection).isNotEmpty())
        }
        assertEquals(8, MaterialYouTonalEngine.CURATED_BASIC_SEEDS.size)
    }
}
