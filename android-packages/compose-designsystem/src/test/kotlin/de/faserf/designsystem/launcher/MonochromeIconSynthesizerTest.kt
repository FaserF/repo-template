// SPDX-License-Identifier: MIT
package de.faserf.designsystem.launcher

import org.junit.Assert.assertTrue
import org.junit.Test

class MonochromeIconSynthesizerTest {
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()
    private val blue = 0xFF0000FF.toInt()
    private val red = 0xFFFF0000.toInt()
    private val greenBg = 0xFF25D366.toInt()

    @Test
    fun opaquePlateWithCenterGlyphExtractsForegroundMask() {
        val w = 32
        val h = 32
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (x in 10..21 && y in 10..21) white else greenBg
        }
        val mask = MonochromeIconSynthesizer.computeForegroundMask(pixels, w, h)
        assertTrue("Center glyph should be lit", mask[16 * w + 16] > 0.7f)
        assertTrue("Outer background plate should be masked out", mask[1 * w + 1] < 0.3f)
    }

    @Test
    fun transparentAdaptiveForegroundUsesAlphaDirectly() {
        val w = 32
        val h = 32
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (x in 12..19 && y in 8..23) red else 0
        }
        val mask = MonochromeIconSynthesizer.computeForegroundMask(pixels, w, h)
        assertTrue(mask[16 * w + 16] > 0.9f)
        assertTrue(mask[2 * w + 2] < 0.1f)
    }

    @Test
    fun colorDistanceDetectsStrongContrast() {
        val d = MonochromeIconSynthesizer.colorDistance(white, black)
        val same = MonochromeIconSynthesizer.colorDistance(blue, blue)
        assertTrue(d > 0.8f)
        assertTrue(same < 0.01f)
    }
}
