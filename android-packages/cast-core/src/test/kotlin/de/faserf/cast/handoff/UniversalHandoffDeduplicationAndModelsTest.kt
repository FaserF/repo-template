package de.faserf.cast.handoff

import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastEvent
import de.faserf.cast.model.CastItem
import de.faserf.cast.model.CastMessageCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalHandoffDeduplicationAndModelsTest {
    @Test
    fun deduplicateAndRankMergesByIpv4AndNormalizedNameWithProtocolPriority() {
        val targets = listOf(
            HandoffTarget("ha:media_player.living_tv", "Living Room TV", HandoffProtocol.HOME_ASSISTANT, HandoffDeviceCategory.TV_DISPLAY, supportsAudio = true, supportsVideo = true),
            HandoffTarget("dlna:tv1", "Living Room TV", HandoffProtocol.DLNA_UPNP, HandoffDeviceCategory.TV_DISPLAY, host = "192.168.1.50", port = 1400, supportsAudio = true, supportsVideo = true),
            HandoffTarget("airplay:tv1", "Living Room TV", HandoffProtocol.AIRPLAY_2, HandoffDeviceCategory.TV_DISPLAY, host = "192.168.1.50", port = 7000, supportsAudio = true, supportsVideo = true),
            HandoffTarget("matter:tv1", "Living Room TV", HandoffProtocol.MATTER_CASTING, HandoffDeviceCategory.TV_DISPLAY, host = "192.168.1.50", port = 5540, supportsAudio = true, supportsVideo = true),
            HandoffTarget("gcast:tv1", "Living Room TV", HandoffProtocol.GOOGLE_CAST, HandoffDeviceCategory.TV_DISPLAY, host = "192.168.1.50", port = 8009, supportsAudio = true, supportsVideo = true),
            HandoffTarget("relay:tv1", "Living Room TV", HandoffProtocol.SERVER_RELAY, HandoffDeviceCategory.TV_DISPLAY, host = "192.168.1.50", supportsAudio = true, supportsVideo = true, roomName = "Living Room"),
            HandoffTarget("peer:tv1", "Living Room TV (4K)", HandoffProtocol.FASERF_PEER, HandoffDeviceCategory.TV_DISPLAY, host = "192.168.1.50", port = 48640, supportsAudio = true, supportsVideo = true),
            HandoffTarget("gcast:speaker", "Kitchen Speaker", HandoffProtocol.GOOGLE_CAST, HandoffDeviceCategory.SPEAKER, host = "192.168.1.60", supportsAudio = true, supportsVideo = false),
            HandoffTarget("peer:self", "This Phone", HandoffProtocol.FASERF_PEER, HandoffDeviceCategory.PHONE_TABLET, host = "192.168.1.99", supportsAudio = true, supportsVideo = true),
        )

        val videoGroups = UniversalHandoffFilter.deduplicateAndRank(HandoffContentKind.CINEMA_VIDEO, targets, localDeviceId = "peer:self")
        assertEquals(1, videoGroups.size)
        val group = videoGroups.first()
        assertEquals("host:192.168.1.50", group.groupId)
        assertEquals("Living Room", group.roomName)
        assertEquals(
            listOf(
                HandoffProtocol.FASERF_PEER,
                HandoffProtocol.SERVER_RELAY,
                HandoffProtocol.GOOGLE_CAST,
                HandoffProtocol.MATTER_CASTING,
                HandoffProtocol.AIRPLAY_2,
                HandoffProtocol.DLNA_UPNP,
                HandoffProtocol.HOME_ASSISTANT,
            ),
            group.routes.map { it.protocol },
        )

        val appGroups = UniversalHandoffFilter.deduplicateAndRank(HandoffContentKind.VIRTUAL_APP, targets, localDeviceId = "peer:self")
        assertEquals(1, appGroups.size)
        assertFalse(appGroups.first().routes.any { it.protocol == HandoffProtocol.GOOGLE_CAST })
        assertFalse(appGroups.first().routes.any { it.protocol == HandoffProtocol.DLNA_UPNP })
        assertFalse(appGroups.first().routes.any { it.protocol == HandoffProtocol.AIRPLAY_2 })
        assertFalse(appGroups.first().routes.any { it.protocol == HandoffProtocol.MATTER_CASTING })
        assertEquals(HandoffProtocol.FASERF_PEER, appGroups.first().primaryRoute.protocol)

        val clipboardGroups = UniversalHandoffFilter.deduplicateAndRank(HandoffContentKind.CLIPBOARD_TEXT, targets)
        assertTrue(clipboardGroups.none { it.host == "192.168.1.60" })
    }

    @Test
    fun allCastItemsAndNewMessagesRoundTripJson() {
        val items = listOf(
            CastItem.Video(
                itemId = "m1",
                startMs = 5_000L,
                mediaIndex = 0,
                mediaSourceId = "src1",
                strict = true,
                audioStreamIndex = 1,
                subtitleStreamIndex = 3,
                streamUrl = "http://192.168.1.10/stream.mp4",
                title = "Feature Film",
                artworkUrl = "http://192.168.1.10/poster.jpg",
            ),
            CastItem.LiveTv("ch1", "101", true),
            CastItem.MusicQueue(listOf("t1", "t2"), startIndex = 1, title = "Playlist"),
            CastItem.YouTubeVideo("abc123XYZ", startMs = 15_000L, title = "Clip", channelName = "Chan", sponsorBlock = false),
            CastItem.CameraStream("camera.front_door", "http://192.168.1.10/cam.m3u8", "Front Door", "http://192.168.1.10/snap.jpg"),
            CastItem.VirtualApp("weather", "/forecast", "Weather", """{"city":"Berlin"}""", "faserf://app/weather"),
            CastItem.WebUrl("https://example.org", "Example", openExternally = true),
            CastItem.ClipboardFile("file", fileName = "doc.pdf", mimeType = "application/pdf", downloadUrl = "http://192.168.1.10/f/1", sizeBytes = 4096L),
            CastItem.ScreenMirror("ws://192.168.1.10/mirror", width = 1920, height = 1080, fps = 60, audioEnabled = true),
            CastItem.TogetherJoin("room-9", "cinema", "m1", startMs = 12_345L),
            CastItem.VoiceCallTransfer("call-7", "continuity_camera", "wss://example.org/rtc", "Alex"),
        )
        items.forEach { item ->
            assertEquals(item, CastItem.fromJson(item.toJson()))
        }

        val transferOut = CastCommand.RequestTransferOut("phone-1", "Pixel")
        assertEquals(transferOut, CastMessageCodec.decodeCommand(CastMessageCodec.encodeCommand(transferOut)))

        val transferState = CastEvent.TransferState("""{"active":true}""")
        assertEquals(transferState, CastMessageCodec.decodeEvent(CastMessageCodec.encodeEvent(transferState)))

        val loadAck = CastEvent.LoadAck(ok = true, code = "ok", message = "playing", itemType = CastItem.TYPE_CAMERA_STREAM)
        assertEquals(loadAck, CastMessageCodec.decodeEvent(CastMessageCodec.encodeEvent(loadAck)))
    }

    @Test
    fun payloadDefaultsLiveActivityAndTogetherStateWork() {
        val payload = UniversalHandoffPayload(
            kind = HandoffContentKind.VIRTUAL_APP,
            title = "Dashboard",
            virtualAppId = "ha_dash",
            multiRoomTargetIds = listOf("a", "b"),
            togetherRoomId = "r1",
        )
        assertTrue(payload.pauseSourceOnSuccess)
        assertEquals(HandoffContentKind.VIRTUAL_APP.requiresVideo, true)
        assertFalse(HandoffContentKind.VIRTUAL_APP.isMedia)
        assertFalse(HandoffContentKind.VIRTUAL_APP.supportsCastWebFallback)
        assertFalse(HandoffContentKind.CLIPBOARD_TEXT.requiresVideo)
        assertTrue(HandoffContentKind.MUSIC_AUDIO.isMedia)

        val live = LiveActivityRecord("act-1", "dev-1", "TV", HandoffContentKind.CINEMA_VIDEO, "Dune", payload = payload)
        assertTrue(live.canPull)
        val room = TogetherRoomState("r1", "cinema", "m1", "dev-1", "Dune", positionMs = 1_000L, isPlaying = true, participants = listOf("dev-1", "dev-2"))
        assertEquals(2, room.participants.size)
    }
}
