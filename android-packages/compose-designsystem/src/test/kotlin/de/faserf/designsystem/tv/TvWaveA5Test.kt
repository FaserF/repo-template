// SPDX-License-Identifier: MIT
package de.faserf.designsystem.tv

import de.faserf.designsystem.glass.FaserfGlassTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvWaveA5Test {
    @Test
    fun `graphics tier classifies TV16 AGSL, blur, stick 60fps, and OLED accurately`() {
        assertEquals(
            TvGraphicsCapabilityTier.TIER_3_TV16_AGSL,
            classifyTvGraphicsTier(sdkInt = 36, totalRamMb = 4096),
        )
        assertEquals(
            TvGraphicsCapabilityTier.TIER_3_TV16_AGSL,
            classifyTvGraphicsTier(sdkInt = 37, totalRamMb = 3584),
        )
        // TV 16 with 3.0 GB RAM drops to TIER_2_BLUR instead of AGSL.
        assertEquals(
            TvGraphicsCapabilityTier.TIER_2_BLUR,
            classifyTvGraphicsTier(sdkInt = 36, totalRamMb = 3072),
        )
        assertEquals(
            TvGraphicsCapabilityTier.TIER_2_BLUR,
            classifyTvGraphicsTier(sdkInt = 34, totalRamMb = 4096),
        )
        // Google TV 11-14 sticks (< 3.0 GB RAM) lock to 60 fps zero-blur tier.
        assertEquals(
            TvGraphicsCapabilityTier.TIER_1_STICK_60FPS,
            classifyTvGraphicsTier(sdkInt = 31, totalRamMb = 2048),
        )
        assertEquals(
            TvGraphicsCapabilityTier.TIER_1_STICK_60FPS,
            classifyTvGraphicsTier(sdkInt = 30, totalRamMb = 4096),
        )
        // Frame pressure forces TIER_1_STICK_60FPS even on TV 16 hardware.
        assertEquals(
            TvGraphicsCapabilityTier.TIER_1_STICK_60FPS,
            classifyTvGraphicsTier(sdkInt = 36, totalRamMb = 6144, isFramePressured = true),
        )
        // OLED always wins over everything else.
        assertEquals(
            TvGraphicsCapabilityTier.TIER_0_OLED_PURE,
            classifyTvGraphicsTier(sdkInt = 36, totalRamMb = 6144, isOledMode = true, isFramePressured = true),
        )
        assertEquals(FaserfGlassTier.ULTRA_LENS, TvGraphicsCapabilityTier.TIER_3_TV16_AGSL.toGlassTier())
        assertEquals(FaserfGlassTier.FROST_BLUR, TvGraphicsCapabilityTier.TIER_2_BLUR.toGlassTier())
        assertEquals(FaserfGlassTier.TV_TONAL_GLASS, TvGraphicsCapabilityTier.TIER_1_STICK_60FPS.toGlassTier())
        assertEquals(FaserfGlassTier.OLED_ZERO_BLUR, TvGraphicsCapabilityTier.TIER_0_OLED_PURE.toGlassTier())

        assertEquals(TvGraphicsCapabilityTier.TIER_3_TV16_AGSL, TvGraphicsCapabilityTier.fromGlassTier(FaserfGlassTier.ULTRA_LENS))
        assertEquals(TvGraphicsCapabilityTier.TIER_2_BLUR, TvGraphicsCapabilityTier.fromGlassTier(FaserfGlassTier.FROST_BLUR))
        assertEquals(TvGraphicsCapabilityTier.TIER_1_STICK_60FPS, TvGraphicsCapabilityTier.fromGlassTier(FaserfGlassTier.TV_TONAL_GLASS))
        assertEquals(TvGraphicsCapabilityTier.TIER_0_OLED_PURE, TvGraphicsCapabilityTier.fromGlassTier(FaserfGlassTier.OLED_ZERO_BLUR))

        assertTrue(TvGraphicsCapabilityTier.TIER_3_TV16_AGSL.supportsBackdropDrift)
        assertTrue(TvGraphicsCapabilityTier.TIER_3_TV16_AGSL.useModulateAlphaCrossfade)
        assertEquals(450, TvGraphicsCapabilityTier.TIER_3_TV16_AGSL.backdropCrossfadeMs)
        assertTrue(TvGraphicsCapabilityTier.TIER_2_BLUR.supportsBackdropDrift)
        assertTrue(TvGraphicsCapabilityTier.TIER_2_BLUR.useModulateAlphaCrossfade)
        assertEquals(350, TvGraphicsCapabilityTier.TIER_2_BLUR.backdropCrossfadeMs)
        assertFalse(TvGraphicsCapabilityTier.TIER_1_STICK_60FPS.supportsBackdropDrift)
        assertFalse(TvGraphicsCapabilityTier.TIER_1_STICK_60FPS.useModulateAlphaCrossfade)
        assertFalse(TvGraphicsCapabilityTier.TIER_1_STICK_60FPS.supportsFocusGlow)
        assertEquals(150, TvGraphicsCapabilityTier.TIER_1_STICK_60FPS.backdropCrossfadeMs)
        assertFalse(TvGraphicsCapabilityTier.TIER_0_OLED_PURE.supportsBackdropDrift)
        assertFalse(TvGraphicsCapabilityTier.TIER_0_OLED_PURE.useModulateAlphaCrossfade)
        assertEquals(0, TvGraphicsCapabilityTier.TIER_0_OLED_PURE.backdropCrossfadeMs)
    }

    @Test
    fun `pip mode resolves native system PiP on qualified TV 14+ and dock fallback otherwise`() {
        assertEquals(
            TvPipMode.NATIVE_SYSTEM_PIP,
            resolveTvPipMode(sdkInt = 34, hasSystemPipFeature = true),
        )
        assertEquals(
            TvPipMode.NATIVE_SYSTEM_PIP,
            resolveTvPipMode(sdkInt = 36, hasSystemPipFeature = true),
        )
        // Google TV 11-13 falls back to in-app D-pad corner dock.
        assertEquals(
            TvPipMode.IN_APP_CORNER_DOCK,
            resolveTvPipMode(sdkInt = 33, hasSystemPipFeature = true),
        )
        assertEquals(
            TvPipMode.IN_APP_CORNER_DOCK,
            resolveTvPipMode(sdkInt = 36, hasSystemPipFeature = false),
        )
        assertEquals(
            TvPipMode.IN_APP_CORNER_DOCK,
            resolveTvPipMode(sdkInt = 36, hasSystemPipFeature = true, isLowRamDevice = true),
        )
        assertEquals(
            TvPipMode.IN_APP_CORNER_DOCK,
            resolveTvPipMode(sdkInt = 36, hasSystemPipFeature = true, userPrefersInAppDock = true),
        )
    }

    @Test
    fun `pip corner cycles clockwise through all four corners`() {
        assertEquals(TvPipCorner.BOTTOM_RIGHT, TvPipCorner.TOP_RIGHT.next())
        assertEquals(TvPipCorner.BOTTOM_LEFT, TvPipCorner.BOTTOM_RIGHT.next())
        assertEquals(TvPipCorner.TOP_LEFT, TvPipCorner.BOTTOM_LEFT.next())
        assertEquals(TvPipCorner.TOP_RIGHT, TvPipCorner.TOP_LEFT.next())
    }

    @Test
    fun `display quality parses HDR formats and probes media quality API version`() {
        assertFalse(isMediaQualityApiAvailable(sdkInt = 35, hasSystemService = true))
        assertFalse(isMediaQualityApiAvailable(sdkInt = 36, hasSystemService = false))
        assertTrue(isMediaQualityApiAvailable(sdkInt = 36, hasSystemService = true))

        val formats = parseHdrTypes(intArrayOf(1, 2, 3, 4, 99))
        assertEquals(
            setOf(
                TvHdrFormat.DOLBY_VISION,
                TvHdrFormat.HDR10,
                TvHdrFormat.HLG,
                TvHdrFormat.HDR10_PLUS,
            ),
            formats,
        )
    }

    @Test
    fun `selectBestDisplayMode matches cinema and broadcast refresh rates with seamless preference`() {
        val modes = listOf(
            TvDisplayModeInfo(modeId = 1, width = 3840, height = 2160, refreshRateHz = 60.0f, supportsSeamless = true),
            TvDisplayModeInfo(modeId = 2, width = 3840, height = 2160, refreshRateHz = 59.94f, supportsSeamless = true),
            TvDisplayModeInfo(modeId = 3, width = 3840, height = 2160, refreshRateHz = 50.0f, supportsSeamless = false),
            TvDisplayModeInfo(modeId = 4, width = 3840, height = 2160, refreshRateHz = 50.0f, supportsSeamless = true),
            TvDisplayModeInfo(modeId = 5, width = 3840, height = 2160, refreshRateHz = 24.0f, supportsSeamless = false),
            TvDisplayModeInfo(modeId = 6, width = 3840, height = 2160, refreshRateHz = 24.0f, supportsSeamless = true),
            TvDisplayModeInfo(modeId = 7, width = 3840, height = 2160, refreshRateHz = 23.976f, supportsSeamless = true),
            TvDisplayModeInfo(modeId = 8, width = 3840, height = 2160, refreshRateHz = 25.0f, supportsSeamless = true),
            TvDisplayModeInfo(modeId = 9, width = 3840, height = 2160, refreshRateHz = 29.97f, supportsSeamless = true),
        )

        assertNull(selectBestDisplayMode(emptyList(), targetFps = 23.976f))
        assertEquals(7, selectBestDisplayMode(modes, targetFps = 23.976f, preferSeamless = true)?.modeId)
        assertEquals(6, selectBestDisplayMode(modes, targetFps = 24.0f, preferSeamless = true)?.modeId)
        assertEquals(8, selectBestDisplayMode(modes, targetFps = 25.0f, preferSeamless = true)?.modeId)
        assertEquals(9, selectBestDisplayMode(modes, targetFps = 29.97f, preferSeamless = true)?.modeId)
        assertEquals(4, selectBestDisplayMode(modes, targetFps = 50.0f, preferSeamless = true)?.modeId)
        assertEquals(2, selectBestDisplayMode(modes, targetFps = 59.94f, preferSeamless = true)?.modeId)
        assertEquals(1, selectBestDisplayMode(modes, targetFps = 60.0f, preferSeamless = true)?.modeId)

        // Integer multiple fallback when native 23.976 mode is absent (matches 119.88 Hz cleanly).
        val highRefreshOnly = listOf(
            TvDisplayModeInfo(modeId = 10, width = 3840, height = 2160, refreshRateHz = 60.0f, supportsSeamless = true),
            TvDisplayModeInfo(modeId = 11, width = 3840, height = 2160, refreshRateHz = 119.88f, supportsSeamless = true),
        )
        assertEquals(11, selectBestDisplayMode(highRefreshOnly, targetFps = 23.976f)?.modeId)
    }
}
