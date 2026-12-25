// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.platform

import android.content.ComponentCallbacks2
import androidx.core.view.HapticFeedbackConstantsCompat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformWaveA4Test {
    @After
    fun tearDown() {
        FaserfMemoryPressureGovernor.resetForTest()
    }

    @Test
    fun `memory governor classifies trim levels and runs evictors by priority`() {
        val callOrder = mutableListOf<String>()
        FaserfMemoryPressureGovernor.registerEvictor("low_prio", priority = 10) { sev ->
            callOrder += "low:${sev.name}"
        }
        FaserfMemoryPressureGovernor.registerEvictor("high_prio", priority = 200) { sev ->
            callOrder += "high:${sev.name}"
        }

        assertEquals(MemoryTrimSeverity.SOFT_BACKGROUND, FaserfMemoryPressureGovernor.classifyTrimLevel(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertEquals(MemoryTrimSeverity.MODERATE, FaserfMemoryPressureGovernor.classifyTrimLevel(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        @Suppress("DEPRECATION")
        assertEquals(MemoryTrimSeverity.MODERATE, FaserfMemoryPressureGovernor.classifyTrimLevel(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        @Suppress("DEPRECATION")
        assertEquals(MemoryTrimSeverity.CRITICAL, FaserfMemoryPressureGovernor.classifyTrimLevel(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
        assertNull(FaserfMemoryPressureGovernor.classifyTrimLevel(0))
        assertFalse(FaserfMemoryPressureGovernor.shouldTrim(0))
        assertTrue(FaserfMemoryPressureGovernor.shouldTrim(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))

        val invoked = FaserfMemoryPressureGovernor.dispatchTrim(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertTrue(invoked >= 2)
        assertEquals("high:MODERATE", callOrder.first())
        assertEquals("low:MODERATE", callOrder.last())

        FaserfMemoryPressureGovernor.unregisterEvictor("high_prio")
        assertFalse("high_prio" in FaserfMemoryPressureGovernor.registeredEvictorNames())
    }

    @Test
    fun `pixel haptics engine cascades across API levels cleanly`() {
        assertEquals(
            HapticTier.PWLE_ENVELOPE,
            PixelHapticsEngine.resolveHapticTier(apiLevel = 38, envelopeSupported = true, hasVibrator = true),
        )
        assertEquals(
            HapticTier.PWLE_ENVELOPE,
            PixelHapticsEngine.resolveHapticTier(apiLevel = 36, envelopeSupported = true, hasVibrator = true),
        )
        assertEquals(
            HapticTier.PRIMITIVE_COMPOSITION,
            PixelHapticsEngine.resolveHapticTier(apiLevel = 36, envelopeSupported = false, hasVibrator = true),
        )
        assertEquals(
            HapticTier.PRIMITIVE_COMPOSITION,
            PixelHapticsEngine.resolveHapticTier(apiLevel = 31, envelopeSupported = true, hasVibrator = true),
        )
        assertEquals(
            HapticTier.VIEW_COMPAT,
            PixelHapticsEngine.resolveHapticTier(apiLevel = 29, envelopeSupported = false, hasVibrator = true),
        )
        assertEquals(
            HapticTier.VIEW_COMPAT,
            PixelHapticsEngine.resolveHapticTier(apiLevel = 38, envelopeSupported = true, hasVibrator = false),
        )

        assertEquals(HapticFeedbackConstantsCompat.CONFIRM, PixelHapticsEngine.compatConstantFor(PixelHapticCue.CONFIRM_WAVE))
        assertEquals(HapticFeedbackConstantsCompat.REJECT, PixelHapticsEngine.compatConstantFor(PixelHapticCue.REJECT_PULSE))
        assertEquals(HapticFeedbackConstantsCompat.SEGMENT_TICK, PixelHapticsEngine.compatConstantFor(PixelHapticCue.ELASTIC_TICK))
        assertEquals(HapticFeedbackConstantsCompat.CONTEXT_CLICK, PixelHapticsEngine.compatConstantFor(PixelHapticCue.SPRING_DETENT))
    }
}
