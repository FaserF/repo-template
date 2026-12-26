package de.faserf.designsystem

import de.faserf.designsystem.components.NavBarRepulsionMath
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.FrameTimeGovernor
import de.faserf.designsystem.glass.TvSeedPalette
import de.faserf.designsystem.glass.UltraLensDepthRamp
import de.faserf.designsystem.lyrics.LyricLine
import de.faserf.designsystem.lyrics.LyricLinePhase
import de.faserf.designsystem.lyrics.LyricPhaseResolver
import de.faserf.designsystem.lyrics.LyricShareAspect
import de.faserf.designsystem.lyrics.LyricShareCardSpec
import de.faserf.designsystem.motion.FlingSettle
import de.faserf.designsystem.motion.ParallaxSensorState
import de.faserf.designsystem.motion.PlaybackProgressClock
import de.faserf.designsystem.palette.ArtworkPaletteExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesignSystemTest {
    @Test
    fun `palette enforces WCAG contrast, HSV similarity, and 6-stop mesh synthesis`() {
        assertEquals(21.0, ArtworkPaletteExtractor.contrastRatioArgb(0xFFFFFFFF.toInt(), 0xFF000000.toInt()), 0.05)
        val adjusted = ArtworkPaletteExtractor.ensureContrastBackgroundArgb(0xFFE5E7EB.toInt(), 0xFFF8FAFC.toInt(), 4.5)
        assertTrue(ArtworkPaletteExtractor.contrastRatioArgb(0xFFF8FAFC.toInt(), adjusted) >= 4.5)
        assertTrue(ArtworkPaletteExtractor.isNearGrayHsv(0.05f, 0.5f))
        assertEquals(6, ArtworkPaletteExtractor.neutralGrayStopsArgb(0.10f).size)

        val hsv = ArtworkPaletteExtractor.argbToHsv(0xFF1D4ED8.toInt())
        val roundTrip = ArtworkPaletteExtractor.hsvToArgb(hsv[0], hsv[1], hsv[2])
        assertTrue(ArtworkPaletteExtractor.isSimilarArgb(0xFF1D4ED8.toInt(), roundTrip))

        val stops = ArtworkPaletteExtractor.synthesizeMeshStopsArgb(
            dominantArgb = 0xFF1D4ED8.toInt(),
            populationSwatches = listOf(0xFF1D4ED8.toInt() to 400, 0xFF1E4FD9.toInt() to 300),
        )
        assertEquals(6, stops.size)
    }

    @Test
    fun `glass tier detection and depth ramp follow Wave 6A hardware rules`() {
        assertEquals(
            FaserfGlassTier.ULTRA_LENS,
            FaserfGlassTier.selectTier(sdkInt = 35, isTv = false, socModel = "SM8650"),
        )
        assertEquals(
            FaserfGlassTier.TV_TONAL_GLASS,
            FaserfGlassTier.selectTier(sdkInt = 35, isTv = true, socModel = "SM8650"),
        )
        assertEquals(
            FaserfGlassTier.OLED_ZERO_BLUR,
            FaserfGlassTier.selectTier(sdkInt = 35, isTv = false, socModel = "SM8650", powerSave = true),
        )
        val params = UltraLensDepthRamp.resolve(depthDp = 200f, pressProgress = 1f)
        assertEquals(0.33f, params.scale, 0.001f)
        assertEquals(14f, params.blurDp, 0.01f)
        assertEquals(0.35f, params.pressBulge, 0.01f)
        assertEquals(11, TvSeedPalette.pairs.size)
    }

    @Test
    fun `frame governor downgrades when rolling p95 exceeds 18ms`() {
        val gov = FrameTimeGovernor(windowSize = 40, thresholdMs = 18f, initialTier = FaserfGlassTier.FROST_BLUR)
        repeat(25) { gov.recordFrameMs(22f) }
        assertEquals(FaserfGlassTier.TV_TONAL_GLASS, gov.currentTier)
        repeat(25) { gov.recordFrameMs(24f) }
        assertEquals(FaserfGlassTier.OLED_ZERO_BLUR, gov.currentTier)
    }

    @Test
    fun `playback clock extrapolates without Android SystemClock and fling settles under 2dp`() {
        var now = 1_000L
        val clock = PlaybackProgressClock(uptimeProvider = { now })
        clock.update(positionMs = 10_000L, durationMs = 100_000L, isPlaying = true, playbackSpeed = 1f)
        now = 11_000L
        assertEquals(20_000L, clock.currentPositionMs())
        assertEquals(0.20f, clock.fraction(), 0.001f)
        assertTrue(FlingSettle.shouldCancelTail(1.5f, 2f))
        assertFalse(FlingSettle.shouldCancelTail(5f, 2f))
        assertEquals(NavBarRepulsionMath.REPULSION_SCALE, NavBarRepulsionMath.itemScale(1, 0, true), 0.001f)
        val parallax = ParallaxSensorState()
        parallax.ingestSample(9.81f, 0f)
        assertEquals(0.30f, parallax.tiltX, 0.01f)
    }

    @Test
    fun `lyric phase resolver gates redraws and clamps share cards`() {
        val l1 = LyricLine(startMs = 0L, endMs = 3_000L, text = "One")
        val l2 = LyricLine(startMs = 9_000L, endMs = 12_000L, text = "Two")
        assertEquals(LyricLinePhase.BEFORE, LyricPhaseResolver.phaseOf(l2, 4_000L))
        assertEquals(LyricLinePhase.MOVING, LyricPhaseResolver.phaseOf(l1, 1_500L))
        assertEquals(LyricLinePhase.AFTER, LyricPhaseResolver.phaseOf(l1, 4_000L))
        assertTrue(LyricPhaseResolver.isInstrumentalGap(l1, l2, 5_000L))
        assertEquals(0.5f, LyricPhaseResolver.lineProgress(l1, 1_500L), 0.001f)

        val spec = LyricShareCardSpec("Song", "Artist", (1..10).map { "L$it" }, LyricShareAspect.STORY_9_16)
        assertEquals(6, spec.clampedLines().size)
        assertEquals(1080, spec.aspect.widthPx)
        assertEquals(1920, spec.aspect.heightPx)
    }

    @Test
    fun `typography uses Android system sans-serif with tabular numerals`() {
        assertEquals(
            androidx.compose.ui.text.font.FontFamily.SansSerif,
            de.faserf.designsystem.tokens.FaserfSansFontFamily,
        )
        assertEquals(
            androidx.compose.ui.text.font.FontFamily.SansSerif,
            de.faserf.designsystem.tokens.FaserfTypography.bodyMedium.fontFamily,
        )
        assertEquals("tnum", de.faserf.designsystem.tokens.FaserfTypography.bodyMedium.fontFeatureSettings)
        assertEquals("tnum", de.faserf.designsystem.tokens.faserfTypography(largeText = true).displayLarge.fontFeatureSettings)
    }
}
