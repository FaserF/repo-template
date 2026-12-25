// SPDX-License-Identifier: MIT
package de.faserf.designsystem

import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.shouldUseLiveBackdropBlur
import de.faserf.designsystem.motion.pressedCornerFactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingPillAndPressMathTest {
    @Test
    fun backdropBlurDisablesOnTvOledPowerSaveOrOptOut() {
        assertTrue(shouldUseLiveBackdropBlur(FaserfGlassTier.ULTRA_LENS, blurEnabled = true, powerSave = false, hasHazeSource = true))
        assertTrue(shouldUseLiveBackdropBlur(FaserfGlassTier.FROST_BLUR, blurEnabled = true, powerSave = false, hasHazeSource = true))
        assertFalse(shouldUseLiveBackdropBlur(FaserfGlassTier.TV_TONAL_GLASS, blurEnabled = true, powerSave = false, hasHazeSource = true))
        assertFalse(shouldUseLiveBackdropBlur(FaserfGlassTier.OLED_ZERO_BLUR, blurEnabled = true, powerSave = false, hasHazeSource = true))
        assertFalse(shouldUseLiveBackdropBlur(FaserfGlassTier.ULTRA_LENS, blurEnabled = false, powerSave = false, hasHazeSource = true))
        assertFalse(shouldUseLiveBackdropBlur(FaserfGlassTier.ULTRA_LENS, blurEnabled = true, powerSave = true, hasHazeSource = true))
        assertFalse(shouldUseLiveBackdropBlur(FaserfGlassTier.ULTRA_LENS, blurEnabled = true, powerSave = false, hasHazeSource = false))
    }

    @Test
    fun pressCornerFactorMorphsLinearlyAndClamps() {
        assertEquals(1.0f, pressedCornerFactor(-0.5f), 0.001f)
        assertEquals(1.0f, pressedCornerFactor(0.0f), 0.001f)
        assertEquals(0.75f, pressedCornerFactor(0.5f), 0.001f)
        assertEquals(0.5f, pressedCornerFactor(1.0f), 0.001f)
        assertEquals(0.5f, pressedCornerFactor(2.0f), 0.001f)
    }
}
