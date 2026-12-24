package de.faserf.mediacore

import de.faserf.mediacore.resolvers.WaterfallStreamResolver
import de.faserf.mediacore.sync.MediaHubApi
import de.faserf.mediacore.sync.MediaHubLibrarySection
import de.faserf.mediacore.sync.MediaHubMultiProviderApi
import de.faserf.mediacore.sync.MediaHubProviderParsers
import de.faserf.mediacore.sync.MusicSourceProvider
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaHubMultiProviderTest {
    private val jsonType = "application/json".toMediaType()
    private val baseUrl = "https://hub.example.invalid"

    private fun fakeClient(
        recorded: MutableList<Request> = mutableListOf(),
        handler: (Request) -> Pair<Int, String>,
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val req = chain.request()
            recorded += req
            val (code, body) = handler(req)
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code in 200..299) "OK" else "ERR")
                .body(body.toResponseBody(jsonType))
                .build()
        }
        .build()

    @Test
    fun `provider enum maps aliases cleanly`() {
        assertEquals(MusicSourceProvider.SPOTIFY, MusicSourceProvider.fromRaw("private.spotify.cdp.bridge"))
        assertEquals(MusicSourceProvider.YOUTUBE_MUSIC, MusicSourceProvider.fromRaw("ytmusic"))
        assertEquals(MusicSourceProvider.YOUTUBE_MUSIC, MusicSourceProvider.fromRaw("InnerTube"))
        assertEquals(MusicSourceProvider.SOUNDCLOUD, MusicSourceProvider.fromRaw("soundcloud"))
        assertEquals(MusicSourceProvider.JELLYFIN, MusicSourceProvider.fromRaw("jellyfin"))
        assertEquals(MusicSourceProvider.EMBY, MusicSourceProvider.fromRaw("emby"))
        assertEquals(MusicSourceProvider.RADIO, MusicSourceProvider.fromRaw("icecast_radio"))
        assertEquals(MusicSourceProvider.LOCAL, MusicSourceProvider.fromRaw("ncs_default"))
        assertEquals(MusicSourceProvider.ALL, MusicSourceProvider.fromRaw(""))
    }

    @Test
    fun `searchFiltered parses multi-provider items and applies source filter`() = runTest {
        val requests = mutableListOf<Request>()
        val payload = """
            {
              "query": "synthwave",
              "sources": ["spotify", "youtube_music", "soundcloud"],
              "items": [
                {"id": "sp:1", "title": "Nightcall", "artist": "Kavinsky", "provider": "spotify", "duration_s": 258, "artwork": "https://cdn.example.invalid/1.jpg"},
                {"id": "dQw4w9WgXcQ", "title": "Resonance", "artist": "Home", "provider": "youtube_music", "duration_s": 212, "has_lyrics": true},
                {"id": "sc:3", "title": "Sunset", "artist": "The Midnight", "provider": "soundcloud", "duration_ms": 240000}
              ]
            }
        """.trimIndent()
        val api = MediaHubApi({ baseUrl }, { "secret-tok" }, fakeClient(requests) { 200 to payload })
        val multi = MediaHubMultiProviderApi(api, sponsorBlockBaseUrl = "https://sb.example.invalid")

        val all = multi.searchFiltered("synthwave", limit = 15, itemType = "track", source = MusicSourceProvider.ALL)
        assertEquals(3, all.items.size)
        assertEquals(
            listOf(MusicSourceProvider.SPOTIFY, MusicSourceProvider.YOUTUBE_MUSIC, MusicSourceProvider.SOUNDCLOUD),
            all.sources,
        )
        assertEquals("dQw4w9WgXcQ", all.items[1].effectiveVideoId)
        assertEquals(240_000L, all.items[2].durationMs)
        assertTrue(requests.last().url.encodedQuery.orEmpty().contains("limit=15"))
        assertTrue(requests.last().url.encodedQuery.orEmpty().contains("item_type=track"))
        assertFalse(requests.last().url.encodedQuery.orEmpty().contains("source="))

        val ytOnly = multi.searchFiltered("synthwave", source = MusicSourceProvider.YOUTUBE_MUSIC)
        assertEquals(1, ytOnly.items.size)
        assertEquals(MusicSourceProvider.YOUTUBE_MUSIC, ytOnly.items.first().provider)
        assertTrue(requests.last().url.encodedQuery.orEmpty().contains("source=youtube_music"))
    }

    @Test
    fun `fetchHomeShelves and fetchLibrarySection parse shelves, bridge, and extensions`() = runTest {
        val requests = mutableListOf<Request>()
        val api = MediaHubApi({ baseUrl }, { "tok" }, fakeClient(requests) { req ->
            when {
                req.url.encodedPath == "/api/v1/home" -> 200 to """
                    {
                      "shelves": [
                        {
                          "id": "quick-picks",
                          "title": "Quick Picks",
                          "layout": "featured",
                          "items": [
                            {"title": "Track A", "artist": "Artist A", "provider": "spotify", "duration_s": 180}
                          ]
                        }
                      ]
                    }
                """.trimIndent()
                req.url.encodedPath == "/api/v1/library" -> 200 to """
                    {
                      "section": "liked",
                      "bridge": {
                        "liked": [
                          {"id": "sp:99", "title": "Liked Song", "artist": "Artist B", "duration_s": 200}
                        ]
                      },
                      "extensions": [
                        {
                          "extension_id": "soundcloud",
                          "result": [
                            {
                              "id": "sc-shelf",
                              "title": "SoundCloud Likes",
                              "items": [
                                {"id": "sc:44", "title": "SC Track", "artist": "DJ", "provider": "soundcloud"}
                              ]
                            }
                          ]
                        }
                      ]
                    }
                """.trimIndent()
                else -> 404 to "{}"
            }
        })
        val multi = MediaHubMultiProviderApi(api)

        val home = multi.fetchHomeShelves()
        assertEquals(1, home.size)
        assertEquals("Quick Picks", home.first().title)
        assertEquals(180_000L, home.first().items.first().durationMs)

        val liked = multi.fetchLibrarySection(MediaHubLibrarySection.LIKED)
        assertEquals(2, liked.size)
        assertEquals(MusicSourceProvider.SPOTIFY, liked[0].items.first().provider)
        assertEquals(MusicSourceProvider.SOUNDCLOUD, liked[1].items.first().provider)
        assertEquals("section=liked", requests.last().url.encodedQuery)
    }

    @Test
    fun `resolveStreamUrl handles upstream headers, avoids token leak, and falls back to playback stream`() = runTest {
        var failResolve = false
        val api = MediaHubApi({ baseUrl }, { "hub-token" }, fakeClient { req ->
            when {
                req.url.encodedPath == "/api/v1/resolve/stream" && !failResolve -> 200 to """
                    {
                      "resolved": true,
                      "source": {
                        "extension_id": "youtube_music",
                        "result": {
                          "url": "https://cdn.example.invalid/audio/stream.m3u8",
                          "quality": "256k",
                          "headers": {"User-Agent": "CustomAgent/1.0"}
                        }
                      }
                    }
                """.trimIndent()
                else -> 503 to "{}"
            }
        })
        val multi = MediaHubMultiProviderApi(api)

        val stream = multi.resolveStreamUrl("yt:1", provider = MusicSourceProvider.YOUTUBE_MUSIC, qualityKbps = 256)
        assertNotNull(stream)
        assertEquals("https://cdn.example.invalid/audio/stream.m3u8", stream!!.url)
        assertTrue(stream.isHls)
        assertEquals("CustomAgent/1.0", stream.headers["User-Agent"])
        assertNull(stream.headers["Authorization"])
        assertTrue(stream.proxyFallbackUrl.startsWith("$baseUrl/api/v1/stream/proxy?url="))

        failResolve = true
        val fallback = multi.resolveStreamUrl("sp:77", provider = MusicSourceProvider.SPOTIFY, qualityKbps = 320)
        assertNotNull(fallback)
        assertEquals(
            "$baseUrl/api/v1/audio/stream?track_id=sp%3A77",
            fallback!!.url,
        )
        assertEquals("Bearer hub-token", fallback.headers["Authorization"])
        assertEquals(fallback.url, fallback.proxyFallbackUrl)
        assertTrue(fallback.isProxied)
    }

    @Test
    fun `lyrics parser handles structured syllables, LRC strings, and offset endpoints`() = runTest {
        val api = MediaHubApi({ baseUrl }, { "tok" }, fakeClient { req ->
            when (req.url.encodedPath) {
                "/api/v1/resolve/lyrics" -> 200 to """
                    {
                      "lyrics": [
                        {
                          "extension_id": "lrclib",
                          "result": {
                            "synced_lyrics": "[00:10.50]First line\n[00:14.00]Second line"
                          }
                        },
                        {
                          "extension_id": "betterlyrics",
                          "result": {
                            "track_id": "t1",
                            "offset_ms": 150,
                            "lines": [
                              {
                                "start_ms": 1000,
                                "end_ms": 3000,
                                "original": "Hello world",
                                "syllables": [{"text": "Hello", "start_ms": 1000, "end_ms": 1800}]
                              }
                            ]
                          }
                        }
                      ]
                    }
                """.trimIndent()
                "/api/v1/lyrics/offset/t1" -> 200 to """{"track_id": "t1", "offset_ms": 250}"""
                else -> 404 to "{}"
            }
        })
        val multi = MediaHubMultiProviderApi(api)

        val lyrics = multi.fetchLyrics("Hello", "Artist", durationMs = 200_000L, trackId = "t1")
        assertNotNull(lyrics)
        assertEquals("betterlyrics", lyrics!!.provider)
        assertTrue(lyrics.isSynced)
        assertEquals(150, lyrics.offsetMs)
        assertEquals("Hello world", lyrics.lines.first().text)
        assertEquals(1, lyrics.lines.first().syllables.size)

        val lrcLines = MediaHubProviderParsers.parseLrc("[00:05.25]Line One\n[01:02.5]Line Two")
        assertEquals(2, lrcLines.size)
        assertEquals(5_250L, lrcLines[0].startMs)
        assertEquals(62_500L, lrcLines[1].startMs)
        assertEquals(250, multi.fetchLyricOffsetMs("t1"))
        assertEquals(250, multi.saveLyricOffsetMs("t1", 250))
    }

    @Test
    fun `sponsorblock segments parse and bridge to WaterfallStreamResolver`() = runTest {
        val sbJson = """
            [
              {"category": "intro", "segment": [0.0, 12.5], "UUID": "u1", "actionType": "skip"},
              {"category": "sponsor", "segment": [45.0, 60.25], "UUID": "u2", "actionType": "skip"}
            ]
        """.trimIndent()
        val api = MediaHubApi({ baseUrl }, { "tok" }, fakeClient { 200 to sbJson })
        val multi = MediaHubMultiProviderApi(api, sponsorBlockBaseUrl = "https://sb.example.invalid")

        val segs = multi.fetchSponsorSegments("dQw4w9WgXcQ")
        assertEquals(2, segs.size)
        assertEquals(12_500L, segs[0].endMs)
        val skipTarget = WaterfallStreamResolver.findSkipTargetMs(50_000L, segs.map { it.toCoreSegment() })
        assertEquals(60_250L, skipTarget)
    }

    @Test
    fun `AI mood recommendations and playlist generation work natively`() = runTest {
        val api = MediaHubApi({ baseUrl }, { "tok" }, fakeClient { req ->
            when (req.url.encodedPath) {
                "/api/v1/ecosystem/music/recommendations" -> 200 to """
                    {"tracks": [{"id": "t1", "title": "Chill Wave", "artist": "Synth", "provider": "youtube_music"}]}
                """.trimIndent()
                "/api/v1/ecosystem/music/ai-playlist" -> 200 to """
                    {"id": "ai-focus", "title": "Deep Focus", "tracks": [{"id": "t2", "title": "Pulse", "artist": "Ambient", "provider": "spotify"}]}
                """.trimIndent()
                else -> 404 to "{}"
            }
        })
        val multi = MediaHubMultiProviderApi(api)

        val recs = multi.fetchAiMoodRecommendations(mood = "chill", limit = 5)
        assertEquals(1, recs.size)
        assertEquals(MusicSourceProvider.YOUTUBE_MUSIC, recs.first().provider)

        val playlist = multi.generateAiPlaylist(mood = "focus", prompt = "coding beats", limit = 8)
        assertNotNull(playlist)
        assertEquals("Deep Focus", playlist!!.title)
        assertEquals(MusicSourceProvider.SPOTIFY, playlist.items.first().provider)
    }
}
