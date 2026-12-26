// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto

import de.faserf.cinemaproto.api.DvrScheduleResult
import de.faserf.cinemaproto.api.DvrSeriesTimer
import de.faserf.cinemaproto.api.DvrTimer
import de.faserf.cinemaproto.api.LiveTvDvrApi
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.MultiFacetFilterQuery
import de.faserf.cinemaproto.requests.SeerrMediaType
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DvrMetadataPersonPluginsTest {
    @Test
    fun `live tv dvr supports timers, defaults, series timers, and conflict detection`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "GET" && request.path?.startsWith("/LiveTv/Timers/Defaults") == true ->
                    MockResponse().setBody("""{"ChannelId":"ch1","ProgramId":"pg1","PrePaddingSeconds":60,"PostPaddingSeconds":180,"KeepUntil":"UntilDeleted"}""")
                request.method == "GET" && request.path?.startsWith("/LiveTv/Timers") == true ->
                    MockResponse().setBody(
                        """{"Items":[{"Id":"t1","Name":"News","ChannelId":"ch1","StartDate":"2026-06-01T20:00:00Z","EndDate":"2026-06-01T21:00:00Z","Status":"New"}]}""",
                    )
                request.method == "POST" && request.path == "/LiveTv/Timers" -> {
                    val body = request.body.readUtf8()
                    if (body.contains("conflict")) MockResponse().setResponseCode(409).setBody("Tuner busy")
                    else MockResponse().setResponseCode(204)
                }
                request.method == "DELETE" && request.path == "/LiveTv/Timers/t2" ->
                    MockResponse().setResponseCode(204)
                request.method == "GET" && request.path == "/LiveTv/SeriesTimers" ->
                    MockResponse().setBody("""{"Items":[{"Id":"st1","Name":"Show","RecordNewOnly":true,"Days":["Monday"]}]}""")
                request.method == "POST" && request.path == "/LiveTv/SeriesTimers" ->
                    MockResponse().setResponseCode(204)
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val api = MediaServerApiClient(
                MediaServerConfig("s1", "JF", MediaServerKind.JELLYFIN, listOf(base), userId = "u1", token = "tok"),
                OkHttpClient(),
            )
            val defaults = api.liveTvDvr.getTimerDefaults("pg1")
            assertEquals(60, defaults.prePaddingSeconds)
            val existing = api.liveTvDvr.getTimers()
            assertEquals("News", existing.single().name)

            val okTimer = defaults.toTimer(
                fallbackName = "Ok",
                fallbackChannelId = "ch1",
                fallbackStartIso = "2026-06-01T22:00:00Z",
                fallbackEndIso = "2026-06-01T23:00:00Z",
            )
            assertTrue(api.liveTvDvr.scheduleTimerChecked(okTimer, maxConcurrentTuners = 1) is DvrScheduleResult.Scheduled)
            api.liveTvDvr.cancelTimer("t2")

            assertEquals("st1", api.liveTvDvr.getSeriesTimers().single().id)
            api.liveTvDvr.createSeriesTimer(DvrSeriesTimer(name = "Daily Show"))

            val overlapping = DvrTimer(
                id = "t-ov",
                name = "Sports",
                channelId = "ch2",
                startDateIso = "2026-06-01T20:30:00Z",
                endDateIso = "2026-06-01T21:30:00Z",
            )
            assertNotNull(LiveTvDvrApi.detectConflicts(overlapping, existing, maxConcurrentTuners = 1))
            val localResult = api.liveTvDvr.scheduleTimerChecked(overlapping, maxConcurrentTuners = 1)
            assertTrue(localResult is DvrScheduleResult.Conflicted)

            val serverConflictTimer = DvrTimer(
                id = "t-409",
                name = "conflict",
                channelId = "ch2",
                startDateIso = "2026-06-02T20:00:00Z",
                endDateIso = "2026-06-02T21:00:00Z",
            )
            val serverResult = api.liveTvDvr.scheduleTimerChecked(serverConflictTimer, maxConcurrentTuners = 1)
            assertTrue(serverResult is DvrScheduleResult.Conflicted)
            assertTrue((serverResult as DvrScheduleResult.Conflicted).conflict.reason.contains("Tuner busy"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `metadata edit strips trickplay, mirrors emby genre and tag items, fetches remote images, and uploads base64`() = runTest {
        val server = MockWebServer()
        var savedJson: JSONObject? = null
        var uploadedContentType: String? = null
        var uploadedBody: String? = null
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "GET" && request.path == "/Users/u1/Items/mv1" -> MockResponse().setBody(
                    """{"Id":"mv1","Name":"Dune","Genres":["Sci-Fi"],"GenreItems":[{"Name":"Sci-Fi","Id":"g1"}],"Tags":["4k"],"TagItems":[{"Name":"4k","Id":"tag1"}],"Trickplay":{"ms":{"320":{}}}}""",
                )
                request.method == "POST" && request.path == "/Items/mv1" -> {
                    savedJson = JSONObject(request.body.readUtf8())
                    MockResponse().setResponseCode(204)
                }
                request.method == "GET" && request.path?.startsWith("/Items/mv1/RemoteImages") == true -> MockResponse().setBody(
                    """{"TotalRecordCount":1,"Providers":["TMDB"],"Images":[{"ProviderName":"TMDB","Url":"https://img/p.jpg","Width":1000,"Height":1500}]}""",
                )
                request.method == "POST" && request.path == "/Items/mv1/Images/Primary" -> {
                    uploadedContentType = request.getHeader("Content-Type")
                    uploadedBody = request.body.readUtf8()
                    MockResponse().setResponseCode(204)
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val api = MediaServerApiClient(
                MediaServerConfig("e1", "Emby", MediaServerKind.EMBY, listOf(base), userId = "u1", token = "tok"),
                OkHttpClient(),
            )
            val editable = api.metadataEdit.getEditableItem("mv1")
            val updated = editable.copy(
                genres = listOf("Sci-Fi", "Adventure"),
                tags = listOf("4k", "hdr"),
            )
            api.metadataEdit.updateItemMetadata(updated)
            val saved = savedJson ?: throw AssertionError("Expected POST /Items/mv1 payload")
            assertFalse(saved.has("Trickplay"))
            val genreItems = saved.getJSONArray("GenreItems")
            assertEquals(2, genreItems.length())
            assertEquals("g1", genreItems.getJSONObject(0).getString("Id"))
            assertEquals("Adventure", genreItems.getJSONObject(1).getString("Name"))
            val tagItems = saved.getJSONArray("TagItems")
            assertEquals("tag1", tagItems.getJSONObject(0).getString("Id"))

            val remote = api.metadataEdit.searchRemoteImages("mv1", type = "Primary")
            assertEquals("https://img/p.jpg", remote.images.single().url)

            api.metadataEdit.uploadArtworkBase64("mv1", "Primary", "data:image/png;base64,iVBORw0KGgo=", "image/png")
            assertTrue(uploadedContentType?.startsWith("image/png") == true)
            assertEquals("iVBORw0KGgo=", uploadedBody)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `person details, multi-facet filters, and faserf plugins api work end to end`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path?.startsWith("/Persons/per1") == true -> MockResponse().setBody(
                    """{"Id":"per1","Name":"Rebecca Ferguson","Overview":"Actor","ProductionLocations":["Stockholm"],"ProviderIds":{"Tmdb":"933238"}}""",
                )
                request.path?.startsWith("/Items/Filters") == true -> MockResponse().setBody(
                    """{"Genres":["Sci-Fi","Drama"],"Tags":["classic"],"OfficialRatings":["PG-13"],"Years":[2021,2024]}""",
                )
                request.path?.startsWith("/Users/u1/Items") == true -> MockResponse().setBody(
                    """{"TotalRecordCount":1,"Items":[{"Id":"mv1","Name":"Dune","Type":"Movie"}]}""",
                )
                request.path == "/api/youtubePlugin/status" -> MockResponse().setBody(
                    """{"enabled":true,"version":"1.2.0","subscriptionCount":4,"activeJobs":1}""",
                )
                request.path == "/AiSearch/Health" -> MockResponse().setBody(
                    """{"healthy":true,"provider":"ollama","model":"qwen3","indexedItems":500}""",
                )
                request.path == "/AiSearch/Recommend" -> MockResponse().setBody(
                    """{"recommendations":[{"itemId":"mv1","title":"Dune","score":0.95,"reason":"Matches sci-fi"}]}""",
                )
                request.path == "/AiSearch/Interview" -> MockResponse().setBody(
                    """{"sessionId":"sess1","question":"Pick a mood","options":["Epic","Cozy"],"isComplete":false}""",
                )
                request.path?.startsWith("/AiSearch/Matches") == true -> MockResponse().setBody(
                    """{"matches":[{"itemId":"mv2","title":"Arrival","similarityScore":0.91}]}""",
                )
                request.path == "/AiSearch/Explain" -> MockResponse().setBody(
                    """{"itemId":"mv1","explanation":"Great cinematography","confidence":0.9}""",
                )
                request.path?.startsWith("/AiSearch/Suggestarr/Feed") == true -> MockResponse().setBody(
                    """{"items":[{"title":"Interstellar","tmdbId":157336}]}""",
                )
                request.path == "/StreamHub/Status" -> MockResponse().setBody(
                    """{"healthy":true,"version":"2.0.0","liveTvChannelCount":12,"aiSearchEnabled":true}""",
                )
                request.path == "/StreamHub/LiveTv/playlist.m3u" -> MockResponse().setBody("#EXTM3U\n#EXTINF:-1,Test\nhttp://s/1")
                request.path == "/api/embyPlugin/status" -> MockResponse().setBody(
                    """{"healthy":true,"version":"0.9.0","pairedServers":2,"syncedItems":400}""",
                )
                request.path == "/EmbyJellyfin/Score" && request.method == "POST" -> MockResponse().setBody(
                    """{"tmdbId":438631,"score":92.0,"existingCopies":2,"recommendDuplicateBlock":true,"reason":"Already exists"}""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val api = MediaServerApiClient(
                MediaServerConfig("s1", "JF", MediaServerKind.JELLYFIN, listOf(base), userId = "u1", token = "tok"),
                OkHttpClient(),
            )
            val person = api.personAndFilters.getPersonDetail("per1")
            assertEquals("Rebecca Ferguson", person.name)
            assertEquals("933238", person.externalIds.tmdbId)

            val facets = api.personAndFilters.getFilters(parentId = "lib1")
            assertEquals(listOf(2021, 2024), facets.years)
            val filtered = api.personAndFilters.queryItemsByFacets(
                MultiFacetFilterQuery(genres = listOf("Sci-Fi"), years = listOf(2021)),
            )
            assertEquals("Dune", filtered.items.single().name)

            assertEquals(4, api.faserfPlugins.getYoutubePluginStatus().subscriptionCount)
            assertTrue(api.faserfPlugins.getAiSearchHealth().healthy)
            assertEquals("Dune", api.faserfPlugins.getAiRecommendations("desert sci-fi").single().title)
            assertEquals("sess1", api.faserfPlugins.submitAiInterview().sessionId)
            assertEquals("Arrival", api.faserfPlugins.getAiMatches("mv1").single().title)
            assertEquals("Great cinematography", api.faserfPlugins.explainAiRecommendation("mv1").summary)
            assertEquals(157336, api.faserfPlugins.getSuggestarrFeed().single().tmdbId)
            assertEquals(12, api.faserfPlugins.getStreamHubStatus().liveTvChannelCount)
            assertTrue(api.faserfPlugins.fetchStreamHubLiveTvPlaylist().startsWith("#EXTM3U"))
            assertEquals(2, api.faserfPlugins.getEmbyJellyfinStatus().pairedServers)
            val scorer = api.faserfPlugins.asSeerrDuplicateScorer()
            val scored = scorer.scoreCandidate(SeerrMediaType.MOVIE, 438631, null, null, false)
            assertEquals(92.0, scored?.score ?: 0.0, 0.001)
            assertEquals(2, scored?.existingCopies)
        } finally {
            server.shutdown()
        }
    }
}
