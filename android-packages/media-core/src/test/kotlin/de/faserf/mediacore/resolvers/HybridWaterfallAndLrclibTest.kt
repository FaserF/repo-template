// SPDX-License-Identifier: MIT
package de.faserf.mediacore.resolvers

import de.faserf.mediacore.lyrics.LrclibLyricsClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HybridWaterfallAndLrclibTest {
    @Test
    fun hybridWaterfallOrderMatchesContract() = runBlocking {
        assertEquals(
            listOf(
                StreamSourceTier.OFFLINE_CACHE,
                StreamSourceTier.JELLYFIN_DIRECT,
                StreamSourceTier.MEDIA_HUB_SERVER,
                StreamSourceTier.INNERTUBE_DIRECT,
            ),
            WaterfallStreamResolver.HYBRID_AUDIO_WATERFALL_ORDER,
        )
        val called = mutableListOf<StreamSourceTier>()
        val winner = WaterfallStreamResolver.resolveFirst(
            order = WaterfallStreamResolver.HYBRID_AUDIO_WATERFALL_ORDER,
            resolvers = mapOf(
                StreamSourceTier.OFFLINE_CACHE to { called.add(StreamSourceTier.OFFLINE_CACHE); null },
                StreamSourceTier.JELLYFIN_DIRECT to { called.add(StreamSourceTier.JELLYFIN_DIRECT); null },
                StreamSourceTier.MEDIA_HUB_SERVER to { called.add(StreamSourceTier.MEDIA_HUB_SERVER); null },
                StreamSourceTier.INNERTUBE_DIRECT to {
                    called.add(StreamSourceTier.INNERTUBE_DIRECT)
                    TrackCandidate("yt1", "Song", "Artist", 180_000L, streamUrl = "https://example.com/a.m4a", sourceTier = StreamSourceTier.INNERTUBE_DIRECT)
                },
            ),
        )
        assertNotNull(winner)
        assertEquals(StreamSourceTier.INNERTUBE_DIRECT, winner?.sourceTier)
        assertEquals(4, called.size)
    }

    @Test
    fun lrclibParserHandlesSyncedTimestamps() {
        val client = LrclibLyricsClient()
        val lines = client.parseLrc("[00:12.50]Hello world\n[00:15.200]Second line\n[01:02]Third line")
        assertEquals(3, lines.size)
        assertEquals(12_500L, lines[0].startMs)
        assertEquals("Hello world", lines[0].text)
        assertEquals(15_200L, lines[1].startMs)
        assertEquals(62_000L, lines[2].startMs)
    }

    @Test
    fun innerTubeAudioClientExtractsSpotifyIdsAndBestAudio() {
        val client = InnerTubeAudioClient()
        val spId = "4uLU6hMCjMI75M1A2tKUQC"
        assertEquals(spId, client.extractSpotifyTrackId("spotify:track:$spId"))
        assertEquals(spId, client.extractSpotifyTrackId("https://open.spotify.com/track/$spId?si=abc"))
        assertEquals("", client.extractSpotifyTrackId(spId, allowBare = false))
        assertEquals(spId, client.extractSpotifyTrackId(spId, allowBare = true))

        val sample = """
            {"videoDetails":{"title":"Demo","author":"Artist","lengthSeconds":"180"},
             "streamingData":{"adaptiveFormats":[
               {"mimeType":"video/mp4; codecs=\"avc1\"","url":"https://rr1.googlevideo.com/v","bitrate":500000},
               {"mimeType":"audio/webm; codecs=\"opus\"","url":"https://rr1.googlevideo.com/a1","averageBitrate":128000},
               {"mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","url":"https://rr1.googlevideo.com/a2","averageBitrate":129000}
             ]}}
        """.trimIndent()
        val parsed = client.parseBestAudioFormat("abcDEF12345", sample, "TestUA")
        assertNotNull(parsed)
        assertTrue(parsed!!.url.endsWith("/a2"))
        assertEquals("Demo", parsed.title)
    }
}
