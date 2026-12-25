// SPDX-License-Identifier: MIT
package de.faserf.shorts

import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortVectorAndRankerTest {
    @Test
    fun `url parser recognizes shorts reels tiktok and ignores regular youtube watch links`() {
        val yt = ShortUrlParser.parse("https://www.youtube.com/shorts/dQw4w9WgXcQ")
        assertNotNull(yt)
        assertEquals(ShortProvider.YOUTUBE, yt!!.provider)
        assertEquals("dQw4w9WgXcQ", yt.externalId)

        assertNull(ShortUrlParser.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))

        val ig = ShortUrlParser.parse("https://www.instagram.com/reel/C9AbCdEf123/?igsh=xyz")
        assertNotNull(ig)
        assertEquals(ShortProvider.INSTAGRAM, ig!!.provider)
        assertEquals("C9AbCdEf123", ig.externalId)

        val tt = ShortUrlParser.parse("https://www.tiktok.com/@creator/video/7351234567890123456")
        assertNotNull(tt)
        assertEquals(ShortProvider.TIKTOK, tt!!.provider)
        assertEquals("7351234567890123456", tt.externalId)

        val vm = ShortUrlParser.parse("https://vm.tiktok.com/ZGeAbCd1/")
        assertNotNull(vm)
        assertEquals(ShortProvider.TIKTOK, vm!!.provider)
    }

    @Test
    fun `on-device vector engine learns likes and rewatches while penalizing fast skips`() {
        val engine = OnDeviceShortVectorEngine()
        val kotlinShort = ShortItem(
            id = "k1",
            provider = ShortProvider.YOUTUBE,
            externalId = "k1",
            canonicalUrl = "https://www.youtube.com/shorts/aaaaaaaaaaa",
            title = "Kotlin Coroutines Flow Deep Dive",
            hashtags = listOf("#kotlin", "#android", "#compose"),
            creatorId = "ch_kotlin",
            creatorName = "Kotlin Dev",
            durationSec = 30,
        )
        val makeupShort = ShortItem(
            id = "m1",
            provider = ShortProvider.YOUTUBE,
            externalId = "m1",
            canonicalUrl = "https://www.youtube.com/shorts/bbbbbbbbbbb",
            title = "Evening Makeup Tutorial Glam",
            hashtags = listOf("#makeup", "#beauty"),
            creatorId = "ch_beauty",
            creatorName = "Beauty Lab",
            durationSec = 30,
        )
        repeat(2) {
            engine.recordEngagement(
                ShortEngagementEvent(
                    item = kotlinShort,
                    watchDurationMs = 30_000L,
                    rewatchCount = 1,
                    liked = true,
                ),
            )
            engine.recordEngagement(
                ShortEngagementEvent(
                    item = makeupShort,
                    watchDurationMs = 900L,
                    lessLikeThis = true,
                ),
            )
        }
        val kotlinCandidate = kotlinShort.copy(id = "k2", externalId = "k2", title = "Compose State Tips Kotlin")
        val makeupCandidate = makeupShort.copy(id = "m2", externalId = "m2", title = "Beauty Makeup Hacks")
        assertTrue(engine.score(kotlinCandidate) > engine.score(makeupCandidate))

        val inspection = engine.inspectProfile()
        assertTrue(inspection.topTopics.any { it.topic == "kotlin" })
        assertTrue(inspection.mutedTopics.any { it.topic == "makeup" })

        val json = engine.toJson()
        val restored = OnDeviceShortVectorEngine()
        restored.loadFromJson(json)
        assertEquals(inspection.totalSignals, restored.inspectProfile().totalSignals)
        assertTrue(restored.score(kotlinCandidate) > restored.score(makeupCandidate))
    }

    @Test
    fun `ranker enforces blocks, MMR diversity and mix interleaving`() {
        val engine = OnDeviceShortVectorEngine()
        engine.muteTopic("crypto", block = true)
        val ranker = ShortFeedRanker(engine, explorationEpsilon = 0f, random = Random(1))

        val items = listOf(
            ShortItem("y1", ShortProvider.YOUTUBE, "y1", "https://youtube.com/shorts/11111111111", "Tech Tip 1", creatorId = "c1"),
            ShortItem("y2", ShortProvider.YOUTUBE, "y2", "https://youtube.com/shorts/22222222222", "Tech Tip 2", creatorId = "c2"),
            ShortItem("y3", ShortProvider.YOUTUBE, "y3", "https://youtube.com/shorts/33333333333", "Crypto Scam", hashtags = listOf("crypto")),
            ShortItem("i1", ShortProvider.INSTAGRAM, "i1", "https://instagram.com/reel/abc123", "Coffee Art", creatorId = "c3"),
            ShortItem("t1", ShortProvider.TIKTOK, "t1", "https://tiktok.com/@x/video/123456789", "Cooking Hack", creatorId = "c4"),
        )
        val ranked = ranker.rank(items, filter = ShortFeedFilter.MIX)
        assertFalse(ranked.any { it.externalId == "y3" })
        assertEquals(4, ranked.size)
        // YouTube backbone comes first, Instagram and TikTok interleaved.
        assertEquals(ShortProvider.YOUTUBE, ranked[0].provider)
        assertTrue(ranked.any { it.provider == ShortProvider.INSTAGRAM })
        assertTrue(ranked.any { it.provider == ShortProvider.TIKTOK })
    }

    @Test
    fun `optional semantic embedding client parses OpenAI embeddings response`() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"data":[{"index":0,"embedding":[3.0,4.0]}]}"""),
        )
        server.start()
        try {
            val client = OptionalSemanticEmbeddingClient()
            val out = client.embedBatch(server.url("/").toString(), texts = listOf("kotlin flow"))
            val vec = out["kotlin flow"]
            assertNotNull(vec)
            assertEquals(0.6f, vec!![0], 0.001f)
            assertEquals(0.8f, vec[1], 0.001f)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `remote vector client communicates with hub pgvector and companion endpoints`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"scores":{"youtube:abc":0.91},"suggested_seeds":["rust","homelab"]}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"playback_mode":"native_media3","stream_url":"https://cdn.example/v.mp4","title":"Clip","hashtags":["tech"]}"""),
        )
        server.start()
        try {
            val client = ShortsRemoteVectorClient()
            val base = server.url("/").toString()
            val sample = ShortItem("abc", ShortProvider.YOUTUBE, "abc", "https://youtube.com/shorts/aaaaaaaaaaa", "Demo")
            assertTrue(client.sendSignal(base, "tok", "default", ShortEngagementEvent(sample, liked = true), 0.9f))
            val ranked = client.rankCandidates(base, "tok", "default", listOf(sample))
            assertEquals(0.91f, ranked!!.scoresByItemKey["youtube:abc"]!!, 0.001f)
            assertEquals(listOf("rust", "homelab"), ranked.suggestedSeeds)
            val resolved = client.resolveViaCompanion(base, "tok", "https://www.instagram.com/reel/C12345/")
            assertEquals(ShortPlaybackMode.NATIVE_MEDIA3, resolved!!.playbackMode)
            assertEquals("https://cdn.example/v.mp4", resolved.streamUrl)
        } finally {
            server.shutdown()
        }
    }
}
