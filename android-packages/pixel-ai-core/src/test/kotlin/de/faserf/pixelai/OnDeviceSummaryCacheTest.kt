// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OnDeviceSummaryCacheTest {
    @Test
    fun returnsCachedEntryBeforeTtlAndExpiresAfterTtl() {
        var now = 1_000_000L
        val cache = OnDeviceSummaryCache(prefs = null, ttlMs = 60_000L, maxEntries = 4, clock = { now })

        cache.put("article", "de", "https://example.com/a", "• Punkt 1", AiExecutionTier.ON_DEVICE_AICORE_NANO)
        val hit = cache.get("article", "de", "https://example.com/a")
        assertNotNull(hit)
        assertEquals("• Punkt 1", hit?.text)
        assertEquals(AiExecutionTier.ON_DEVICE_AICORE_NANO, hit?.tier)

        // Different language misses
        assertNull(cache.get("article", "en", "https://example.com/a"))

        // Advance past TTL
        now += 60_001L
        assertNull(cache.get("article", "de", "https://example.com/a"))
        assertEquals(0, cache.size())
    }

    @Test
    fun evictsOldestEntryWhenMaxEntriesExceeded() {
        var now = 10_000L
        val cache = OnDeviceSummaryCache(prefs = null, ttlMs = 60_000L, maxEntries = 2, clock = { now })

        cache.put("briefing", "de", "k1", "Summary 1", AiExecutionTier.ON_DEVICE_AICORE_NANO)
        now += 1
        cache.put("briefing", "de", "k2", "Summary 2", AiExecutionTier.ON_DEVICE_AICORE_NANO)
        now += 1
        cache.put("briefing", "de", "k3", "Summary 3", AiExecutionTier.ON_DEVICE_AICORE_NANO)

        assertEquals(2, cache.size())
        assertNull(cache.get("briefing", "de", "k1"))
        assertNotNull(cache.get("briefing", "de", "k2"))
        assertNotNull(cache.get("briefing", "de", "k3"))
    }
}
