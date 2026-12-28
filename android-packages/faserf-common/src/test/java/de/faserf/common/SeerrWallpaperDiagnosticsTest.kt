package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeerrWallpaperDiagnosticsTest {
    @Test
    fun `retryDelayMs backs off exponentially and caps at 60s`() {
        assertEquals(15_000L, SeerrWallpaperDiagnostics.retryDelayMs(0))
        assertEquals(30_000L, SeerrWallpaperDiagnostics.retryDelayMs(1))
        assertEquals(60_000L, SeerrWallpaperDiagnostics.retryDelayMs(2))
        assertEquals(60_000L, SeerrWallpaperDiagnostics.retryDelayMs(10))
    }

    @Test
    fun `shouldRetryAfterEmpty only retries when recommendations are configured and empty`() {
        assertTrue(SeerrWallpaperDiagnostics.shouldRetryAfterEmpty(recAvailable = true, itemCount = 0))
        assertFalse(SeerrWallpaperDiagnostics.shouldRetryAfterEmpty(recAvailable = true, itemCount = 5))
        assertFalse(SeerrWallpaperDiagnostics.shouldRetryAfterEmpty(recAvailable = false, itemCount = 0))
    }

    @Test
    fun `recordSuccess and recordError update diagnostics state`() {
        SeerrWallpaperDiagnostics.reset()
        SeerrWallpaperDiagnostics.recordError("seerr", "timeout", nowMs = 100L)
        assertEquals("seerr", SeerrWallpaperDiagnostics.lastSource)
        assertEquals("timeout", SeerrWallpaperDiagnostics.lastError)
        assertEquals(100L, SeerrWallpaperDiagnostics.lastFetchAtMs)

        SeerrWallpaperDiagnostics.recordSuccess("hybrid", nowMs = 200L)
        assertEquals("hybrid", SeerrWallpaperDiagnostics.lastSource)
        assertEquals("", SeerrWallpaperDiagnostics.lastError)
        assertEquals(200L, SeerrWallpaperDiagnostics.lastFetchAtMs)
    }
}
