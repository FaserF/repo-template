// SPDX-License-Identifier: MIT
package de.faserf.mediacore.deeplink

import de.faserf.mediacore.engine.SpectralBadgeFormatter
import de.faserf.mediacore.network.MusicStreamHttpPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CentralizedMediaParityTest {
    @Test
    fun `parses spotify web, intl, uri, short links, jam, socialsession, and blend`() {
        val track = MusicDeepLinkParser.parse("https://open.spotify.com/intl-de/track/4PTG3Z6ehGkBFwjybzWkR8?si=abc")
        assertNotNull(track)
        assertEquals("spotify", track!!.provider)
        assertEquals(MusicDeepLinkKind.TRACK, track.kind)
        assertEquals("4PTG3Z6ehGkBFwjybzWkR8", track.id)

        val uriTrack = MusicDeepLinkParser.parse("spotify:track:4PTG3Z6ehGkBFwjybzWkR8")
        assertEquals(MusicDeepLinkKind.TRACK, uriTrack!!.kind)

        val collab = MusicDeepLinkParser.parse("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?pt=tok123")
        assertEquals(MusicDeepLinkKind.PLAYLIST, collab!!.kind)
        assertEquals("tok123", collab.collabTokenPt)

        val short = MusicDeepLinkParser.parse("https://spotify.link/abcDEF123")
        assertEquals(MusicDeepLinkKind.SHORT_LINK, short!!.kind)

        val jam = MusicDeepLinkParser.parse("https://open.spotify.com/jam/sess-42")
        assertEquals(MusicDeepLinkKind.JAM, jam!!.kind)
        assertEquals("sess-42", jam.id)

        val social = MusicDeepLinkParser.parse("https://open.spotify.com/socialsession/soc-99")
        assertEquals(MusicDeepLinkKind.SOCIAL_SESSION, social!!.kind)

        val blend = MusicDeepLinkParser.parse("https://open.spotify.com/blend/invitation/bl-7")
        assertEquals(MusicDeepLinkKind.BLEND, blend!!.kind)
        assertEquals("bl-7", blend.id)
    }

    @Test
    fun `parses youtube music watch, playlist, browse, channel, and music radio youtu-be`() {
        val watch = MusicDeepLinkParser.parse("https://music.youtube.com/watch?v=K4DyBUG242c&list=RDAMVMK4DyBUG242c")
        assertEquals("youtube_music", watch!!.provider)
        assertEquals(MusicDeepLinkKind.TRACK, watch.kind)
        assertEquals("K4DyBUG242c", watch.id)
        assertEquals("RDAMVMK4DyBUG242c", watch.playlistId)

        val pl = MusicDeepLinkParser.parse("https://music.youtube.com/playlist?list=PL123456")
        assertEquals(MusicDeepLinkKind.PLAYLIST, pl!!.kind)
        assertEquals("PL123456", pl.id)

        val browse = MusicDeepLinkParser.parse("https://music.youtube.com/browse/MPREb_abc123")
        assertEquals(MusicDeepLinkKind.BROWSE, browse!!.kind)
        assertEquals("MPREb_abc123", browse.id)

        val radioShort = MusicDeepLinkParser.parse("https://youtu.be/K4DyBUG242c?list=RDAMVMK4DyBUG242c")
        assertEquals(MusicDeepLinkKind.TRACK, radioShort!!.kind)

        val plainVideo = MusicDeepLinkParser.parse("https://youtu.be/K4DyBUG242c")
        assertNull(plainVideo)
    }

    @Test
    fun `spectral badge formatter deduplicates identical codec labels`() {
        assertEquals("LOCAL · Original", SpectralBadgeFormatter.format("", 0, "LOCAL · Original"))
        assertEquals("Hi-Res Verified · 24 kHz", SpectralBadgeFormatter.format("Hi-Res Verified", 24000, "FLAC"))
        assertEquals("Lossless Verified · FLAC", SpectralBadgeFormatter.format("Lossless Verified", 0, "FLAC"))
    }

    @Test
    fun `stream http policy keeps cdn scope headers without leaking auth tokens`() {
        assertEquals("googlevideo.com", MusicStreamHttpPolicy.cdnHeaderScope("https://rr2---sn-4g5ednsd.googlevideo.com/videoplayback"))
        val stripped = MusicStreamHttpPolicy.stripAuthHeaders(mapOf("User-Agent" to "VR/1", "Authorization" to "Bearer secret", "X-Emby-Token" to "jf"))
        assertEquals(mapOf("User-Agent" to "VR/1"), stripped)
        val headers = MusicStreamHttpPolicy.resolveHeadersForRequest(
            requestUrl = "https://jf2.example.invalid:8096/Audio/1/stream",
            mediaHubUrl = "https://hub.example.invalid",
            mediaHubToken = "hub",
            extraJellyfinOrigins = mapOf("https://jf2.example.invalid:8096" to "tok2"),
        )
        assertEquals("tok2", headers["X-Emby-Token"])
        assertEquals("tok2", headers["X-MediaBrowser-Token"])
        assertEquals("MediaBrowser Token=\"tok2\"", headers["Authorization"])
    }

    @Test
    fun `direct playable stream url check rejects webpage watch and track links`() {
        org.junit.Assert.assertFalse(MusicStreamHttpPolicy.isDirectPlayableStreamUrl("https://music.youtube.com/watch?v=K4DyBUG242c"))
        org.junit.Assert.assertFalse(MusicStreamHttpPolicy.isDirectPlayableStreamUrl("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC"))
        org.junit.Assert.assertFalse(MusicStreamHttpPolicy.isDirectPlayableStreamUrl("https://youtu.be/K4DyBUG242c"))
        org.junit.Assert.assertFalse(MusicStreamHttpPolicy.isDirectPlayableStreamUrl("spotify:track:4uLU6hMCjMI75M1A2tKUQC"))
        org.junit.Assert.assertFalse(MusicStreamHttpPolicy.isDirectPlayableStreamUrl("https://soundcloud.com/artist/song"))
        org.junit.Assert.assertTrue(MusicStreamHttpPolicy.isDirectPlayableStreamUrl("file:///sdcard/song.flac"))
        org.junit.Assert.assertTrue(MusicStreamHttpPolicy.isDirectPlayableStreamUrl("content://media/external/audio/1"))
        org.junit.Assert.assertTrue(MusicStreamHttpPolicy.isDirectPlayableStreamUrl("https://rr1---sn-abc.googlevideo.com/videoplayback?itag=140"))
        org.junit.Assert.assertTrue(MusicStreamHttpPolicy.isDirectPlayableStreamUrl("https://hub.example.invalid/api/v1/stream/yt:K4DyBUG242c"))
        org.junit.Assert.assertTrue(MusicStreamHttpPolicy.isDirectPlayableStreamUrl("https://ice1.somafm.com/groovesalad-128-mp3", provider = "radio"))
    }
}
