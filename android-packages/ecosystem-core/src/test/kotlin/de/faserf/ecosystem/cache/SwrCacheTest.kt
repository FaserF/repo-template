// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.cache

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class SwrCacheTest {
    @Test
    fun emitsCachedImmediatelyThenRevalidatesWhenStale() = runBlocking {
        var now = 1_000L
        val cache = SwrCache<String>(
            encode = { it },
            decode = { it },
            clockMs = { now },
        )
        cache.put("k1", "old", timestampMs = 1_000L)
        now = 10_000L
        val emitted = mutableListOf<UiLoadState<String>>()
        val result = cache.fetchSwr(
            key = "k1",
            ttlMs = 2_000L,
            onEmit = { emitted.add(it) },
            fetcher = { "fresh" },
        )
        assertEquals("fresh", result)
        assertTrue(emitted[0] is UiLoadState.Ready)
        val first = emitted[0] as UiLoadState.Ready
        assertEquals("old", first.data)
        assertTrue(first.isRefreshing)
        assertEquals("fresh", (emitted.last() as UiLoadState.Ready).data)
    }

    @Test
    fun singleFlightDeduplicatesConcurrentFetches() = runBlocking {
        val calls = AtomicInteger(0)
        val cache = SwrCache<String>(encode = { it }, decode = { it })
        val results = listOf(
            async { cache.singleFlight("shared") { calls.incrementAndGet(); delay(40); "ok" } },
            async { cache.singleFlight("shared") { calls.incrementAndGet(); delay(40); "ok" } },
            async { cache.singleFlight("shared") { calls.incrementAndGet(); delay(40); "ok" } },
        ).awaitAll()
        assertEquals(1, calls.get())
        assertEquals(listOf("ok", "ok", "ok"), results)
    }

    @Test
    fun persistsAndHydratesFromDiskAsynchronously() = runBlocking {
        val tmp = File.createTempFile("swr_cache_test", ".json").apply { delete() }
        try {
            val writer = SwrCache<String>(backingFile = tmp, encode = { it }, decode = { it }, persistDebounceMs = 10L)
            writer.put("media", "cached_payload", timestampMs = 42L)
            writer.flushNow()
            assertTrue(tmp.exists())

            val reader = SwrCache<String>(backingFile = tmp, encode = { it }, decode = { it })
            reader.awaitHydrated()
            val hit = reader.peek("media")
            assertEquals("cached_payload", hit?.value)
            assertEquals(42L, hit?.updatedAtMs)
        } finally {
            tmp.delete()
        }
    }
}
