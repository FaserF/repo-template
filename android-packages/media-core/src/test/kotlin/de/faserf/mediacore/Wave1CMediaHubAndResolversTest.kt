// SPDX-License-Identifier: MIT
package de.faserf.mediacore

import de.faserf.mediacore.resolvers.CrossServiceHttpFetcher
import de.faserf.mediacore.resolvers.CrossServiceLinkResolver
import de.faserf.mediacore.resolvers.CrossServiceLookupBackend
import de.faserf.mediacore.resolvers.CrossServiceTrackMeta
import de.faserf.mediacore.resolvers.MediaEntityKind
import de.faserf.mediacore.resolvers.MusicService
import de.faserf.mediacore.sync.MediaHubApi
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave1CMediaHubAndResolversTest {
    private val jsonType = "application/json".toMediaType()
    private val baseUrl = "https://hub.example.invalid"

    private data class RecordedCall(
        val method: String,
        val path: String,
        val query: String?,
        val authHeader: String?,
        val body: String,
    )

    private fun recordingClient(
        calls: MutableList<RecordedCall>,
        responseBody: String = """{"ok":true}""",
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val req: Request = chain.request()
            val buf = Buffer()
            req.body?.writeTo(buf)
            calls += RecordedCall(
                method = req.method,
                path = req.url.encodedPath,
                query = req.url.encodedQuery,
                authHeader = req.header("Authorization"),
                body = buf.readUtf8(),
            )
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(responseBody.toResponseBody(jsonType))
                .build()
        }
        .build()

    @Test
    fun `updateQueue sends top-level JSONArray matching routes_playback contract`() = runTest {
        val calls = mutableListOf<RecordedCall>()
        val api = MediaHubApi({ baseUrl }, { "tok-123" }, recordingClient(calls))

        val items = JSONArray()
            .put(JSONObject().put("id", "t1").put("title", "Song One"))
            .put(JSONObject().put("id", "t2").put("title", "Song Two"))
        val res = api.updateQueue(items)

        assertTrue(res.ok)
        assertEquals(1, calls.size)
        val call = calls.first()
        assertEquals("POST", call.method)
        assertEquals("/api/v1/user/queue", call.path)
        assertEquals("Bearer tok-123", call.authHeader)
        assertTrue("Queue body must be a top-level JSON array", call.body.trim().startsWith("["))
        val parsed = JSONArray(call.body)
        assertEquals(2, parsed.length())
        assertEquals("t1", parsed.getJSONObject(0).getString("id"))
    }

    @Test
    fun `toggleLike and removeLike match canonical user like REST endpoints`() = runTest {
        val calls = mutableListOf<RecordedCall>()
        val api = MediaHubApi({ baseUrl }, { "tok-abc" }, recordingClient(calls))

        api.toggleLike(trackId = "sp:42", liked = true, title = "Midnight", artist = "Luna")
        api.toggleLike(trackId = "sp:42", liked = false)
        api.removeLike(trackId = "sp:42", title = "Midnight")

        assertEquals(3, calls.size)
        assertEquals("/api/v1/user/like", calls[0].path)
        assertEquals("liked=true", calls[0].query)
        val body0 = JSONObject(calls[0].body)
        assertEquals("sp:42", body0.getString("id"))
        assertEquals("Midnight", body0.getString("title"))

        assertEquals("POST", calls[1].method)
        assertEquals("liked=false", calls[1].query)

        assertEquals("DELETE", calls[2].method)
        assertEquals("/api/v1/user/like", calls[2].path)
        assertTrue(calls[2].query.orEmpty().contains("track_id=sp%3A42"))
        assertTrue(calls[2].query.orEmpty().contains("title=Midnight"))
    }

    @Test
    fun `playbackStreamUrl audioStreamUrl and auth header helpers follow canonical formats`() {
        val api = MediaHubApi({ "https://hub.example.invalid/" }, { "secret-jwt" })

        assertEquals(
            "https://hub.example.invalid/api/v1/playback/stream?track_id=tr%201&provider=spotify&bitrate=320",
            api.playbackStreamUrl("tr 1", provider = "Spotify", bitrate = 320),
        )
        assertEquals(
            "https://hub.example.invalid/api/v1/playback/stream?track_id=tr%3A2&bitrate=1411",
            api.playbackStreamUrl("tr:2", provider = "all", bitrate = 2000),
        )
        assertEquals(
            "https://hub.example.invalid/api/v1/audio/stream?track_id=abc%20123",
            api.audioStreamUrl("abc 123"),
        )
        assertEquals(
            "https://hub.example.invalid/api/v1/audio/stream?track_id=abc&fmt=flac",
            api.audioStreamUrl("abc", format = "FLAC"),
        )

        assertEquals("Bearer secret-jwt", api.authHeaderValue())
        assertEquals(
            mapOf("X-Client" to "tv", "Authorization" to "Bearer secret-jwt"),
            api.authHeaders(mapOf("X-Client" to "tv")),
        )
        assertTrue(api.isOwnOrigin("https://hub.example.invalid/api/v1/audio/stream?track_id=1"))
        assertFalse(api.isOwnOrigin("https://cdn.other.invalid/audio.flac"))
        assertEquals(
            "Bearer secret-jwt",
            api.headersForStreamUrl("https://hub.example.invalid/api/v1/playback/stream?track_id=1")["Authorization"],
        )
        assertNull(
            api.headersForStreamUrl("https://cdn.other.invalid/audio.flac")["Authorization"],
        )
    }

    @Test
    fun `cross service link resolver parses all six services and strips tracking params`() {
        val sp = CrossServiceLinkResolver.parse("https://open.spotify.com/intl-de/track/4cOdK2wGLETKBW3PvgPWqT?si=abc123&utm_source=copy-link")
        assertNotNull(sp)
        assertEquals(MusicService.SPOTIFY, sp!!.service)
        assertEquals(MediaEntityKind.TRACK, sp.kind)
        assertEquals("4cOdK2wGLETKBW3PvgPWqT", sp.entityId)
        assertEquals("https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT", sp.canonicalUrl)
        assertEquals(setOf("si", "utm_source"), sp.strippedTrackingParams)

        val spUri = CrossServiceLinkResolver.parse("spotify:album:1DFixLWuPkv3KT3TnV35m3")
        assertEquals(MediaEntityKind.ALBUM, spUri!!.kind)
        assertEquals("1DFixLWuPkv3KT3TnV35m3", spUri.entityId)

        val ytm = CrossServiceLinkResolver.parse("https://music.youtube.com/watch?v=dQw4w9WgXcQ&si=xyz&feature=share&pp=ygU")
        assertEquals(MusicService.YOUTUBE_MUSIC, ytm!!.service)
        assertEquals(MediaEntityKind.TRACK, ytm.kind)
        assertEquals("https://music.youtube.com/watch?v=dQw4w9WgXcQ", ytm.canonicalUrl)
        assertEquals(setOf("si", "feature", "pp"), ytm.strippedTrackingParams)

        val ytShort = CrossServiceLinkResolver.parse("https://youtu.be/dQw4w9WgXcQ?si=trackme&t=1m30s")
        assertEquals(MusicService.YOUTUBE, ytShort!!.service)
        assertEquals(90L, ytShort.startSeconds)
        assertEquals(setOf("si"), ytShort.strippedTrackingParams)

        val apple = CrossServiceLinkResolver.parse("https://music.apple.com/de/album/test-album/1440857781?i=1440857786&ls=1&utm_campaign=share")
        assertEquals(MusicService.APPLE_MUSIC, apple!!.service)
        assertEquals(MediaEntityKind.TRACK, apple.kind)
        assertEquals("1440857786", apple.entityId)
        assertEquals("1440857781", apple.secondaryId)
        assertEquals("de", apple.storefront)
        assertTrue("utm_campaign" in apple.strippedTrackingParams)

        val deezer = CrossServiceLinkResolver.parse("https://www.deezer.com/de/track/3135556?utm_medium=mobile")
        assertEquals(MusicService.DEEZER, deezer!!.service)
        assertEquals("3135556", deezer.entityId)
        assertEquals("https://www.deezer.com/track/3135556", deezer.canonicalUrl)

        val tidal = CrossServiceLinkResolver.parse("https://listen.tidal.com/browse/track/77610756?u=share&utm_term=1")
        assertEquals(MusicService.TIDAL, tidal!!.service)
        assertEquals("77610756", tidal.entityId)
        assertEquals("https://tidal.com/browse/track/77610756", tidal.canonicalUrl)
    }

    @Test
    fun `cross service resolver enriches ISRC via ListenBrainz and resolves Deezer and iTunes`() = runTest {
        val fetcher = CrossServiceHttpFetcher { url ->
            when {
                url.startsWith("https://api.listenbrainz.org/") -> """
                    {
                      "recording_mbid": "mbid-1",
                      "recording_name": "Harder, Better, Faster, Stronger",
                      "artist_credit_name": "Daft Punk",
                      "metadata": {"recording": {"isrcs": ["GBDUW0000059"]}}
                    }
                """.trimIndent()
                url.startsWith("https://api.deezer.com/2.0/track/isrc:GBDUW0000059") -> """
                    {
                      "id": 3135556,
                      "title": "Harder, Better, Faster, Stronger",
                      "isrc": "GBDUW0000059",
                      "link": "https://www.deezer.com/track/3135556",
                      "artist": {"name": "Daft Punk"}
                    }
                """.trimIndent()
                url.startsWith("https://itunes.apple.com/search") -> """
                    {
                      "results": [
                        {
                          "trackId": 697195787,
                          "trackName": "Harder, Better, Faster, Stronger",
                          "artistName": "Daft Punk",
                          "trackViewUrl": "https://music.apple.com/us/album/discovery/697194953?i=697195787&uo=4&utm_source=api"
                        }
                      ]
                    }
                """.trimIndent()
                else -> null
            }
        }

        val resolved = CrossServiceLinkResolver.resolve(
            rawUrl = "https://open.spotify.com/track/5W3cjX2J3tjhG8zb6u0qHn?si=stripme",
            metadata = CrossServiceTrackMeta(title = "Harder, Better, Faster, Stronger", artist = "Daft Punk"),
            fetcher = fetcher,
        )

        assertNotNull(resolved)
        assertEquals("GBDUW0000059", resolved!!.metadata?.isrc)
        assertEquals(2, resolved.matches.size)
        assertEquals(MusicService.DEEZER, resolved.matches[0].service)
        assertEquals(CrossServiceLookupBackend.ISRC_INDEX, resolved.matches[0].matchedVia)
        assertEquals(MusicService.APPLE_MUSIC, resolved.matches[1].service)
        assertFalse(resolved.matches[1].canonicalUrl.contains("utm_source"))
    }
}
