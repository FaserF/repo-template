// SPDX-License-Identifier: MIT
package de.faserf.mediacore.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackCacheKeyPolicyTest {
    @Test
    fun buildsDeterministicProviderKeyAndStripsExpiringQueryParams() {
        val k1 = TrackCacheKeyPolicy.keyFor("Spotify", "abc123", 320)
        assertEquals("trk:spotify:abc123:320", k1)
        val u1 = TrackCacheKeyPolicy.fallbackKeyForUri("https://cdn.example/audio/x.m4a?expire=111&sig=aaa")
        val u2 = TrackCacheKeyPolicy.fallbackKeyForUri("https://cdn.example/audio/x.m4a?expire=999&sig=bbb")
        val u3 = TrackCacheKeyPolicy.fallbackKeyForUri("https://cdn.example/audio/y.m4a?expire=111&sig=aaa")
        assertEquals(u1, u2)
        assertNotEquals(u1, u3)
    }

    @Test
    fun threadSafeCacheMirrorTracksAdditionsRemovalsAndThreshold() {
        val mirror = TrackCacheKeyPolicy.ThreadSafeCacheMirror()
        val key = TrackCacheKeyPolicy.keyFor("youtube_music", "dQw4w9WgXcQ", 160)
        assertFalse(mirror.isCached(key))
        mirror.onSpanAdded(key, 32_768L)
        assertFalse(mirror.isCached(key, minBytes = 64_000L))
        mirror.onSpanAdded(key, 65_536L)
        assertTrue(mirror.isCached(key, minBytes = 64_000L))
        assertEquals(98_304L, mirror.cachedBytes(key))
        mirror.onSpanRemoved(key, 98_304L)
        assertFalse(mirror.isCached(key))
        assertEquals(0L, mirror.cachedBytes(key))
    }
}
