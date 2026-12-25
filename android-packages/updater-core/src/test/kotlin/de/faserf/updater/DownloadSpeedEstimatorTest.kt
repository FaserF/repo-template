// SPDX-License-Identifier: MIT
package de.faserf.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadSpeedEstimatorTest {
    @Test
    fun computesSmoothedRateEtaAndThrottlesUi() {
        val estimator = DownloadSpeedEstimator(sampleWindowMs = 500L, uiThrottleMs = 200L)
        val m0 = estimator.update(0L, 10_000L, nowMs = 0L)
        assertTrue(m0.shouldEmitUi)
        assertEquals(0L, m0.bytesPerSecond)
        assertNull(m0.etaSeconds)

        val m1 = estimator.update(1_000L, 10_000L, nowMs = 100L)
        assertFalse(m1.shouldEmitUi)

        val m2 = estimator.update(5_000L, 10_000L, nowMs = 1_000L)
        assertTrue(m2.shouldEmitUi)
        assertEquals(5_000L, m2.bytesPerSecond)
        assertEquals(1L, m2.etaSeconds)
        assertEquals(0.5f, m2.progressFraction!!, 0.001f)

        val done = estimator.update(10_000L, 10_000L, nowMs = 1_050L)
        assertTrue(done.shouldEmitUi)
        assertEquals(1.0f, done.progressFraction!!, 0.001f)
    }

    @Test
    fun handlesUnknownSizeGracefully() {
        val estimator = DownloadSpeedEstimator()
        val m = estimator.update(2048L, reportedTotalBytes = -1L, expectedTotalBytes = 0L, nowMs = 600L)
        assertNull(m.progressFraction)
        assertNull(m.etaSeconds)
    }
}
