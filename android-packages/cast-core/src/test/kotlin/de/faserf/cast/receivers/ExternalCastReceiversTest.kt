// SPDX-License-Identifier: MIT
package de.faserf.cast.receivers

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalCastReceiversTest {
    @Test
    fun `ws cast frame protocol roundtrips video audio and stop frames`() {
        val videoPayload = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x11, 0x22)
        val encodedVideo = WsCastFrameProtocol.encode(isAudio = false, timestampUs = 123_456L, payload = videoPayload)
        val decodedVideo = WsCastFrameProtocol.decode(encodedVideo)
        assertFalse(decodedVideo.isAudio)
        assertFalse(decodedVideo.isStop)
        assertEquals(123_456L, decodedVideo.timestampUs)
        assertArrayEquals(videoPayload, decodedVideo.payload)
        assertTrue(WsCastFrameProtocol.isAnnexB(decodedVideo.payload))

        val audioPayload = byteArrayOf(1, 2, 3, 4)
        val decodedAudio = WsCastFrameProtocol.decode(WsCastFrameProtocol.encode(isAudio = true, timestampUs = 999L, payload = audioPayload))
        assertTrue(decodedAudio.isAudio)
        assertArrayEquals(audioPayload, decodedAudio.payload)

        val decodedStop = WsCastFrameProtocol.decode(WsCastFrameProtocol.encode(isAudio = false, timestampUs = 0L, payload = ByteArray(0), isStop = true))
        assertTrue(decodedStop.isStop)

        val legacy = WsCastFrameProtocol.decode(byteArrayOf(0x67, 0x42))
        assertFalse(legacy.isAudio)
        assertTrue(WsCastFrameProtocol.isAnnexB(WsCastFrameProtocol.ensureAnnexB(legacy.payload)))
    }

    @Test
    fun `dlna soap parser handles actions and rejects xxe`() {
        val setUri = """
            <s:Envelope><s:Body><u:SetAVTransportURI>
              <CurrentURI>http://example.local/video.mp4?a=1&amp;b=2</CurrentURI>
              <CurrentURIMetaData>&lt;DIDL-Lite&gt;&lt;item&gt;&lt;dc:title&gt;Demo Movie&lt;/dc:title&gt;&lt;/item&gt;&lt;/DIDL-Lite&gt;</CurrentURIMetaData>
            </u:SetAVTransportURI></s:Body></s:Envelope>
        """.trimIndent()
        val parsed = DlnaDmrReceiver.parseSoapRequest("SetAVTransportURI", setUri)
        val play = parsed.event as IncomingExternalCastEvent.PlayUrl
        assertEquals("http://example.local/video.mp4?a=1&b=2", play.url)
        assertEquals("Demo Movie", play.title)

        val seek = DlnaDmrReceiver.parseSoapRequest("Seek", "<Target>01:02:03</Target>")
        assertEquals(3_723_000L, (seek.event as IncomingExternalCastEvent.SeekMs).positionMs)
        assertEquals("1:02:03", DlnaDmrReceiver.formatDlnaTime(3_723_000L))

        val vol = DlnaDmrReceiver.parseSoapRequest("SetVolume", "<DesiredVolume>77</DesiredVolume>")
        assertEquals(77, (vol.event as IncomingExternalCastEvent.SetVolume).volumePercent)

        var threw = false
        try {
            DlnaDmrReceiver.parseSoapRequest("Play", "<!DOCTYPE foo [<!ENTITY xxe SYSTEM 'file:///etc/passwd'>]><x/>")
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun `youtube lounge parser decodes playlist and transport events`() {
        val raw = """
            12
            [[1,["setPlaylist",{"videoId":"dQw4w9WgXcQ","listId":"PL123","currentTime":"42.5"}]],[2,["pause"]],[3,["seekTo",{"newTime":"90"}]],[4,["setVolume",{"volume":"65"}]],[5,["stopVideo"]]]
        """.trimIndent()
        val events = YouTubeLoungeReceiver.parseLoungeEvents(raw)
        assertEquals(5, events.size)
        val yt = events[0] as IncomingExternalCastEvent.PlayYouTubeVideo
        assertEquals("dQw4w9WgXcQ", yt.videoId)
        assertEquals("PL123", yt.listId)
        assertEquals(42L, yt.startSeconds)
        assertTrue(events[1] is IncomingExternalCastEvent.Pause)
        assertEquals(90_000L, (events[2] as IncomingExternalCastEvent.SeekMs).positionMs)
        assertEquals(65, (events[3] as IncomingExternalCastEvent.SetVolume).volumePercent)
        assertTrue(events[4] is IncomingExternalCastEvent.Stop)
    }
}
