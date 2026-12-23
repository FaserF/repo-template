// SPDX-License-Identifier: MIT
package de.faserf.designsystem.glass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FaserfSkeletonPolicyTest {
    @Test
    fun tvSelectsTonalGlassWithoutLiveBlur() {
        val tier = FaserfGlassTier.selectTier(
            sdkInt = 30,
            isTv = true,
            socModel = "",
            mediaPerformanceClass = 0,
        )
        assertEquals(FaserfGlassTier.TV_TONAL_GLASS, tier)
    }

    @Test
    fun oledOrReduceMotionSelectsZeroBlurTier() {
        assertEquals(
            FaserfGlassTier.OLED_ZERO_BLUR,
            FaserfGlassTier.selectTier(sdkInt = 35, isTv = false, socModel = "tensor g5", oledMode = true),
        )
        assertEquals(
            FaserfGlassTier.OLED_ZERO_BLUR,
            FaserfGlassTier.selectTier(sdkInt = 35, isTv = false, socModel = "tensor g5", reduceMotion = true),
        )
        assertEquals(
            FaserfGlassTier.OLED_ZERO_BLUR,
            FaserfGlassTier.selectTier(sdkInt = 30, isTv = true, powerSave = true),
        )
    }

    @Test
    fun frameGovernorStepsDownOnSlowTvFrames() {
        val gov = FrameTimeGovernor(windowSize = 20, thresholdMs = 18f, initialTier = FaserfGlassTier.TV_TONAL_GLASS)
        repeat(12) { gov.recordFrameMs(38f) }
        assertEquals(FaserfGlassTier.OLED_ZERO_BLUR, gov.currentTier)
        assertTrue(FaserfGlassTier.shouldDowngrade(38f))
    }
}
