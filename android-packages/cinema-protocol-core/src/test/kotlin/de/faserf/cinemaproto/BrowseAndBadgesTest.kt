// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto

import de.faserf.cinemaproto.api.BrowseQueryOptions
import de.faserf.cinemaproto.api.ExternalIds
import de.faserf.cinemaproto.api.MediaBadgeParser
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaItemParser
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.MediaSource
import de.faserf.cinemaproto.api.MediaStream
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseAndBadgesTest {
    @Test
    fun `dedupeByExternalId merges duplicates across jellyfin and emby preserving alternatives`() {
        val jfCopy = MediaItem(
            id = "jf-10",
            serverId = "jf",
            serverKind = MediaServerKind.JELLYFIN,
            name = "Arrival",
            type = "Movie",
            externalIds = ExternalIds(tmdbId = "329865", imdbId = "tt2543164"),
            lastPlayedDate = "2026-01-10T20:00:00Z",
        )
        val embyCopy = MediaItem(
            id = "em-22",
            serverId = "em",
            serverKind = MediaServerKind.EMBY,
            name = "Arrival",
            type = "Movie",
            externalIds = ExternalIds(tmdbId = "329865"),
            lastPlayedDate = "2026-01-09T18:00:00Z",
        )
        val unique = MediaItem(
            id = "jf-99",
            serverId = "jf",
            serverKind = MediaServerKind.JELLYFIN,
            name = "Heat",
            type = "Movie",
            externalIds = ExternalIds(tmdbId = "949"),
        )
        val deduped = MediaItemParser.dedupeByExternalId(listOf(embyCopy, jfCopy, unique))
        assertEquals(2, deduped.size)
        assertEquals("jf-10", deduped[0].primary.id)
        assertTrue(deduped[0].hasMultipleCopies)
        assertEquals(listOf("em-22"), deduped[0].alternatives.map { it.id })
        assertEquals("Heat", deduped[1].primary.name)
    }

    @Test
    fun `badge parser extracts 4K, Dolby Vision profile, HDR10+, Atmos, and lossless audio`() {
        val source = MediaSource(
            id = "src-1",
            container = "mkv",
            streams = listOf(
                MediaStream(
                    index = 0,
                    type = "Video",
                    codec = "hevc",
                    width = 3840,
                    height = 2160,
                    bitDepth = 10,
                    videoRange = "HDR",
                    videoRangeType = "DOVIWithHDR10Plus",
                    videoDoViTitle = "DV Profile 8.1",
                ),
                MediaStream(
                    index = 1,
                    type = "Audio",
                    codec = "truehd",
                    title = "English TrueHD Atmos 7.1",
                    channels = 8,
                    isDefault = true,
                ),
            ),
        )
        val badges = MediaBadgeParser.parse(source)
        assertEquals("4K", badges.resolutionLabel)
        assertEquals("HEVC", badges.videoCodec)
        assertEquals(10, badges.bitDepth)
        assertTrue(badges.hasDolbyVision)
        assertEquals(8, badges.dolbyVisionProfile)
        assertEquals("DV P8 / HDR10+", badges.hdrLabel)
        assertEquals("TrueHD", badges.audioCodec)
        assertEquals("7.1", badges.audioChannelsLabel)
        assertTrue(badges.hasAtmos)
        assertTrue(badges.hasLosslessAudio)
        assertTrue(badges.labels.contains("Dolby Atmos"))
    }

    @Test
    fun `browse api covers libraries, resume, next up, alpha counts, extras, and mutations`() = runTest {
        val server = MockWebServer()
        val seenMethods = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seenMethods.add("${request.method} ${request.path?.substringBefore('?')}")
                return when {
                    request.path == "/Users/u1/Views" -> MockResponse().setBody(
                        """{"Items":[{"Id":"lib-1","Name":"Movies","CollectionType":"movies","ChildCount":42}]}""",
                    )
                    request.path?.startsWith("/Users/u1/Items/Resume") == true -> MockResponse().setBody(
                        """{"Items":[{"Id":"m1","Name":"Dune","Type":"Movie","ProviderIds":{"Tmdb":"438631"},"RemoteTrailers":[{"Url":"https://www.youtube.com/watch?v=dQw4w9WgXcQ"}],"Trickplay":{"ms1":{"320":{"Width":320,"Height":180,"TileWidth":10,"TileHeight":10,"ThumbnailCount":50,"Interval":10000}}}}]}""",
                    )
                    request.path?.startsWith("/Shows/NextUp") == true -> MockResponse().setBody(
                        """{"Items":[{"Id":"e1","Name":"Pilot","Type":"Episode","ParentIndexNumber":1,"IndexNumber":1}]}""",
                    )
                    request.path?.startsWith("/Users/u1/Items/m1/SpecialFeatures") == true -> MockResponse().setBody(
                        """[{"Id":"ex1","Name":"Behind the Scenes","Type":"Video"}]""",
                    )
                    request.path?.startsWith("/Users/u1/FavoriteItems/m1") == true -> MockResponse().setResponseCode(200)
                    request.path?.startsWith("/Users/u1/PlayedItems/m1") == true -> MockResponse().setResponseCode(200)
                    request.path?.startsWith("/Users/u1/Items") == true -> MockResponse().setBody(
                        """{"TotalRecordCount":3,"Items":[
                            {"Id":"a1","Name":"Alien","SortName":"Alien","Type":"Movie"},
                            {"Id":"a2","Name":"Avatar","SortName":"Avatar","Type":"Movie"},
                            {"Id":"z1","Name":"1917","SortName":"1917","Type":"Movie"}
                        ]}""",
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val cfg = MediaServerConfig("s1", "Test", MediaServerKind.JELLYFIN, listOf(base), userId = "u1", token = "t1")
            val api = MediaServerApiClient(cfg, OkHttpClient())

            assertEquals("Movies", api.browse.getLibraries().single().name)
            val resume = api.browse.getContinueWatching().single()
            assertEquals("Dune", resume.name)
            assertEquals(listOf("https://www.youtube.com/watch?v=dQw4w9WgXcQ"), resume.remoteTrailers)
            assertEquals(320, resume.trickplay.single().width)
            assertEquals("Pilot", api.browse.getNextUp().single().name)
            assertEquals("Behind the Scenes", api.browse.getSpecialFeatures("m1").single().name)

            val alpha = api.browse.getAlphabeticalIndexCounts("lib-1")
            assertEquals(2, alpha.first { it.letter == "A" }.count)
            assertEquals(1, alpha.first { it.letter == "#" }.count)

            val folder = api.browse.getFolderItems("lib-1")
            assertEquals(3, folder.totalRecordCount)

            val shuffled = api.browse.shuffleLibrary("lib-1", limit = 3)
            assertEquals(3, shuffled.size)

            api.browse.setFavorite("m1", true)
            api.browse.setPlayed("m1", false)
            assertTrue(seenMethods.contains("POST /Users/u1/FavoriteItems/m1"))
            assertTrue(seenMethods.contains("DELETE /Users/u1/PlayedItems/m1"))

            val filtered = api.browse.getMovies("lib-1", BrowseQueryOptions(genres = listOf("Sci-Fi")))
            assertEquals(3, filtered.items.size)
        } finally {
            server.shutdown()
        }
    }
}
