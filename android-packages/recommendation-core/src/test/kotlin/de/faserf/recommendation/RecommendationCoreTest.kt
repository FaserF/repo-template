// SPDX-License-Identifier: MIT
package de.faserf.recommendation

import java.io.File
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendationCoreTest {

    @Test
    fun `canonical spec matches genre normalization defaults and test vectors`() {
        val specFile = File("../../shared/recommendation-spec/recommendation-spec.json")
        assertTrue("Expected canonical spec at ${specFile.path}", specFile.exists())
        val spec = JSONObject(specFile.readText(Charsets.UTF_8))

        val defaults = spec.getJSONObject("defaults")
        assertEquals(-1, defaults.getInt("seriesRatioPct"))
        assertEquals(-1, defaults.getInt("animeRatioPct"))
        assertEquals(0, defaults.getJSONArray("excludedTags").length())

        val config = RecommendationProfileConfig()
        assertEquals(-1, config.seriesRatioPct)
        assertEquals(-1, config.animeRatioPct)
        assertTrue(config.excludedTags.isEmpty())
        assertEquals(RecommendationSourceMode.HYBRID, config.sourceMode)

        assertEquals(
            listOf("Crime", "Science Fiction", "Fantasy", "Action", "Adventure"),
            RecommendationGenreHelpers.expandCanonicalGenres(
                listOf("Krimi", "Sci-Fi", "Sci-Fi & Fantasy", "Action & Adventure"),
            ),
        )
        assertEquals(listOf("Science Fiction", "Sci-Fi & Fantasy"), RecommendationGenreHelpers.mapTmdbGenreIds(listOf(878, 10765)))
    }

    @Test
    fun `watch depth analyzer excludes tags detects early drops and infers ratios`() {
        val now = 1_800_000_000_000L
        val dayMs = 86_400_000L
        val history = listOf(
            WatchHistoryEntry(
                title = "Favorite Anime",
                mediaType = "series",
                genres = listOf("Animation", "Action"),
                originalLanguage = "ja",
                playedEpisodes = 24,
                totalEpisodes = 24,
                isFavorite = true,
                lastPlayedEpochMs = now - (5 * dayMs),
            ),
            WatchHistoryEntry(
                title = "Tagged Private Item",
                mediaType = "movie",
                genres = listOf("Horror"),
                tags = listOf("Sample-Excluded"),
                isPlayed = true,
                lastPlayedEpochMs = now - (2 * dayMs),
            ),
            WatchHistoryEntry(
                title = "Dropped Saga",
                mediaType = "series",
                genres = listOf("Horror", "Mystery"),
                playedEpisodes = 2,
                totalEpisodes = 12,
                lastPlayedEpochMs = now - (60 * dayMs),
            ),
            WatchHistoryEntry(
                title = "Active Show",
                mediaType = "series",
                genres = listOf("Drama"),
                playedEpisodes = 2,
                totalEpisodes = 12,
                lastPlayedEpochMs = now - (5 * dayMs),
            ),
        )

        val taste = WatchDepthAnalyzer.analyze(history, excludedTags = listOf("sample-excluded"), nowEpochMs = now)
        assertTrue(taste.hasHistory)
        assertEquals(1.0, taste.seriesAffinityRatio, 0.001)
        assertEquals(1.0, taste.animeAffinityRatio, 0.001)
        assertFalse(taste.genreWeights.containsKey("Horror"))
        assertFalse(taste.watchedKeys.contains("tagged private item"))
        assertEquals(listOf("Dropped Saga"), taste.droppedEarly)
        assertTrue(taste.droppedFranchiseKeys.contains("dropped saga"))
        assertTrue(taste.inProgressKeys.contains("active show"))
        assertEquals(1.0, taste.earlyDropGenrePenalties["Horror"] ?: 0.0, 0.001)
        assertEquals(20.0, WatchDepthAnalyzer.computeRecencyBoost(14.0), 0.001)
        assertEquals(12.0, WatchDepthAnalyzer.computeRecencyBoost(45.0), 0.001)
        assertEquals(5.0, WatchDepthAnalyzer.computeRecencyBoost(180.0), 0.001)
        assertEquals(0.0, WatchDepthAnalyzer.computeRecencyBoost(181.0), 0.001)
    }

    @Test
    fun `filter excludes watched in-progress tags noise genres languages rating year and episodes`() {
        val taste = UserTasteSummary(
            watchedKeys = setOf("watched show"),
            inProgressKeys = setOf("ongoing show"),
        )
        val config = RecommendationProfileConfig(
            excludeWatched = true,
            excludeInProgress = true,
            minRating = 7.0,
            minEpisodes = 6,
            minYear = 2015,
            maxYear = 2025,
            excludedTags = listOf("sample-excluded"),
            excludedLanguages = listOf("ko"),
        )
        val candidates = listOf(
            RecommendationCandidate("1", "Watched Show: Special", "series", listOf("Drama"), rating = 8.5, year = 2020, episodeCount = 12),
            RecommendationCandidate("2", "Ongoing Show", "series", listOf("Drama"), rating = 8.5, year = 2020, episodeCount = 12),
            RecommendationCandidate("3", "Tagged Out", "movie", listOf("Drama"), tags = listOf("Sample-Excluded"), rating = 8.5, year = 2020),
            RecommendationCandidate("4", "Noise Show", "series", listOf("Reality"), rating = 8.5, year = 2020, episodeCount = 12),
            RecommendationCandidate("5", "Lang Excluded", "movie", listOf("Drama"), rating = 8.5, year = 2020, originalLanguage = "ko"),
            RecommendationCandidate("6", "Low Rating", "movie", listOf("Drama"), rating = 6.2, year = 2020),
            RecommendationCandidate("7", "Too Old", "movie", listOf("Drama"), rating = 8.5, year = 2010),
            RecommendationCandidate("8", "Too Short", "series", listOf("Drama"), rating = 8.5, year = 2020, episodeCount = 3),
            RecommendationCandidate("9", "Valid Franchise", "series", listOf("Drama"), rating = 8.5, year = 2022, episodeCount = 10),
            RecommendationCandidate("10", "Valid Franchise: Season 2", "series", listOf("Drama"), rating = 8.6, year = 2023, episodeCount = 10),
        )

        val filtered = RecommendationFilter.filter(candidates, taste, config)
        assertEquals(listOf("Valid Franchise"), filtered.map { it.title })
    }

    @Test
    fun `taste scorer matches spec vectors and applies early-drop penalty`() {
        val taste = UserTasteSummary(
            genreWeights = mapOf("Science Fiction" to 4.0, "Drama" to 2.0),
            animeAffinityRatio = 0.2,
            earlyDropGenrePenalties = mapOf("Horror" to 1.0),
            droppedFranchiseKeys = setOf("dropped saga"),
            hasHistory = true,
        )
        val config = RecommendationProfileConfig(minEpisodes = 6, earlyDropPenalty = true)

        val acclaimed = RecommendationCandidate(
            id = "a", title = "Acclaimed Sci-Fi", mediaType = "series",
            genres = listOf("Science Fiction", "Drama"), tmdbId = 1001, year = 2022,
            rating = 8.4, voteCount = 1800, episodeCount = 12, overview = "Strong drama.", isLocalLibrary = true,
        )
        val fluke = RecommendationCandidate(
            id = "b", title = "Unverified Fluke", mediaType = "movie",
            genres = emptyList(), year = 2005, rating = 10.0, voteCount = 0, isLocalLibrary = true,
        )
        val dropped = RecommendationCandidate(
            id = "c", title = "Dropped Saga: Return", mediaType = "series",
            genres = listOf("Horror"), tmdbId = 2002, year = 2022,
            rating = 8.4, voteCount = 1800, episodeCount = 12, overview = "Return.", isLocalLibrary = true,
        )

        assertEquals(81.0, TasteScorer.score(acclaimed, taste, config).score, 0.01)
        assertEquals(26.5, TasteScorer.score(fluke, taste, config).score, 0.01)
        val droppedRanked = TasteScorer.score(dropped, taste, config)
        assertEquals(25.27, droppedRanked.score, 0.01)
        assertEquals(38.0, droppedRanked.earlyDropPenaltyApplied, 0.01)
    }

    @Test
    fun `ratio quota selector enforces 2d buckets auto fallback and backfill`() {
        fun item(id: String, title: String, isSeries: Boolean, isAnime: Boolean, score: Double) = RankedRecommendation(
            candidate = RecommendationCandidate(id, title, if (isSeries) "series" else "movie", isAnime = isAnime),
            score = score,
            genreAffinity = 0.5,
            isAnime = isAnime,
            isSeries = isSeries,
        )

        val pool = buildList {
            for (i in 1..6) add(item("sa$i", "Anime Series $i", isSeries = true, isAnime = true, score = 90.0 - i))
            for (i in 1..4) add(item("sn$i", "Live Series $i", isSeries = true, isAnime = false, score = 80.0 - i))
            for (i in 1..2) add(item("ma$i", "Anime Movie $i", isSeries = false, isAnime = true, score = 70.0 - i))
            for (i in 1..2) add(item("mn$i", "Live Movie $i", isSeries = false, isAnime = false, score = 60.0 - i))
        }

        val taste = UserTasteSummary(seriesAffinityRatio = 0.7, animeAffinityRatio = 0.5, hasHistory = true)
        val picked = RatioQuotaSelector.select(pool, totalCount = 10, taste = taste, seriesRatioPct = 80, animeRatioPct = 60)
        assertEquals(10, picked.size)
        assertEquals(5, picked.count { it.isSeries && it.isAnime })
        assertEquals(3, picked.count { it.isSeries && !it.isAnime })
        assertEquals(1, picked.count { !it.isSeries && it.isAnime })
        assertEquals(1, picked.count { !it.isSeries && !it.isAnime })

        val emptyTargets = RatioQuotaSelector.resolveTargets(10, -1, -1, UserTasteSummary(hasHistory = false))
        assertEquals(50, emptyTargets.seriesRatioPct)
        assertEquals(0, emptyTargets.animeRatioPct)

        val backfillPool = listOf(
            item("sa1", "Only Anime Series 1", isSeries = true, isAnime = true, score = 95.0),
            item("sn1", "Live Series Backfill", isSeries = true, isAnime = false, score = 85.0),
            item("mn1", "Live Movie Backfill", isSeries = false, isAnime = false, score = 75.0),
        )
        val backfilled = RatioQuotaSelector.select(backfillPool, totalCount = 3, taste = taste, seriesRatioPct = 100, animeRatioPct = 100)
        assertEquals(3, backfilled.size)
    }

    @Test
    fun `streamhub client sends expected query params and parses items`() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "items": [
                        {
                          "title": "Pluto",
                          "year": 2023,
                          "mediaType": "series",
                          "episodeCount": 8,
                          "genres": ["Animation", "Mystery"],
                          "tmdbId": 12345,
                          "rating": 8.3,
                          "voteCount": 420,
                          "originalLanguage": "ja",
                          "isAnime": true,
                          "metadataSource": "seerr",
                          "slug": "pluto"
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
        )
        server.start()
        try {
            val client = StreamHubRecommendationClient()
            val config = RecommendationProfileConfig(
                seriesRatioPct = 80,
                animeRatioPct = 60,
                excludedTags = listOf("sample-excluded"),
                excludedLanguages = listOf("fr"),
                sourceMode = RecommendationSourceMode.SEERR,
            )
            val result = client.generate(
                baseUrl = server.url("/").toString(),
                userId = "user-123",
                count = 10,
                config = config,
                apiToken = "test-token",
            )
            assertTrue(result.isSuccess)
            val items = result.getOrThrow()
            assertEquals(1, items.size)
            assertEquals("Pluto", items.first().title)
            assertTrue(items.first().isAnime)

            val recorded = server.takeRequest()
            val url = recorded.requestUrl!!
            assertEquals("/StreamHub/Recommendations/Generate", url.encodedPath)
            assertEquals("user-123", url.queryParameter("userId"))
            assertEquals("10", url.queryParameter("count"))
            assertEquals("80", url.queryParameter("seriesRatioPct"))
            assertEquals("60", url.queryParameter("animeRatioPct"))
            assertEquals("sample-excluded", url.queryParameter("excludedTags"))
            assertEquals("true", url.queryParameter("excludeInProgress"))
            assertEquals("6.8", url.queryParameter("minRating"))
            assertEquals("6", url.queryParameter("minEpisodes"))
            assertEquals("0", url.queryParameter("minYear"))
            assertEquals("0", url.queryParameter("maxYear"))
            assertEquals(DEFAULT_NOISE_GENRES.joinToString(","), url.queryParameter("excludedGenres"))
            assertEquals("fr", url.queryParameter("excludedLanguages"))
            assertEquals("seerr", url.queryParameter("source"))
            assertEquals("test-token", recorded.getHeader("X-Emby-Token"))
        } finally {
            server.shutdown()
        }
    }
}
