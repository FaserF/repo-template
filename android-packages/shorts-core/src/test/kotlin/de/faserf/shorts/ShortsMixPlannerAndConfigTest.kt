// SPDX-License-Identifier: MIT
package de.faserf.shorts

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsMixPlannerAndConfigTest {
    private fun item(
        id: String,
        provider: ShortProvider,
        title: String = "Title $id",
        creatorId: String = "c_$id",
        creatorName: String = "Creator $id",
        tags: List<String> = emptyList(),
    ) = ShortItem(
        id = id,
        provider = provider,
        externalId = id,
        canonicalUrl = "https://example.com/$id",
        title = title,
        creatorId = creatorId,
        creatorName = creatorName,
        hashtags = tags,
    )

    @Test
    fun `config round-trips cleanly through json`() {
        val original = ShortsFeedConfig(
            providerModes = mapOf(
                ShortProvider.YOUTUBE to ShortsProviderMode.PUBLIC_NO_LOGIN,
                ShortProvider.INSTAGRAM to ShortsProviderMode.PWA_FALLBACK,
                ShortProvider.TIKTOK to ShortsProviderMode.OFF,
            ),
            mixWeights = mapOf(
                ShortProvider.YOUTUBE to 70,
                ShortProvider.INSTAGRAM to 30,
                ShortProvider.TIKTOK to 0,
            ),
            topicSeeds = listOf("kotlin", "science"),
            blockedKeywords = setOf("crypto", "gambling"),
            blockedCreators = setOf("spammer"),
            resetEpochMs = 1_766_700_000_000L,
        )
        val restored = ShortsFeedConfig.fromJson(original.toJson())
        assertEquals(ShortsProviderMode.PUBLIC_NO_LOGIN, restored.modeFor(ShortProvider.YOUTUBE))
        assertEquals(ShortsProviderMode.PWA_FALLBACK, restored.modeFor(ShortProvider.INSTAGRAM))
        assertEquals(ShortsProviderMode.OFF, restored.modeFor(ShortProvider.TIKTOK))
        assertEquals(70, restored.weightFor(ShortProvider.YOUTUBE))
        assertEquals(30, restored.weightFor(ShortProvider.INSTAGRAM))
        assertEquals(0, restored.weightFor(ShortProvider.TIKTOK))
        assertEquals(listOf("kotlin", "science"), restored.topicSeeds)
        assertEquals(setOf("crypto", "gambling"), restored.blockedKeywords)
        assertEquals(setOf("spammer"), restored.blockedCreators)
        assertEquals(1_766_700_000_000L, restored.resetEpochMs)
    }

    @Test
    fun `planner enforces provider modes, keyword and creator blocklists, and weighted interleaving`() {
        val config = ShortsFeedConfig(
            providerModes = mapOf(
                ShortProvider.YOUTUBE to ShortsProviderMode.PUBLIC_NO_LOGIN,
                ShortProvider.INSTAGRAM to ShortsProviderMode.SIGNED_IN,
                ShortProvider.TIKTOK to ShortsProviderMode.OFF,
            ),
            mixWeights = mapOf(
                ShortProvider.YOUTUBE to 66,
                ShortProvider.INSTAGRAM to 34,
                ShortProvider.TIKTOK to 20,
            ),
            blockedKeywords = setOf("clickbait"),
            blockedCreators = setOf("bad_creator"),
        )
        val pool = listOf(
            item("y1", ShortProvider.YOUTUBE, title = "Kotlin Flow"),
            item("y2", ShortProvider.YOUTUBE, title = "Rust Tips"),
            item("y3", ShortProvider.YOUTUBE, title = "Huge Clickbait Drama"),
            item("y4", ShortProvider.YOUTUBE, title = "Linux Kernel"),
            item("i1", ShortProvider.INSTAGRAM, title = "Coffee Pour"),
            item("i2", ShortProvider.INSTAGRAM, title = "Blocked Reel", creatorId = "bad_creator"),
            item("i3", ShortProvider.INSTAGRAM, title = "Woodworking"),
            item("t1", ShortProvider.TIKTOK, title = "Disabled TikTok"),
        )
        val mixed = ShortsMixPlanner.filterAndInterleave(pool, config, ShortFeedFilter.MIX, limit = 10)
        assertEquals(5, mixed.size)
        assertFalse(mixed.any { it.provider == ShortProvider.TIKTOK })
        assertFalse(mixed.any { it.id == "y3" })
        assertFalse(mixed.any { it.id == "i2" })
        assertEquals(ShortProvider.YOUTUBE, mixed[0].provider)
        assertTrue(mixed.any { it.provider == ShortProvider.INSTAGRAM })
    }

    @Test
    fun `planner falls back to 100 percent youtube when instagram and tiktok are empty`() {
        val config = ShortsFeedConfig()
        val ytOnly = (1..4).map { item("y$it", ShortProvider.YOUTUBE) }
        val mixed = ShortsMixPlanner.filterAndInterleave(ytOnly, config, ShortFeedFilter.MIX, limit = 10)
        assertEquals(4, mixed.size)
        assertTrue(mixed.all { it.provider == ShortProvider.YOUTUBE })
    }

    @Test
    fun `remote vector client syncs library and cross-platform taste endpoints with bearer auth`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"backend":"pg18"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"suggestions":["kotlin","homelab"]}"""))
        server.start()
        try {
            val client = ShortsRemoteVectorClient()
            val base = server.url("/").toString()
            val syncResp = client.syncLibraryAndClocks(
                base,
                "secret-tok",
                "fabian",
                ShortsLibrarySyncPayload(
                    likedIds = setOf("youtube:abc"),
                    savedIds = setOf("instagram:def"),
                    subscribedCreators = setOf("ch1"),
                    feedConfigJson = ShortsFeedConfig().toJson(),
                    updatedAtMs = 42L,
                ),
            )
            assertNotNull(syncResp)
            assertTrue(
                client.sendCrossPlatformTasteSignal(
                    base,
                    "secret-tok",
                    "fabian",
                    CrossPlatformTasteSignal("music", "spotify:t1", "Synthwave Mix", listOf("synthwave", "electronic"), 1.1f),
                ),
            )
            val suggestions = client.fetchCrossPlatformTasteSuggestions(base, "secret-tok", "fabian", domain = "shorts", limit = 5)
            assertEquals(listOf("kotlin", "homelab"), suggestions)

            val r1 = server.takeRequest()
            assertEquals("/api/v1/shorts/library/sync", r1.path)
            assertEquals("Bearer secret-tok", r1.getHeader("Authorization"))
            val r2 = server.takeRequest()
            assertEquals("/api/v1/vector/taste/signal", r2.path)
            assertEquals("Bearer secret-tok", r2.getHeader("Authorization"))
            val r3 = server.takeRequest()
            assertTrue(r3.path!!.startsWith("/api/v1/vector/taste/suggestions?"))
            assertEquals("Bearer secret-tok", r3.getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }
}
