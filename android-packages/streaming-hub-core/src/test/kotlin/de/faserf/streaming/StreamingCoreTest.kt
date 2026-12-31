// SPDX-License-Identifier: MIT
package de.faserf.streaming

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingCoreTest {

    @Test
    fun `service lookup resolves TV and phone package names`() {
        assertEquals(StreamingService.NETFLIX, StreamingService.fromPackage("com.netflix.ninja"))
        assertEquals(StreamingService.NETFLIX, StreamingService.fromPackage("com.netflix.mediaclient"))
        assertEquals(StreamingService.DISNEY_PLUS, StreamingService.fromPackage("com.disney.disneyplus"))
        assertEquals(StreamingService.PRIME_VIDEO, StreamingService.fromPackage("com.amazon.amazonvideo.livingroom"))
        assertEquals(StreamingService.PRIME_VIDEO, StreamingService.fromPackage("com.amazon.avod.thirdpartyclient"))
        assertNull(StreamingService.fromPackage("com.example.unknown"))
    }

    @Test
    fun `deep link builder resolves targets per service and platform`() {
        val netflixTitle = StreamingTitle(
            id = "n1",
            title = "Stranger Things",
            service = StreamingService.NETFLIX,
            deepLinkUri = "nflx://www.netflix.com/title/80057281",
            webUrl = "https://www.netflix.com/title/80057281",
        )
        val tvTarget = StreamingDeepLinkBuilder.buildForTitle(netflixTitle, StreamingPlatform.ANDROID_TV)
        assertEquals("com.netflix.ninja", tvTarget.preferredPackages.first())
        assertEquals("nflx://www.netflix.com/title/80057281", tvTarget.primaryUri)
        assertEquals("market://details?id=com.netflix.ninja", tvTarget.storeUri)

        val phoneTarget = StreamingDeepLinkBuilder.buildForTitle(netflixTitle, StreamingPlatform.ANDROID_PHONE)
        assertEquals("com.netflix.mediaclient", phoneTarget.preferredPackages.first())

        val desktopTarget = StreamingDeepLinkBuilder.buildForTitle(netflixTitle, StreamingPlatform.WINDOWS_DESKTOP)
        assertEquals("https://www.netflix.com/title/80057281", desktopTarget.primaryUri)
        assertEquals(listOf("netflix://", "https://www.netflix.com/browse"), desktopTarget.preferredPackages)
        assertNull(desktopTarget.storeUri)

        val searchUrl = StreamingDeepLinkBuilder.buildSearchUrl(StreamingService.PRIME_VIDEO, "The Boys")
        assertTrue(searchUrl.contains("primevideo.com"))
        assertTrue(searchUrl.contains("The+Boys"))

        val disneySearch = StreamingDeepLinkBuilder.buildSearchUrl(StreamingService.DISNEY_PLUS, "Andor")
        assertEquals(StreamingService.DISNEY_PLUS.webHomeUrl, disneySearch)
        assertTrue(!disneySearch.contains("/search"))

        assertTrue(StreamingDeepLinkBuilder.isDirectServiceDeepLink("nflx://www.netflix.com/title/80057281", StreamingService.NETFLIX))
        assertTrue(StreamingDeepLinkBuilder.isDirectServiceDeepLink("https://www.disneyplus.com/browse/entity-123", StreamingService.DISNEY_PLUS))
        assertTrue(StreamingDeepLinkBuilder.isDirectServiceDeepLink("https://www.primevideo.com/detail/0ABC", StreamingService.PRIME_VIDEO))
        assertTrue(!StreamingDeepLinkBuilder.isDirectServiceDeepLink("https://www.themoviedb.org/movie/555/watch?locale=DE", StreamingService.NETFLIX))
        assertTrue(!StreamingDeepLinkBuilder.isDirectServiceDeepLink("https://www.netflix.com/search?q=Dune", StreamingService.NETFLIX))

        val tmdbTitle = StreamingTitle(
            id = "tmdb:555",
            title = "Dune",
            service = StreamingService.NETFLIX,
            webUrl = "https://www.themoviedb.org/movie/555/watch?locale=DE",
        )
        val tmdbTvTarget = StreamingDeepLinkBuilder.buildForTitle(tmdbTitle, StreamingPlatform.ANDROID_TV)
        assertEquals("https://www.themoviedb.org/movie/555/watch?locale=DE", tmdbTvTarget.fallbackUri)
        assertEquals("Dune", tmdbTvTarget.searchQuery)
        assertTrue(!StreamingDeepLinkBuilder.isDirectServiceDeepLink(tmdbTvTarget.primaryUri, StreamingService.NETFLIX))
    }

    @Test
    fun `tmdb client prefers seerr proxy and falls back to direct tmdb`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            // First request hits Seerr proxy successfully.
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "results": [
                        {
                          "id": 101,
                          "mediaType": "movie",
                          "title": "Dune",
                          "overview": "Sci-fi epic",
                          "posterPath": "/dune.jpg",
                          "releaseDate": "2021-10-22",
                          "voteAverage": 8.0,
                          "watchProviderIds": [8, 337]
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            val baseUrl = server.url("").toString().trimEnd('/')
            val client = TmdbWatchProviderClient(tmdbBaseUrl = "$baseUrl/tmdb")
            val cfg = StreamingConfig(
                seerrUrl = baseUrl,
                seerrApiKey = "test-seerr-key",
                tmdbApiToken = "test-tmdb-token",
                regionCode = "DE",
                useSeerrProxy = true,
            )
            val seerrRes = client.fetchTrending(cfg, StreamingContentType.MOVIE)
            assertTrue(seerrRes.isSuccess)
            val seerrItems = seerrRes.getOrThrow()
            assertEquals(1, seerrItems.size)
            assertEquals("Dune", seerrItems[0].title)
            assertEquals(StreamingService.NETFLIX, seerrItems[0].service)
            assertEquals(2, seerrItems[0].availabilities.size)
            val firstReq = server.takeRequest()
            assertTrue(firstReq.path!!.startsWith("/api/v1/discover/movies"))
            assertEquals("test-seerr-key", firstReq.getHeader("X-Api-Key"))

            // Second call: Seerr returns 502 -> falls back to direct TMDB discover.
            server.enqueue(MockResponse().setResponseCode(502))
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "results": [
                        {
                          "id": 202,
                          "media_type": "tv",
                          "name": "The Bear",
                          "poster_path": "/bear.jpg",
                          "first_air_date": "2022-06-23",
                          "vote_average": 8.6,
                          "watch/providers": {
                            "results": {
                              "DE": {
                                "flatrate": [{ "provider_id": 337 }]
                              }
                            }
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            val fallbackRes = client.fetchTrending(cfg, StreamingContentType.SERIES)
            assertTrue(fallbackRes.isSuccess)
            val fallbackItems = fallbackRes.getOrThrow()
            assertEquals(1, fallbackItems.size)
            assertEquals(StreamingService.DISNEY_PLUS, fallbackItems[0].service)
            assertEquals("The Bear", fallbackItems[0].title)
            assertEquals(2022, fallbackItems[0].year)
            server.takeRequest() // failed Seerr request
            val tmdbReq = server.takeRequest()
            assertTrue(tmdbReq.path!!.startsWith("/tmdb/discover/tv"))
            assertTrue(tmdbReq.path!!.contains("watch_region=DE"))
            assertEquals("Bearer test-tmdb-token", tmdbReq.getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `catalog merger deduplicates enriches and ranks by intent and recency`() {
        val now = 1_700_000_000_000L
        val session = StreamingTitle(
            id = "sess:1",
            title = "Fallout",
            service = StreamingService.PRIME_VIDEO,
            source = StreamingSource.MEDIA_SESSION,
            lastInteractionMs = now - 60_000L,
        )
        val watchNext = StreamingTitle(
            id = "wn:1",
            title = "Dune: Part Two",
            service = StreamingService.NETFLIX,
            contentType = StreamingContentType.MOVIE,
            source = StreamingSource.WATCH_NEXT,
            progressRatio = 0.45f,
            lastInteractionMs = now - 120_000L,
            deepLinkUri = "https://www.netflix.com/watch/123",
        )
        val tmdbDuplicate = StreamingTitle(
            id = "tmdb:movie:693134:netflix",
            title = "Dune: Part Two",
            subtitle = "Desert epic sequel",
            service = StreamingService.NETFLIX,
            contentType = StreamingContentType.MOVIE,
            source = StreamingSource.TMDB_TRENDING,
            tmdbId = 693134,
            posterUrl = "https://image.tmdb.org/t/p/w500/dune2.jpg",
            rating = 8.4,
            availabilities = listOf(ProviderAvailability(StreamingService.PRIME_VIDEO, "DE")),
        )
        val trendingOnly = StreamingTitle(
            id = "tmdb:tv:999:disney_plus",
            title = "Andor",
            service = StreamingService.DISNEY_PLUS,
            contentType = StreamingContentType.SERIES,
            source = StreamingSource.TMDB_TRENDING,
            tmdbId = 999,
            rating = 8.5,
        )

        val merged = StreamingCatalogMerger.merge(
            watchNext = listOf(watchNext),
            mediaSessionHistory = listOf(session),
            tmdbPicks = listOf(tmdbDuplicate, trendingOnly),
            nowMs = now,
        )
        assertEquals(3, merged.size)
        assertEquals("Fallout", merged[0].title)
        val mergedDune = merged.first { it.title == "Dune: Part Two" }
        assertEquals(StreamingSource.WATCH_NEXT, mergedDune.source)
        assertEquals(693134, mergedDune.tmdbId)
        assertNotNull(mergedDune.posterUrl)
        assertEquals("https://www.netflix.com/watch/123", mergedDune.deepLinkUri)
        assertTrue(mergedDune.availabilities.any { it.service == StreamingService.PRIME_VIDEO })

        val defaultShelves = StreamingCatalogMerger.buildShelves(merged)
        assertTrue(defaultShelves.any { it.id == "continue_watching" })
        assertFalse(defaultShelves.any { it.id == "trending_all" })
        assertFalse(defaultShelves.any { it.id == "disney_plus_picks" })

        val attributed = merged.map {
            if (it.id == trendingOnly.id) {
                it.copy(availabilities = listOf(ProviderAvailability(StreamingService.DISNEY_PLUS, "DE")))
            } else {
                it
            }
        }
        val withTrending = StreamingCatalogMerger.buildShelves(attributed, includeTrending = true)
        assertTrue(withTrending.any { it.id == "trending_all" })
        assertTrue(withTrending.any { it.id == "disney_plus_picks" })
    }

    @Test
    fun `tmdb client resolves regional watch providers with LRU cache`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val client = TmdbWatchProviderClient(tmdbBaseUrl = "$baseUrl/tmdb")
            val cfg = StreamingConfig(
                useSeerrProxy = false,
                tmdbApiToken = "tok-providers",
                regionCode = "DE",
            )
            // Discover returns movie WITHOUT embedded watch providers (must NOT stay stuck on Disney+)
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "results": [
                        {
                          "id": 555,
                          "title": "Dark Matter",
                          "poster_path": "/dm.jpg",
                          "release_date": "2024-05-01"
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "id": 555,
                      "results": {
                        "DE": {
                          "link": "https://www.themoviedb.org/movie/555/watch?locale=DE",
                          "flatrate": [{ "provider_id": 8 }],
                          "rent": [{ "provider_id": 9 }]
                        }
                      }
                    }
                    """.trimIndent(),
                ),
            )
            val first = client.fetchTrending(cfg, StreamingContentType.MOVIE).getOrThrow()
            assertEquals(1, first.size)
            assertEquals(StreamingService.NETFLIX, first[0].service)
            assertEquals("https://www.themoviedb.org/movie/555/watch?locale=DE", first[0].webUrl)
            assertEquals(2, first[0].availabilities.size)
            assertTrue(first[0].availabilities.any { it.service == StreamingService.NETFLIX && it.isFlatrate })
            assertTrue(first[0].availabilities.any { it.service == StreamingService.PRIME_VIDEO && it.isRentOrBuy })
            server.takeRequest() // discover
            val wpReq = server.takeRequest()
            assertEquals("/tmdb/movie/555/watch/providers", wpReq.path)

            // Second discover call for same movie must hit LRU cache without a second /watch/providers call
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "results": [
                        {
                          "id": 555,
                          "title": "Dark Matter",
                          "poster_path": "/dm.jpg",
                          "release_date": "2024-05-01"
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            val second = client.fetchTrending(cfg, StreamingContentType.MOVIE).getOrThrow()
            assertEquals(StreamingService.NETFLIX, second[0].service)
            assertEquals(3, server.requestCount) // discover + wp + discover (NO second wp call!)
        } finally {
            server.shutdown()
        }
    }
}
