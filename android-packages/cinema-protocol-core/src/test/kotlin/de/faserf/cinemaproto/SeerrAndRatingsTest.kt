// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto

import de.faserf.cinemaproto.api.ExternalIds
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.ratings.RatingSource
import de.faserf.cinemaproto.ratings.RatingsAggregator
import de.faserf.cinemaproto.ratings.RatingsConfig
import de.faserf.cinemaproto.requests.SeerrClient
import de.faserf.cinemaproto.requests.SeerrMediaStatus
import de.faserf.cinemaproto.requests.SeerrMediaType
import de.faserf.cinemaproto.vault.MediaServerKind
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeerrAndRatingsTest {
    @Test
    fun `seerr client handles trending, tv seasons, 4k per-season request, and external id match`() = runTest {
        val server = MockWebServer()
        var lastRequestBody = ""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path?.startsWith("/api/v1/discover/trending") == true -> MockResponse().setBody(
                    """{"totalResults":2,"results":[
                        {"id":100,"mediaType":"movie","title":"Interstellar","releaseDate":"2014-11-05","mediaInfo":{"status":5,"tmdbId":100}},
                        {"id":200,"mediaType":"tv","name":"Severance","firstAirDate":"2022-02-18","mediaInfo":{"status":2,"tmdbId":200,"tvdbId":371980}}
                    ]}""",
                )
                request.path == "/api/v1/tv/200" -> MockResponse().setBody(
                    """{"id":200,"name":"Severance","genres":[{"name":"Drama"}],"seasons":[
                        {"seasonNumber":1,"name":"Season 1","episodeCount":9},
                        {"seasonNumber":2,"name":"Season 2","episodeCount":10}
                    ],"mediaInfo":{"status":4,"seasons":[{"seasonNumber":1,"status":5},{"seasonNumber":2,"status":2}]}}""",
                )
                request.path == "/api/v1/request" && request.method == "POST" -> {
                    lastRequestBody = request.body.readUtf8()
                    MockResponse().setBody(
                        """{"id":77,"type":"tv","status":2,"is4k":true,"media":{"tmdbId":200},"seasons":[{"seasonNumber":2}]}""",
                    )
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val client = SeerrClient(base, apiKey = "seerr-key", httpClient = OkHttpClient())

            val trending = client.getTrending().items
            assertEquals(2, trending.size)
            assertEquals(SeerrMediaStatus.AVAILABLE, trending[0].status)

            val libItems = listOf(
                MediaItem(
                    id = "m-1",
                    serverId = "jf",
                    serverKind = MediaServerKind.JELLYFIN,
                    name = "Interstellar",
                    type = "Movie",
                    externalIds = ExternalIds(tmdbId = "100"),
                ),
            )
            val matches = SeerrClient.matchLibraryAvailability(trending, libItems)
            assertTrue(matches[0].isInLibrary)
            assertEquals("tmdbId", matches[0].matchedBy)
            assertEquals("Available in Library", matches[0].inlineStatusLabel)
            assertEquals("Pending", matches[1].inlineStatusLabel)

            val details = client.getTvDetails(200)
            assertEquals(2, details.seasons.size)
            assertEquals(SeerrMediaStatus.AVAILABLE, details.seasons[0].status)

            val res = client.requestTvSeasons(
                tmdbId = 200,
                seasons = listOf(2),
                is4k = true,
                serverId = 1,
                profileId = 4,
                rootFolder = "/tv-4k",
            )
            assertEquals(77, res.requestId)
            assertTrue(res.is4k)
            assertEquals(listOf(2), res.requestedSeasons)

            val sent = JSONObject(lastRequestBody)
            assertEquals(SeerrMediaType.TV.wireName, sent.getString("mediaType"))
            assertTrue(sent.getBoolean("is4k"))
            assertEquals(4, sent.getInt("profileId"))
            assertEquals("/tv-4k", sent.getString("rootFolder"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `ratings aggregator parses mdblist and gracefully skips missing keys or http errors`() = runTest {
        val emptyAgg = RatingsAggregator(RatingsConfig())
        val skipped = emptyAgg.fetchRatings("movie", imdbId = "tt1375666")
        assertTrue(skipped.ratings.isEmpty())
        assertTrue(skipped.errors.isEmpty())

        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """{"score":88,"ratings":[
                    {"source":"imdb","value":8.8,"score":88,"votes":2500000},
                    {"source":"tomatoes","value":87,"score":87},
                    {"source":"metacritic","value":74,"score":74},
                    {"source":"letterboxd","value":4.2,"score":84},
                    {"source":"tmdb","value":8.4,"score":84}
                ]}""",
            ),
        )
        server.enqueue(MockResponse().setResponseCode(500))
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val agg = RatingsAggregator(RatingsConfig(mdbListApiKey = "k1", mdbListBaseUrl = base))
            val result = agg.fetchRatings("movie", imdbId = "tt1375666")
            assertEquals(6, result.ratings.size)
            assertEquals(8.8, result.bySource(RatingSource.IMDB)!!.value, 0.01)
            assertEquals(87.0, result.bySource(RatingSource.ROTTEN_TOMATOES_CRITIC)!!.value, 0.01)
            assertEquals(4.2, result.bySource(RatingSource.LETTERBOXD)!!.value, 0.01)
            assertNotNull(result.compositeScore100)

            val degraded = agg.fetchRatings("movie", imdbId = "tt9999999")
            assertTrue(degraded.ratings.isEmpty())
            assertEquals(1, degraded.errors.size)
        } finally {
            server.shutdown()
        }
    }
}
