package de.faserf.core

import de.faserf.core.design.ArtworkPaletteExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkPaletteTest {
    @Test
    fun `contrast ratio matches WCAG extremes`() {
        val ratio = ArtworkPaletteExtractor.contrastRatioArgb(0xFFFFFFFF.toInt(), 0xFF000000.toInt())
        assertEquals(21.0, ratio, 0.05)
    }

    @Test
    fun `ensureContrastBackground darkens bright backgrounds for light text`() {
        val bright = 0xFFE5E7EB.toInt()
        val fg = 0xFFF8FAFC.toInt()
        val adjusted = ArtworkPaletteExtractor.ensureContrastBackgroundArgb(bright, fg, 4.5)
        assertTrue(ArtworkPaletteExtractor.contrastRatioArgb(fg, adjusted) >= 4.5)
    }

    @Test
    fun `pickBestForeground chooses dark ink on bright surfaces`() {
        val fg = ArtworkPaletteExtractor.pickBestForegroundArgb(0xFFFDE047.toInt())
        assertEquals(0xFF090A0D.toInt(), fg)
    }
}
