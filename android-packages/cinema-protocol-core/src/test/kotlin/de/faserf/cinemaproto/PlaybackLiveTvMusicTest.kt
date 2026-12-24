// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto

import de.faserf.cinemaproto.api.LibraryEventsSocket
import de.faserf.cinemaproto.api.MediaChapter
import de.faserf.cinemaproto.api.MediaSegmentType
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.MediaSocketEvent
import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.cinemaproto.api.SearchApi
import de.faserf.cinemaproto.api.StreamQualityPreset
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

class PlaybackLiveTvMusicTest {
    @Test
    fun `playback api resolves direct vs hls, trickplay, segments, subtitles, and sessions`() = runTest {
        val server = MockWebServer()
        val postedPaths = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "POST") postedPaths.add(request.path?.substringBefore('?').orEmpty())
                return when {
                    request.path?.startsWith("/Items/v1/PlaybackInfo") == true -> MockResponse().setBody(
                        """{"PlaySessionId":"ps-9","MediaSources":[{"Id":"ms-1","Container":"mkv","Bitrate":30000000,"SupportsDirectPlay":true}]}""",
                    )
                    request.path == "/MediaSegments/v1" -> MockResponse().setBody(
                        """{"Items":[{"Id":"seg1","Type":"Intro","StartTicks":100000000,"EndTicks":900000000}]}""",
                    )
                    request.path == "/MediaSegments/v2" -> MockResponse().setResponseCode(404)
                    request.path == "/Episode/v2/IntroTimestamps" -> MockResponse().setBody(
                        """{"IntroStart":12.5,"IntroEnd":75.0}""",
                    )
                    request.path?.startsWith("/Items/v1/RemoteSearch/Subtitles/eng") == true -> MockResponse().setBody(
                        """[{"Id":"sub-1","Name":"English SRT","ProviderName":"OpenSubtitles","Format":"srt","IsHashMatch":true}]""",
                    )
                    request.path?.startsWith("/Items/v1/RemoteSearch/Subtitles/sub-1") == true -> MockResponse().setResponseCode(204)
                    request.path?.startsWith("/Sessions/Playing") == true -> MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val cfg = MediaServerConfig("s1", "Test", MediaServerKind.JELLYFIN, listOf(base), userId = "u1", token = "tok")
            val api = MediaServerApiClient(cfg, OkHttpClient())

            val direct = api.playback.resolvePlayback("v1", quality = StreamQualityPreset.ORIGINAL)
            assertTrue(direct.isDirectPlay)
            assertTrue(direct.streamUrl.contains("/Videos/v1/stream.mkv"))

            val hls = api.playback.resolvePlayback("v1", quality = StreamQualityPreset.Q_720P_4M)
            assertTrue(hls.isHlsTranscode)
            assertTrue(hls.streamUrl.contains("master.m3u8"))

            val nativeSeg = api.playback.getMediaSegments("v1").single()
            assertEquals(MediaSegmentType.INTRO, nativeSeg.type)
            assertEquals(10_000L, nativeSeg.startPositionMs)

            val embySeg = api.playback.getMediaSegments("v2").single()
            assertEquals("intro_timestamps", embySeg.source)
            assertEquals(12_500L, embySeg.startPositionMs)

            val chapterSeg = api.playback.getMediaSegments(
                "v2",
                fallbackChapters = listOf(MediaChapter("Intro", 0L), MediaChapter("Part 1", 60_000L)),
            )
            assertEquals(1, chapterSeg.size)

            val trickJson = JSONObject("""{"ms-1":{"320":{"Width":320,"Height":180,"TileWidth":10,"TileHeight":10,"ThumbnailCount":250,"Interval":10000}}}""")
            val manifest = api.playback.parseTrickplayManifest("v1", "ms-1", trickJson).single()
            assertEquals(1, manifest.tileIndexForPositionMs(1_050_000L))
            val tileUrl = api.playback.buildTrickplayTileUrl(manifest, 1_050_000L)
            assertTrue(tileUrl.contains("/Videos/v1/Trickplay/320/1.jpg"))
            assertTrue(tileUrl.contains("api_key=tok"))
            val crop = api.playback.buildTrickplayTileCrop(manifest, 1_230_000L)
            assertEquals(23, crop.tileIndexInSheet)
            assertEquals(3, crop.col)
            assertEquals(2, crop.row)
            assertEquals(960, crop.offsetXPx)
            assertEquals(360, crop.offsetYPx)
            assertTrue(crop.tileUrl.contains("api_key=tok"))

            val subs = api.playback.searchRemoteSubtitles("v1", "eng")
            assertTrue(subs.single().isHashMatch)
            api.playback.downloadRemoteSubtitle("v1", "sub-1")
            assertTrue(api.playback.buildSubtitleStreamUrl("v1", "ms-1", 3, "vtt").contains("/Subtitles/3/Stream.vtt"))

            api.playback.reportPlaying("v1", "ms-1", "ps-9", 0L)
            api.playback.reportProgress("v1", "ms-1", "ps-9", 45_000L)
            api.playback.reportStopped("v1", "ms-1", "ps-9", 90_000L)
            assertTrue(postedPaths.contains("/Sessions/Playing"))
            assertTrue(postedPaths.contains("/Sessions/Playing/Progress"))
            assertTrue(postedPaths.contains("/Sessions/Playing/Stopped"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `live tv epg windowing, music lyrics, cross-server search, and socket parser work`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path?.startsWith("/LiveTv/Channels") == true -> MockResponse().setBody(
                    """{"TotalRecordCount":2,"Items":[{"Id":"ch1","Name":"News 1","Number":"1"},{"Id":"ch2","Name":"Sports","Number":"2"}]}""",
                )
                request.path?.startsWith("/LiveTv/Programs") == true -> MockResponse().setBody(
                    """{"TotalRecordCount":3,"Items":[
                        {"Id":"p2","ChannelId":"ch1","Name":"Late News","StartDate":"2026-01-01T22:00:00Z","EndDate":"2026-01-01T23:00:00Z"},
                        {"Id":"p1","ChannelId":"ch1","Name":"Evening News","StartDate":"2026-01-01T20:00:00Z","EndDate":"2026-01-01T21:00:00Z"},
                        {"Id":"p3","ChannelId":"ch2","Name":"Match","StartDate":"2026-01-01T20:00:00Z","EndDate":"2026-01-01T22:00:00Z"}
                    ]}""",
                )
                request.path == "/Audio/tr1/Lyrics" -> MockResponse().setBody(
                    """{"Lyrics":[{"Text":"Hello world","Start":15000000},{"Text":"Line two","Start":45000000}]}""",
                )
                request.path?.startsWith("/Items/tr1/InstantMix") == true -> MockResponse().setBody(
                    """{"Items":[{"Id":"tr2","Name":"Mix Track","Type":"Audio"}]}""",
                )
                request.path?.startsWith("/Persons") == true -> MockResponse().setBody(
                    """{"Items":[{"Id":"per1","Name":"Denis Villeneuve","Type":"Director"}]}""",
                )
                request.path?.startsWith("/Users/u1/Items") == true -> MockResponse().setBody(
                    """{"Items":[{"Id":"mv1","Name":"Blade Runner 2049","Type":"Movie","ProviderIds":{"Tmdb":"335984"}}]}""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val cfg = MediaServerConfig("s1", "Main", MediaServerKind.JELLYFIN, listOf(base), userId = "u1", token = "tok")
            val api = MediaServerApiClient(cfg, OkHttpClient())

            val channels = api.liveTv.getChannels().items
            val grid = api.liveTv.getEpgGridWindow("2026-01-01T20:00:00Z", "2026-01-01T23:00:00Z", channels)
            assertEquals(listOf("Evening News", "Late News"), grid.programsByChannel["ch1"]?.map { it.name })
            assertEquals("Match", grid.programsByChannel["ch2"]?.single()?.name)
            assertTrue(api.liveTv.buildTuneUrl("ch1").contains("/Videos/ch1/master.m3u8"))

            val lyrics = api.music.getLyrics("tr1")
            assertNotNull(lyrics)
            assertTrue(lyrics!!.isSynced)
            assertEquals(1500L, lyrics.lines.first().startMs)
            assertEquals("Mix Track", api.music.getInstantMix("tr1").single().name)
            assertTrue(api.music.buildAudioStreamUrl("tr1", MusicBitratePreset.ORIGINAL).contains("/stream"))
            assertTrue(api.music.buildAudioStreamUrl("tr1", MusicBitratePreset.KBPS_320).contains("AudioBitRate=320000"))

            val cross = SearchApi.searchAcrossServers(listOf(api), "Blade Runner")
            assertEquals("Blade Runner 2049", cross.items.single().primary.name)
            assertEquals("Denis Villeneuve", cross.people.single().name)

            val libEvent = LibraryEventsSocket.parseEvent(
                "s1",
                """{"MessageType":"LibraryChanged","Data":{"ItemsAdded":["a"],"ItemsUpdated":[],"ItemsRemoved":["b"]}}""",
            ) as MediaSocketEvent.LibraryChanged
            assertEquals(listOf("a"), libEvent.itemsAdded)
            assertEquals(listOf("b"), libEvent.itemsRemoved)
            assertFalse(libEvent.itemsAdded.isEmpty())
        } finally {
            server.shutdown()
        }
    }
}
