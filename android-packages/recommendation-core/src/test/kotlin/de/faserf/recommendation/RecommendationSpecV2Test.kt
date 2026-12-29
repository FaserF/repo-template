// SPDX-License-Identifier: MIT
package de.faserf.recommendation

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendationSpecV2Test {

    @Test
    fun `spec v2 vector 5 continuing series detector handles hiatus ignores specials and drops`() {
        val spec = loadSpec()
        val vector = findVector(spec, "continuing_anime_new_episodes_after_90d_hiatus_ignoring_s00_specials")
        val seriesArr = vector.getJSONArray("series")

        for (i in 0 until seriesArr.length()) {
            val s = seriesArr.getJSONObject(i)
            fun parseEpisodes(key: String): List<EpisodeReleaseInfo> {
                val arr = s.getJSONArray(key)
                return (0 until arr.length()).map { idx ->
                    val ep = arr.getJSONObject(idx)
                    EpisodeReleaseInfo(
                        season = ep.getInt("season"),
                        episode = ep.getInt("episode"),
                        addedDaysAgo = if (ep.has("addedDaysAgo") && !ep.isNull("addedDaysAgo")) ep.getDouble("addedDaysAgo") else null,
                        premiereDaysAgo = if (ep.has("premiereDaysAgo") && !ep.isNull("premiereDaysAgo")) ep.getDouble("premiereDaysAgo") else null,
                    )
                }
            }
            val input = ContinuingSeriesInput(
                title = s.getString("title"),
                isAnime = s.getBoolean("isAnime"),
                isFavorite = s.getBoolean("isFavorite"),
                lastPlayedDaysAgo = s.getDouble("lastPlayedDaysAgo"),
                playedRegularEpisodes = s.getInt("playedRegularEpisodes"),
                totalRegularEpisodes = s.getInt("totalRegularEpisodes"),
                maxEpisodePlayCount = s.getInt("maxEpisodePlayCount"),
                newRegularEpisodes = parseEpisodes("newRegularEpisodes"),
                newSpecialEpisodes = parseEpisodes("newSpecialEpisodes"),
            )
            val match = ContinuingSeriesDetector.evaluate(input)
            assertEquals("Eligible mismatch for ${input.title}", s.getBoolean("expectedEligible"), match.eligible)
            assertEquals("Count mismatch for ${input.title}", s.getInt("expectedNewCount"), match.newEpisodeCount)
            if (s.has("expectedWindowDays")) {
                assertEquals("Window mismatch for ${input.title}", s.getInt("expectedWindowDays"), match.windowDays)
            }
        }
    }

    @Test
    fun `spec v2 vector 6 proportional library weighter and primary wins dedup`() {
        val spec = loadSpec()
        val vector = findVector(spec, "proportional_library_weighting_and_silo_emby_dedup")
        val libs = vector.getJSONArray("libraries")

        val inputs = (0 until libs.length()).map { i ->
            val obj = libs.getJSONObject(i)
            LibraryEngagementInput(
                id = obj.getString("name"),
                name = obj.getString("name"),
                collectionType = obj.getString("collectionType"),
                watchedEpisodes = obj.getInt("watchedEpisodes"),
                watchedMovies = obj.getInt("watchedMovies"),
            )
        }
        val weights = ProportionalLibraryWeighter.computeWeights(inputs)
        val byName = weights.associateBy { it.name }
        for (i in 0 until libs.length()) {
            val obj = libs.getJSONObject(i)
            val name = obj.getString("name")
            val result = byName[name]!!
            assertEquals("Mode mismatch for $name", obj.getString("expectedMode"), result.mode.wireValue)
            assertEquals("Share mismatch for $name", obj.getDouble("expectedEffectiveShare"), result.effectiveShare, 0.0001)
        }

        val items = listOf(
            "Movies (Silo)" to "Shared Film",
            "Movies" to "Shared Film",
            "Movies (Emby)" to "Unique Gem",
            "Books and Mangas" to "Novel",
        )
        val deduped = ProportionalLibraryWeighter.deduplicatePrimaryWins(
            items = items,
            keySelector = { it.second },
            libraryKeySelector = { it.first },
            weights = byName,
        )
        assertEquals(
            listOf("Movies" to "Shared Film", "Movies (Emby)" to "Unique Gem"),
            deduped,
        )
    }

    @Test
    fun `spec v2 vector 7 rewatch depth era and length affinity curves`() {
        val spec = loadSpec()
        val vector = findVector(spec, "rewatch_depth_and_era_length_affinity_curve")

        val rewatch = vector.getJSONObject("rewatchInput")
        assertEquals(
            rewatch.getDouble("expectedRewatchBonus"),
            WatchDepthAnalyzer.computeRewatchBonus(
                maxPlayCount = rewatch.getInt("maxPlayCount"),
                rewatchEpisodeCount = rewatch.getInt("rewatchEpisodeCount"),
            ),
            0.01,
        )

        val era = vector.getJSONObject("eraCurve")
        assertEquals(
            era.getDouble("expectedExactMedianBonus"),
            TasteScorer.computeEraCurveBonus(
                candidateYear = era.getInt("candidateExactMedianYear"),
                p25Year = era.getDouble("p25Year"),
                medianYear = era.getDouble("medianYear"),
                p75Year = era.getDouble("p75Year"),
            ),
            0.01,
        )
        assertEquals(
            era.getDouble("expectedFarOldBonus"),
            TasteScorer.computeEraCurveBonus(
                candidateYear = era.getInt("candidateFarOldYear"),
                p25Year = era.getDouble("p25Year"),
                medianYear = era.getDouble("medianYear"),
                p75Year = era.getDouble("p75Year"),
            ),
            0.01,
        )

        val len = vector.getJSONObject("lengthCurve")
        assertEquals(
            len.getDouble("expectedAtMedianBonus"),
            TasteScorer.computeLengthCurveBonus(
                candidateEpisodes = len.getInt("candidateAtMedianEpisodes"),
                medianEpisodes = len.getDouble("medianEpisodes"),
            ),
            0.01,
        )
        assertEquals(
            len.getDouble("expectedTinyBonus"),
            TasteScorer.computeLengthCurveBonus(
                candidateEpisodes = len.getInt("candidateTinyEpisodes"),
                medianEpisodes = len.getDouble("medianEpisodes"),
            ),
            0.02,
        )

        val now = 1_800_000_000_000L
        val history = listOf(
            WatchHistoryEntry("Anime 1", "series", genres = listOf("Animation"), originalLanguage = "ja", year = 2016, playedEpisodes = 12, totalEpisodes = 12, isPlayed = true, lastPlayedEpochMs = now, maxPlayCount = 3, rewatchEpisodeCount = 12, libraryName = "Anime", libraryCollectionType = "tvshows"),
            WatchHistoryEntry("Anime 2", "series", genres = listOf("Animation"), originalLanguage = "ja", year = 2021, playedEpisodes = 24, totalEpisodes = 24, isPlayed = true, lastPlayedEpochMs = now, libraryName = "Anime", libraryCollectionType = "tvshows"),
            WatchHistoryEntry("Anime 3", "series", genres = listOf("Animation"), originalLanguage = "ja", year = 2024, playedEpisodes = 36, totalEpisodes = 36, isPlayed = true, lastPlayedEpochMs = now, libraryName = "Movies", libraryCollectionType = "movies"),
        )
        val analyzed = WatchDepthAnalyzer.analyze(history, nowEpochMs = now)
        assertTrue(analyzed.hasEraCurve)
        assertTrue(analyzed.hasLengthCurve)
        assertEquals(2021.0, analyzed.medianYear ?: 0.0, 0.01)
        assertEquals(24.0, analyzed.animeMedianEpisodes ?: 0.0, 0.01)
        assertEquals(null, analyzed.liveMedianEpisodes)
        assertTrue(analyzed.libraryWeights.containsKey("Anime"))

        val scored = TasteScorer.score(
            RecommendationCandidate("c1", "Era Match", "series", genres = listOf("Animation"), isAnime = true, year = 2021, episodeCount = 24, rating = 8.0, voteCount = 500, libraryName = "Anime"),
            analyzed,
        )
        assertEquals(3.0, scored.eraAffinityBonus, 0.01)
        assertEquals(3.0, scored.lengthAffinityBonus, 0.01)
        val expectedAnimeShare = analyzed.libraryWeights["Anime"]!!.effectiveShare
        assertEquals(
            minOf(ProportionalLibraryWeighter.MAX_LIBRARY_BOOST, expectedAnimeShare * ProportionalLibraryWeighter.MAX_LIBRARY_BOOST),
            scored.libraryBoost,
            0.01,
        )
    }

    @Test
    fun `evening preset selector filters all canonical 0-token presets`() {
        assertEquals(
            listOf("all", "catch_up_new", "anime", "binge_series", "movie_night", "hidden_gems", "surprise"),
            EveningPresetSelector.PRESETS.map { it.id },
        )
        val candidates = listOf(
            RecommendationCandidate("1", "New Anime Ep", "series", isAnime = true, episodeCount = 12, episodeRuntimeMin = 24, rating = 8.0, voteCount = 500, hasNewEpisodesWithin30d = true, newRegularEpisodeCount = 2),
            RecommendationCandidate("2", "Long Live Series", "series", isAnime = false, episodeCount = 20, episodeRuntimeMin = 50, rating = 7.5, voteCount = 500),
            RecommendationCandidate("3", "Acclaimed Film", "movie", rating = 8.2, voteCount = 1200),
            RecommendationCandidate("4", "Low Film", "movie", rating = 6.0, voteCount = 1000),
        )
        assertEquals(4, EveningPresetSelector.select(candidates, "all").size)
        assertEquals(listOf("New Anime Ep"), EveningPresetSelector.select(candidates, "catch_up_new").map { it.title })
        assertEquals(listOf("New Anime Ep"), EveningPresetSelector.select(candidates, "quick_anime").map { it.title })
        assertEquals(listOf("New Anime Ep", "Long Live Series"), EveningPresetSelector.select(candidates, "binge_series").map { it.title })
        assertEquals(listOf("Acclaimed Film"), EveningPresetSelector.select(candidates, "movie_night").map { it.title })
        assertEquals(listOf("New Anime Ep", "Long Live Series", "Acclaimed Film"), EveningPresetSelector.select(candidates, "hidden_gems").map { it.title })
    }

    @Test
    fun `swr recommendation disk cache tracks fresh stale expired and signature delta`() {
        var nowMs = 1_000_000L
        val dir = Files.createTempDirectory("rec-swr-cache").toFile()
        try {
            val file = File(dir, "swr.json")
            val cache = SwrRecommendationDiskCache(
                cacheFile = file,
                defaultFreshTtlMs = 10_000L,
                defaultStaleTtlMs = 30_000L,
                clockMs = { nowMs },
            )
            cache.put("evening:u1", """{"items":["äöü"]}""", signature = "sig-1")
            val fresh = cache.get("evening:u1", expectedSignature = "sig-1")!!
            assertEquals(SwrCacheState.FRESH, fresh.state)
            assertEquals("""{"items":["äöü"]}""", fresh.payloadJson)

            assertEquals(SwrCacheState.STALE, cache.get("evening:u1", expectedSignature = "sig-2")!!.state)
            nowMs += 15_000L
            assertEquals(SwrCacheState.STALE, cache.get("evening:u1", expectedSignature = "sig-1")!!.state)
            nowMs += 20_000L
            assertEquals(SwrCacheState.EXPIRED, cache.get("evening:u1", expectedSignature = "sig-1")!!.state)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `streamhub client supports evening digest dismiss and request endpoints`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "presetId": "quick_anime",
                      "signature": "sig-abc",
                      "generatedAtIso": "2026-12-25T18:00:00Z",
                      "stale": false,
                      "items": [{"title": "Short Anime", "mediaType": "series", "isAnime": true, "episodeRuntimeMin": 24}],
                      "continuingItems": [{"title": "Long-Arc Anime", "mediaType": "series", "newRegularEpisodeCount": 2, "hasNewEpisodesWithin30d": true}]
                    }
                    """.trimIndent(),
                ),
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"title": "Weekly Picks", "summary": "Top picks this week", "items": [{"title": "Pick 1", "mediaType": "movie"}]}""",
                ),
            )
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(MockResponse().setResponseCode(204))
            server.enqueue(MockResponse().setResponseCode(201))
            server.start()

            val base = server.url("/").toString()
            val client = StreamHubRecommendationClient()

            val evening = client.fetchEveningFeed(base, "u1", presetId = "quick_anime", count = 8, apiToken = "tok").getOrThrow()
            assertEquals("anime", evening.presetId)
            assertEquals("sig-abc", evening.signature)
            assertEquals(1, evening.items.size)
            assertEquals(24, evening.items.first().episodeRuntimeMin)
            assertEquals(1, evening.continuingItems.size)
            assertEquals(2, evening.continuingItems.first().newRegularEpisodeCount)
            val req1 = server.takeRequest()
            assertEquals("/StreamHub/Recommendations/EveningFeed", req1.requestUrl!!.encodedPath)
            assertEquals("anime", req1.requestUrl!!.queryParameter("preset"))
            assertEquals("tok", req1.getHeader("X-Emby-Token"))

            val digest = client.fetchWeeklyDigest(base, "u1", apiToken = "tok").getOrThrow()
            assertEquals("Weekly Picks", digest.title)
            assertEquals(1, digest.items.size)
            assertEquals("/StreamHub/Newsletter/Digest", server.takeRequest().requestUrl!!.encodedPath)

            assertTrue(client.submitDismiss(base, "u1", "tmdb:123", reason = "not_interested", apiToken = "tok").getOrThrow())
            val req3 = server.takeRequest()
            assertEquals("POST", req3.method)
            assertEquals("/StreamHub/Recommendations/Dismiss", req3.requestUrl!!.encodedPath)
            assertEquals("tmdb:123", JSONObject(req3.body.readUtf8()).getString("itemKey"))

            assertTrue(client.removeDismiss(base, "u1", "tmdb:123", apiToken = "tok").getOrThrow())
            val req4 = server.takeRequest()
            assertEquals("DELETE", req4.method)
            assertEquals("tmdb:123", req4.requestUrl!!.queryParameter("itemKey"))

            assertTrue(client.submitRequest(base, "u1", tmdbId = 555, mediaType = "movie", title = "Sample Film", apiToken = "tok").getOrThrow())
            val req5 = server.takeRequest()
            assertEquals("POST", req5.method)
            assertEquals("/StreamHub/Recommendations/Request", req5.requestUrl!!.encodedPath)
            assertEquals(555, JSONObject(req5.body.readUtf8()).getInt("tmdbId"))
        }
    }

    @Test
    fun `spec v21 parity checks match exactly`() {
        val spec = loadSpec()
        val vec = findVector(spec, "v21_era_midpoint_and_bulk_import_and_keys")

        val era = vec.getJSONObject("eraMidpoint")
        assertEquals(
            era.getDouble("expectedBonus"),
            TasteScorer.computeEraCurveBonus(
                era.getInt("candidateYear"),
                era.getDouble("p25Year"),
                era.getDouble("medianYear"),
                era.getDouble("p75Year"),
            ),
            0.01,
        )

        val bulk = vec.getJSONObject("bulkImportSeries")
        val bulkEps = (1..bulk.getInt("newEpisodeCount")).map { ep ->
            EpisodeReleaseInfo(season = 1, episode = ep, addedDaysAgo = 1.0, premiereDaysAgo = 1.0)
        }
        val bulkMatch = ContinuingSeriesDetector.evaluate(
            ContinuingSeriesInput(
                title = bulk.getString("title"),
                playedRegularEpisodes = bulk.getInt("playedRegularEpisodes"),
                totalRegularEpisodes = bulk.getInt("totalRegularEpisodes"),
                newRegularEpisodes = bulkEps,
            ),
        )
        assertEquals(bulk.getBoolean("expectedEligible"), bulkMatch.eligible)

        val emby = vec.getJSONObject("standaloneEmbyLibrary")
        assertEquals(
            LibraryWeightMode.DEDUP_ONLY,
            ProportionalLibraryWeighter.classifyMode(emby.getString("name"), emby.getString("collectionType")),
        )

        val fks = vec.getJSONArray("franchiseKeys")
        for (i in 0 until fks.length()) {
            val fk = fks.getJSONObject(i)
            assertEquals(fk.getString("expected"), RecommendationGenreHelpers.normalizeFranchiseKey(fk.getString("input")))
        }

        val mp = vec.getJSONObject("matchPercent")
        assertEquals(
            mp.getInt("expected"),
            TasteScorer.computeMatchPercent(mp.getDouble("score"), mp.getDouble("minScore"), mp.getDouble("maxScore")),
        )

        val alias = vec.getJSONObject("presetAlias")
        assertEquals(alias.getString("expectedCanonicalId"), EveningPresetSelector.normalizePresetId(alias.getString("input")))
    }

    @Test
    fun `parseEveningFeed and parseWeeklyDigest handle StreamHub PascalCase payloads`() {
        val client = StreamHubRecommendationClient()
        val eveningJson = """
            {
              "ActivePreset": "quick_anime",
              "GeneratedAtUtc": "2026-12-29T02:00:00Z",
              "LocalLibraryPicks": [
                {
                  "ItemId": "local-1",
                  "Title": "Frieren",
                  "MediaType": "series",
                  "Year": 2023,
                  "Rating": 9.1,
                  "EpisodeRuntimeMinutes": 24,
                  "MatchPercent": 96,
                  "IsAnime": true,
                  "IsLocalLibrary": true,
                  "MetadataSource": "local",
                  "PosterUrl": "https://img.example/frieren.jpg",
                  "StreamingProviders": []
                }
              ],
              "SeerrDiscoveryPicks": [
                {
                  "TmdbId": 999,
                  "Title": "Andor",
                  "MediaType": "series",
                  "Year": 2022,
                  "Rating": 8.4,
                  "RuntimeMinutes": 45,
                  "MatchPercent": 88,
                  "IsAnime": false,
                  "IsLocalLibrary": false,
                  "MetadataSource": "seerr",
                  "StreamingProviders": ["Disney+"]
                }
              ],
              "CatchUpNewEpisodes": [
                {
                  "SeriesId": "cu-1",
                  "SeriesTitle": "Dungeon Meshi",
                  "NewEpisodeCount": 2,
                  "LatestSeason": 1,
                  "LatestEpisode": 14,
                  "LatestAddedUtc": "2026-12-27T10:00:00Z",
                  "IsAnime": true,
                  "PosterUrl": "https://img.example/dm.jpg"
                }
              ]
            }
        """.trimIndent()

        val feed = client.parseEveningFeed(eveningJson, fallbackPresetId = "all")
        assertEquals("anime", feed.presetId)
        assertEquals("2026-12-29T02:00:00Z", feed.generatedAtIso)
        assertEquals(2, feed.items.size)
        val local = feed.items[0]
        assertEquals("local-1", local.id)
        assertTrue(local.isLocalLibrary)
        assertEquals(24, local.episodeRuntimeMin)
        assertEquals(96, local.matchPercent)
        val seerr = feed.items[1]
        assertEquals(999, seerr.tmdbId)
        assertTrue(!seerr.isLocalLibrary)
        assertEquals(45, seerr.episodeRuntimeMin)
        assertEquals(88, seerr.matchPercent)
        assertEquals(listOf("Disney+"), seerr.streamingProviders)
        assertEquals(1, feed.continuingItems.size)
        val cu = feed.continuingItems[0]
        assertEquals("Dungeon Meshi", cu.title)
        assertEquals(2, cu.newRegularEpisodeCount)
        assertEquals(1, cu.latestSeason)
        assertEquals(14, cu.latestEpisode)
        assertEquals("2026-12-27T10:00:00Z", cu.latestAddedUtc)

        val digestJson = """
            {
              "PeriodStartUtc": "2026-12-22T00:00:00Z",
              "PeriodEndUtc": "2026-12-29T00:00:00Z",
              "NewInJellyfinForYou": [
                { "Title": "Local Pick", "MediaType": "movie", "Rating": 8.0 }
              ],
              "WeekendGemsAndSeerr": [
                { "Title": "Seerr Gem", "MediaType": "movie", "Rating": 8.3, "TmdbId": 77 }
              ],
              "NewEpisodesForYou": [
                { "SeriesId": "s1", "SeriesTitle": "Fresh Show", "NewEpisodeCount": 1 }
              ]
            }
        """.trimIndent()
        val digest = client.parseWeeklyDigest(digestJson)
        assertEquals(3, digest.items.size)
        assertEquals("2026-12-22T00:00:00Z", digest.periodStartIso)
        assertEquals("2026-12-29T00:00:00Z", digest.periodEndIso)
    }

    private fun loadSpec(): JSONObject =
        JSONObject(File("../../shared/recommendation-spec/recommendation-spec.json").readText(Charsets.UTF_8))

    private fun findVector(spec: JSONObject, id: String): JSONObject {
        val arr = spec.getJSONArray("testVectors")
        return (0 until arr.length())
            .map { arr.getJSONObject(it) }
            .first { it.getString("id") == id }
    }
}
