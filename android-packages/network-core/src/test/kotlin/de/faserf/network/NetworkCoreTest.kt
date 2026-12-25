// SPDX-License-Identifier: MIT
package de.faserf.network

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.AEADBadTagException

class NetworkCoreTest {

    @Test
    fun httpPoolSharesDispatcherAndConnectionPool() {
        val a = FaserfHttpPool.client(connectTimeoutMs = 3_000, readTimeoutMs = 6_000)
        val b = FaserfHttpPool.websocketClient(pingIntervalMs = 20_000)
        assertSame(a.connectionPool, b.connectionPool)
        assertSame(a.dispatcher, b.dispatcher)
        assertEquals(3_000, a.connectTimeoutMillis)
        assertEquals(0, b.readTimeoutMillis)
        FaserfHttpPool.evictAll()
    }

    @Test
    fun swrCacheHandlesFreshnessAndEtag304() {
        var now = 1_000L
        val cache = FaserfSwrCache(maxEntries = 2, clockMs = { now })
        var calls = 0
        val first = cache.getOrFetch("k1", ttlMs = 500L) {
            calls++
            """{"ok":true}""" to "\"v1\""
        }
        assertEquals("""{"ok":true}""", first)
        assertEquals(1, calls)

        now = 1_200L
        val fresh = cache.getOrFetch("k1", ttlMs = 500L) {
            calls++
            """{"ok":false}""" to "\"v2\""
        }
        assertEquals("""{"ok":true}""", fresh)
        assertEquals(1, calls)

        now = 2_000L
        var seenEtag: String? = null
        val revalidated = cache.getOrFetch("k1", ttlMs = 500L) { etag ->
            calls++
            seenEtag = etag
            null
        }
        assertEquals("\"v1\"", seenEtag)
        assertEquals("""{"ok":true}""", revalidated)
        assertEquals(2, calls)

        cache.put("k2", "2")
        cache.put("k3", "3")
        assertNull(cache.get("k1"))
        assertNotNull(cache.get("k2"))
        assertNotNull(cache.get("k3"))
    }

    @Test
    fun jsonExtensionsHandleNullsAndTrimming() {
        val obj = JSONObject("""{"a":" hi ","b":"  ","c":null,"n":7,"d":1.5,"ok":true}""")
        assertEquals("hi", obj.optStringOrNull("a"))
        assertNull(obj.optStringOrNull("b"))
        assertNull(obj.optStringOrNull("c"))
        assertEquals("hi", obj.optFirstNonBlank("c", "b", "a"))
        assertEquals(7, obj.optIntOrNull("n"))
        assertNull(obj.optIntOrNull("c"))
        assertEquals(1.5, obj.optDoubleOrNull("d") ?: 0.0, 0.001)
        assertEquals(true, obj.optBoolOrNull("ok"))

        val arr = JSONArray("""[" one ", "", null, "two"]""")
        assertEquals(listOf("one", "two"), arr.toStringList())
    }

    @Test
    fun driftCorrectorHandlesDeadbandNudgeAndHardSeek() {
        assertEquals(PlaybackDriftAction.InSync, PlaybackDriftCorrector.correctDrift(1000L, 1020L))
        val nudge = PlaybackDriftCorrector.correctDrift(1000L, 1200L)
        assertTrue(nudge is PlaybackDriftAction.RateNudge)
        assertTrue((nudge as PlaybackDriftAction.RateNudge).playbackSpeed in 1.001f..1.01f)
        assertEquals(
            PlaybackDriftAction.HardSeek(5000L),
            PlaybackDriftCorrector.correctDrift(1000L, 5000L),
        )
    }

    @Test(expected = AEADBadTagException::class)
    fun aeadEnvelopeRoundTripAndTamperDetection() {
        val key = AeadEnvelopeCrypto.hkdfSha256(
            ikm = "test-secret".toByteArray(),
            salt = "faserf-salt".toByteArray(),
            info = "unit-test".toByteArray(),
        )
        val env = AeadEnvelopeCrypto.encrypt(key, "hello".toByteArray(), aad = "ctx-a".toByteArray())
        assertEquals("hello", String(AeadEnvelopeCrypto.decrypt(key, env, aad = "ctx-a".toByteArray())))
        AeadEnvelopeCrypto.decrypt(key, env, aad = "ctx-b".toByteArray())
    }
}
