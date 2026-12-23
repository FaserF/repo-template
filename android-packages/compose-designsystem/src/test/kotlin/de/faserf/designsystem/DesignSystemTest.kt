package de.faserf.designsystem

import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.FrameTimeGovernor
import de.faserf.designsystem.motion.FlingSettle
import de.faserf.designsystem.palette.ArtworkPaletteExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesignSystemTest {
    @Test
    fun `palette enforces WCAG contrast and greyscale fallback`() {
        assertEquals(21.0, ArtworkPaletteExtractor.contrastRatioArgb(0xFFFFFFFF.toInt(), 0xFF000000.toInt()), 0.05)
        val adjusted = ArtworkPaletteExtractor.ensureContrastBackgroundArgb(0xFFE5E7EB.toInt(), 0xFFF8FAFC.toInt(), 4.5)
        assertTrue(ArtworkPaletteExtractor.contrastRatioArgb(0xFFF8FAFC.toInt(), adjusted) >= 4.5)
        assertTrue(ArtworkPaletteExtractor.isNearGrayHsv(0.05f, 0.5f))
        assertEquals(6, ArtworkPaletteExtractor.neutralGrayStopsArgb(0.10f).size)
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
    fun `fling settle cancels travel below 2dp`() {
        assertTrue(FlingSettle.shouldCancelTail(1.5f, 2f))
        assertFalse(FlingSettle.shouldCancelTail(5f, 2f))
    }
}
