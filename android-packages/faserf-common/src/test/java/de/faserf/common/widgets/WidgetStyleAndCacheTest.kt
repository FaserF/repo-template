// SPDX-License-Identifier: MIT
package de.faserf.common.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class WidgetStyleAndCacheTest {
    @Test
    fun tileConfigCodecHandlesEmptyAndRoundTrips() {
        val empty = WidgetTileConfigCodec.decode("{}")
        assertTrue(empty.visual.isEmpty())
        assertEquals(0, empty.stack.entries.size)

        val original = WidgetTileConfig(
            visual = WidgetVisualOverride(
                surfaceStyle = WidgetSurfaceStyle.TONAL,
                shapePreset = WidgetShapePreset.SQUIRCLE,
                density = WidgetDensity.RICH,
                accentMode = WidgetAccentMode.CUSTOM_HEX,
                customAccentHex = "#22D3EE",
                containerAlpha = 0.82f,
                showHeader = true,
                showQuickActions = false,
            ),
            data = WidgetDataBinding(
                weatherLocationName = "Munich",
                weatherLat = 48.137,
                weatherLon = 11.576,
                transitStation = "Marienplatz",
                transitWalkMinutes = 6,
                haEntityIds = listOf("light.living", "sensor.power"),
                customApiUrl = "https://example.org/kpi.json",
                customApiJsonPath = "data.power.watts",
                customApiLabel = "Solar",
                customApiUnit = "W",
                refreshIntervalMinutes = 5,
                tapBehavior = WidgetTapBehavior.REFRESH_INLINE,
            ),
            stack = WidgetStackConfig(
                entries = listOf(
                    WidgetStackEntry("WEATHER", "Home Weather"),
                    WidgetStackEntry("DBF_DEPARTURES", "Commute"),
                ),
                smartRotate = true,
                activeIndex = 1,
            ),
        )
        val encoded = WidgetTileConfigCodec.encode(original)
        val decoded = WidgetTileConfigCodec.decode(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun globalThemePresetAndOverrideResolveCorrectly() {
        val global = GlobalWidgetThemeConfig.forPreset(GlobalWidgetThemePreset.LIQUID_GLASS_MODERN)
        val encoded = WidgetTileConfigCodec.encodeGlobalTheme(global)
        assertEquals(global, WidgetTileConfigCodec.decodeGlobalTheme(encoded))

        val resolved = WidgetVisualOverride(surfaceStyle = WidgetSurfaceStyle.CLEAR, containerAlpha = 0.3f).resolve(global)
        assertEquals(WidgetSurfaceStyle.CLEAR, resolved.surfaceStyle)
        assertEquals(0.3f, resolved.containerAlpha, 0.001f)
        assertEquals(global.shapePreset, resolved.shapePreset)
    }

    @Test
    fun presentationPolicyComputesSizeClassFreshnessAndCompactTitle() {
        assertEquals(WidgetSizeClass.NARROW_COMPACT, WidgetPresentationPolicy.resolveSizeClass(140, 88))
        assertEquals(WidgetSizeClass.HERO, WidgetPresentationPolicy.resolveSizeClass(340, 180))
        assertEquals(WidgetSizeClass.WIDE_COMPACT, WidgetPresentationPolicy.resolveSizeClass(280, 92))

        assertEquals("Zorneding", WidgetPresentationPolicy.compactTitleForWidth("Zorneding via Munich East", 150))
        assertEquals("Ebersberg", WidgetPresentationPolicy.compactTitleForWidth("Ebersberg, Bahnhof", 160))
        assertEquals("Ebersberg, Bahnhof", WidgetPresentationPolicy.compactTitleForWidth("Ebersberg, Bahnhof", 260))

        assertEquals(WidgetFreshnessState.NEVER_FETCHED, WidgetPresentationPolicy.freshnessState(0L, 1000L))
        assertEquals(WidgetFreshnessState.LIVE, WidgetPresentationPolicy.freshnessState(900_000L, 960_000L))
        assertEquals(WidgetFreshnessState.CACHED_FRESH, WidgetPresentationPolicy.freshnessState(900_000L, 960_000L, cachedFallback = true))
        assertEquals(WidgetFreshnessState.CACHED_STALE, WidgetPresentationPolicy.freshnessState(0L + 1_000L, 900_000L))
    }

    @Test
    fun structuredCacheSanitizesKeysAndPersistsAtomically() {
        val k1 = WidgetStructuredCache.sanitizeKey("München Hbf / Ost")
        val k2 = WidgetStructuredCache.sanitizeKey("Ebersberg (Obb.)")
        assertNotEquals(k1, k2)
        assertTrue(k1.matches(Regex("[a-z0-9_]+")))

        val dir = Files.createTempDirectory("widget-cache-test").toFile()
        try {
            val file = File(dir, "$k1.json")
            WidgetStructuredCache.saveToFile(file, """{"temp":12}""", updatedAtMs = 42_000L)
            val loaded = WidgetStructuredCache.loadFromFile(file)
            assertEquals("""{"temp":12}""", loaded?.payloadJson)
            assertEquals(42_000L, loaded?.updatedAtEpochMs)
        } finally {
            dir.deleteRecursively()
        }
    }
}
