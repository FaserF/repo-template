// SPDX-License-Identifier: MIT
package de.faserf.tokens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FaserfSpatialTokensTest {
    @Test
    fun `fromWire parses known aliases and defaults to subtle`() {
        assertEquals(SpatialDepthMode.OFF, SpatialDepthMode.fromWire("off"))
        assertEquals(SpatialDepthMode.OFF, SpatialDepthMode.fromWire("NONE"))
        assertEquals(SpatialDepthMode.OFF, SpatialDepthMode.fromWire("0"))
        assertEquals(SpatialDepthMode.CINEMA, SpatialDepthMode.fromWire("cinema"))
        assertEquals(SpatialDepthMode.CINEMA, SpatialDepthMode.fromWire("cinematic"))
        assertEquals(SpatialDepthMode.SUBTLE, SpatialDepthMode.fromWire("subtle"))
        assertEquals(SpatialDepthMode.SUBTLE, SpatialDepthMode.fromWire(null))
        assertEquals(SpatialDepthMode.SUBTLE, SpatialDepthMode.fromWire("unknown"))
    }

    @Test
    fun `resolveEffectiveIntensity flattens on off oled reducedMotion nightClock and deepSave`() {
        assertEquals(0f, FaserfSpatialTokens.resolveEffectiveIntensity(SpatialDepthMode.OFF), 0.0001f)
        assertEquals(0f, FaserfSpatialTokens.resolveEffectiveIntensity(SpatialDepthMode.CINEMA, isOled = true), 0.0001f)
        assertEquals(0f, FaserfSpatialTokens.resolveEffectiveIntensity(SpatialDepthMode.SUBTLE, reducedMotion = true), 0.0001f)
        assertEquals(0f, FaserfSpatialTokens.resolveEffectiveIntensity(SpatialDepthMode.CINEMA, isNightClock = true), 0.0001f)
        assertEquals(0f, FaserfSpatialTokens.resolveEffectiveIntensity(SpatialDepthMode.SUBTLE, deepPowerSave = true), 0.0001f)
    }

    @Test
    fun `resolveEffectiveIntensity smoothly ramps down across dim threshold`() {
        assertEquals(1f, FaserfSpatialTokens.resolveEffectiveIntensity(SpatialDepthMode.SUBTLE, dimFactor = 1.0f), 0.0001f)
        assertEquals(1f, FaserfSpatialTokens.resolveEffectiveIntensity(SpatialDepthMode.SUBTLE, dimFactor = 0.85f), 0.0001f)
        assertEquals(0.5f, FaserfSpatialTokens.resolveEffectiveIntensity(SpatialDepthMode.SUBTLE, dimFactor = 0.70f), 0.01f)
        assertEquals(0f, FaserfSpatialTokens.resolveEffectiveIntensity(SpatialDepthMode.SUBTLE, dimFactor = 0.55f), 0.0001f)
        assertEquals(0f, FaserfSpatialTokens.resolveEffectiveIntensity(SpatialDepthMode.CINEMA, dimFactor = 0.30f), 0.0001f)
    }

    @Test
    fun `cinema spec is strictly stronger than subtle spec`() {
        assertTrue(FaserfSpatialTokens.Cinema.swayDeg > FaserfSpatialTokens.Subtle.swayDeg)
        assertTrue(FaserfSpatialTokens.Cinema.coverTiltDeg > FaserfSpatialTokens.Subtle.coverTiltDeg)
        assertTrue(FaserfSpatialTokens.Cinema.parallaxTvBgPx > FaserfSpatialTokens.Subtle.parallaxTvBgPx)
        assertEquals(0f, FaserfSpatialTokens.Off.swayDeg, 0.0001f)
    }
}
