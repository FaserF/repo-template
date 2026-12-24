// SPDX-License-Identifier: MIT
package de.faserf.designsystem.glass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameTimeGovernorAndClockTest {
    @Test
    fun ringBufferStepsDownAndConvergesAtLowestTier() {
        val gov = FrameTimeGovernor(
            windowSize = 8,
            thresholdMs = 18f,
            initialTier = FaserfGlassTier.FROST_BLUR,
            convergeAfterWindows = 2,
        )
        assertFalse(gov.isConverged)
        repeat(4) { gov.recordFrameMs(28f) }
        assertEquals(FaserfGlassTier.TV_TONAL_GLASS, gov.currentTier)

        gov.requestResample()
        assertFalse(gov.isConverged)
        repeat(16) { gov.recordFrameMs(8f) }
        assertTrue(gov.isConverged)
        assertEquals(FaserfGlassTier.TV_TONAL_GLASS, gov.currentTier)
    }

    @Test
    fun skeletonClockTracksSubscribersAccurately() {
        val clock = SkeletonClockState()
        assertEquals(0, clock.subscribers)
        clock.acquire()
        clock.acquire()
        assertEquals(2, clock.subscribers)
        clock.release()
        assertEquals(1, clock.subscribers)
        clock.release()
        clock.release()
        assertEquals(0, clock.subscribers)
    }
}
