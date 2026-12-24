package de.faserf.cast.handoff

import de.faserf.cast.googlecast.GoogleCastCodec
import de.faserf.cast.googlecast.GoogleCastTxtParser
import de.faserf.cast.model.CastItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalHandoffAndGoogleCastTest {
    @Test
    fun googleCastTxtParserSeparatesAudioSpeakersGroupsAndTvs() {
        val nestMini = GoogleCastTxtParser.parse(
            serviceName = "Nest-Mini-1",
            host = "192.168.1.20",
            txtAttributes = mapOf("id" to "m1", "fn" to "Kitchen Speaker", "md" to "Google Nest Mini", "ca" to "4"),
        )!!
        assertTrue(nestMini.supportsAudio)
        assertFalse(nestMini.supportsVideo)
        assertEquals(HandoffDeviceCategory.SPEAKER, nestMini.category)

        val group = GoogleCastTxtParser.parse(
            serviceName = "Cast-Group",
            host = "192.168.1.21",
            txtAttributes = mapOf("id" to "g1", "fn" to "All Speakers", "md" to "Google Cast Group", "ca" to "36"),
        )!!
        assertTrue(group.supportsAudio)
        assertFalse(group.supportsVideo)
        assertEquals(HandoffDeviceCategory.SPEAKER_GROUP, group.category)

        val gtv = GoogleCastTxtParser.parse(
            serviceName = "Google-TV-1",
            host = "192.168.1.22",
            txtAttributes = mapOf("id" to "t1", "fn" to "Living Room TV", "md" to "Google TV Streamer", "ca" to "5"),
        )!!
        assertTrue(gtv.supportsAudio)
        assertTrue(gtv.supportsVideo)
        assertEquals(HandoffDeviceCategory.TV_DISPLAY, gtv.category)
    }

    @Test
    fun capabilityFilterIncludesSpeakersForMusicAndExcludesThemForVideo() {
        val speaker = HandoffTarget("gcast:s1", "Kitchen Mini", HandoffProtocol.GOOGLE_CAST, HandoffDeviceCategory.SPEAKER, supportsAudio = true, supportsVideo = false)
        val group = HandoffTarget("gcast:g1", "Downstairs", HandoffProtocol.GOOGLE_CAST, HandoffDeviceCategory.SPEAKER_GROUP, supportsAudio = true, supportsVideo = false)
        val tv = HandoffTarget("gcast:t1", "Living TV", HandoffProtocol.GOOGLE_CAST, HandoffDeviceCategory.TV_DISPLAY, supportsAudio = true, supportsVideo = true)
        val haSpeaker = UniversalHandoffFilter.fromHomeAssistantEntity("media_player.office_speaker", "Office Speaker", "speaker", "idle")!!
        val haTv = UniversalHandoffFilter.fromHomeAssistantEntity("media_player.bedroom_tv", "Bedroom TV", "tv", "paused")!!
        val offline = UniversalHandoffFilter.fromHomeAssistantEntity("media_player.gone", "Gone", "tv", "unavailable")
        assertNull(offline)

        val all = listOf(speaker, group, tv, haSpeaker, haTv)
        val musicTargets = UniversalHandoffFilter.filterForContent(HandoffContentKind.MUSIC_AUDIO, all)
        assertEquals(5, musicTargets.size)
        assertEquals(HandoffDeviceCategory.SPEAKER_GROUP, musicTargets.first().category)

        val youtubeTargets = UniversalHandoffFilter.filterForContent(HandoffContentKind.VIDEO_YOUTUBE, all)
        assertEquals(setOf("gcast:t1", "ha:media_player.bedroom_tv"), youtubeTargets.map { it.id }.toSet())

        val cinemaTargets = UniversalHandoffFilter.filterForContent(HandoffContentKind.CINEMA_VIDEO, all)
        assertEquals(2, cinemaTargets.size)
    }

    @Test
    fun castV2FrameRoundTripsAndLoadJsonHasTimestamp() {
        val src = GoogleCastCodec.CastMessageFrame("sender-0", "receiver-0", GoogleCastCodec.NS_RECEIVER, "{\"type\":\"GET_STATUS\"}")
        val bytes = GoogleCastCodec.encodeFrame(src)
        val decoded = GoogleCastCodec.decodeBody(bytes.copyOfRange(4, bytes.size))
        assertEquals(src, decoded)

        val load = GoogleCastCodec.buildLoadJson(
            requestId = 2,
            contentUrl = "http://example.local/stream.mp3",
            contentType = "audio/mpeg",
            title = "Test Song",
            subtitle = "Artist",
            positionMs = 45_500L,
        )
        assertEquals(45.5, load.getDouble("currentTime"), 0.01)
        assertEquals(3, load.getJSONObject("media").getJSONObject("metadata").getInt("metadataType"))
    }

    @Test
    fun youTubeAndRichMusicQueueCastItemsRoundTripJson() {
        val yt = CastItem.YouTubeVideo(videoId = "dQw4w9WgXcQ", startMs = 12_000L, title = "Demo", sponsorBlock = true)
        val decodedYt = CastItem.fromJson(yt.toJson()) as CastItem.YouTubeVideo
        assertEquals(yt, decodedYt)

        val mq = CastItem.MusicQueue(
            trackIds = listOf("t1", "t2"),
            startIndex = 1,
            startMs = 9_500L,
            title = "Mix",
            shuffle = true,
            repeatMode = "all",
            provider = "jellyfin",
            lyricsOffsetMs = -150L,
            paletteArgb = 0xFF3366FF.toInt(),
        )
        val decodedMq = CastItem.fromJson(mq.toJson()) as CastItem.MusicQueue
        assertEquals(mq, decodedMq)
        assertNotNull(decodedMq.paletteArgb)
    }
}
