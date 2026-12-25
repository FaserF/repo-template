// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto

import de.faserf.cinemaproto.api.CodecResolutionCap
import de.faserf.cinemaproto.api.EmbyBifScrubParser
import de.faserf.cinemaproto.api.JellyfinDeviceProfile
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.StackedScrubPart
import de.faserf.cinemaproto.api.StackedScrubPreviewSource
import de.faserf.cinemaproto.api.StreamQualityPreset
import de.faserf.cinemaproto.api.TrickplayManifest
import de.faserf.cinemaproto.api.VideoCodecCapabilities
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfileAndBifTest {
    @Test
    fun `device profile enforces codec caps, emby av1 exclusion, fmp4 vs live tv ts, and subtitles`() {
        val caps = VideoCodecCapabilities(
            h264 = CodecResolutionCap("h264", maxWidth = 1920, maxHeight = 1080, maxBitDepth = 8),
            hevc = CodecResolutionCap("hevc", maxWidth = 3840, maxHeight = 2160, maxBitDepth = 10),
            av1 = CodecResolutionCap("av1", maxWidth = 3840, maxHeight = 2160, maxBitDepth = 10),
            excludeAv1ForEmby = true,
        )

        val jellyfinVod = JellyfinDeviceProfile.build(
            quality = StreamQualityPreset.Q_4K_40M,
            codecCaps = caps,
            isLiveTv = false,
            isEmby = false,
            preferFmp4Hls = true,
        )
        val vodDirect = jellyfinVod.getJSONArray("DirectPlayProfiles").getJSONObject(0)
        assertTrue(vodDirect.getString("VideoCodec").contains("av1"))
        val vodTranscode = jellyfinVod.getJSONArray("TranscodingProfiles").getJSONObject(0)
        assertEquals("mp4", vodTranscode.getString("Container"))
        assertEquals("hls", vodTranscode.getString("Protocol"))

        val embyVod = JellyfinDeviceProfile.build(
            quality = StreamQualityPreset.ORIGINAL,
            codecCaps = caps,
            isLiveTv = false,
            isEmby = true,
            preferFmp4Hls = true,
        )
        val embyDirect = embyVod.getJSONArray("DirectPlayProfiles").getJSONObject(0)
        assertFalse(embyDirect.getString("VideoCodec").contains("av1"))
        assertTrue(embyDirect.getString("VideoCodec").contains("hevc"))

        val liveTv = JellyfinDeviceProfile.build(
            quality = StreamQualityPreset.Q_1080P_10M,
            codecCaps = caps,
            isLiveTv = true,
            isEmby = false,
            preferFmp4Hls = true,
        )
        val liveTranscoding = liveTv.getJSONArray("TranscodingProfiles")
        assertEquals(1, liveTranscoding.length())
        assertEquals("ts", liveTranscoding.getJSONObject(0).getString("Container"))
        assertEquals("hls", liveTranscoding.getJSONObject(0).getString("Protocol"))
        assertEquals("h264", liveTranscoding.getJSONObject(0).getString("VideoCodec"))

        val subs = jellyfinVod.getJSONArray("SubtitleProfiles")
        val embedFormats = mutableSetOf<String>()
        val externalFormats = mutableSetOf<String>()
        for (i in 0 until subs.length()) {
            val s = subs.getJSONObject(i)
            when (s.getString("Method")) {
                "Embed" -> embedFormats.add(s.getString("Format"))
                "External" -> externalFormats.add(s.getString("Format"))
            }
        }
        val expected = setOf("srt", "ass", "ssa", "vtt", "subrip", "pgssub", "dvdsub")
        assertEquals(expected, embedFormats)
        assertEquals(expected, externalFormats)

        val dl = JellyfinDeviceProfile.buildDownloadTranscodeProfile(StreamQualityPreset.Q_720P_4M, caps)
        assertEquals(0, dl.getJSONArray("DirectPlayProfiles").length())
        val dlProfile = dl.getJSONArray("TranscodingProfiles").getJSONObject(0)
        assertEquals("ts", dlProfile.getString("Container"))
        assertEquals("http", dlProfile.getString("Protocol"))
        assertEquals("h264", dlProfile.getString("VideoCodec"))
        assertEquals("aac", dlProfile.getString("AudioCodec"))
    }

    @Test
    fun `emby bif parser reads binary frames, fetches via transport, and stacks multi-part sources`() = runTest {
        val frame0 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02)
        val frame1 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x03, 0x04, 0x05)
        val frame2 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x06)
        val bifBytes = EmbyBifScrubParser.encode(
            frames = listOf(0L to frame0, 1L to frame1, 2L to frame2),
            timestampMultiplierMs = 5000,
            version = 0,
        )

        val archive = EmbyBifScrubParser.parse(bifBytes)
        assertEquals(0, archive.version)
        assertEquals(5000L, archive.timestampMultiplierMs)
        assertEquals(3, archive.frameCount)
        assertArrayEquals(frame0, archive.readFrameBytesAtPositionMs(0L))
        assertArrayEquals(frame1, archive.readFrameBytesAtPositionMs(6500L))
        assertArrayEquals(frame2, archive.readFrameBytesAtPositionMs(99_000L))

        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(Buffer().write(bifBytes)))
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val cfg = MediaServerConfig("e1", "Emby", MediaServerKind.EMBY, listOf(base), userId = "u1", token = "tok")
            val api = MediaServerApiClient(cfg, OkHttpClient())
            val fetched = EmbyBifScrubParser.fetchBif(api.transport, "item-42", width = 320, mediaSourceId = "ms-1")
            assertEquals(3, fetched.frameCount)
            val req = server.takeRequest()
            assertEquals("/Videos/item-42/index.bif?Width=320&MediaSourceId=ms-1", req.path)
            assertTrue(EmbyBifScrubParser.buildBifUrl(api.transport, "item-42", 320, "ms-1").contains("/Videos/item-42/index.bif"))
            assertTrue(api.playback.buildDeviceProfile().getJSONArray("TranscodingProfiles").length() >= 1)
            assertTrue(api.playback.buildDownloadTranscodeProfile().getJSONArray("TranscodingProfiles").length() == 1)
            assertTrue(api.playback.buildDownloadDeviceProfile().getJSONArray("TranscodingProfiles").length() == 1)
        } finally {
            server.shutdown()
        }

        val trickManifest = TrickplayManifest(
            itemId = "pt2",
            mediaSourceId = "ms2",
            width = 320,
            height = 180,
            tileWidth = 10,
            tileHeight = 10,
            thumbnailCount = 10,
            intervalMs = 5000,
            bandwidth = null,
        )
        val stacked = StackedScrubPreviewSource(
            listOf(
                StackedScrubPart(
                    partIndex = 0,
                    itemId = "pt1",
                    mediaSourceId = "ms1",
                    durationMs = 15_000L,
                    bifArchive = archive,
                ),
                StackedScrubPart(
                    partIndex = 1,
                    itemId = "pt2",
                    mediaSourceId = "ms2",
                    durationMs = 20_000L,
                    trickplayManifest = trickManifest,
                ),
            ),
        )
        assertEquals(35_000L, stacked.totalDurationMs)
        assertEquals(15_000L, stacked.partStartOffsetMs(1))
        val part0 = stacked.resolve(5_500L)
        assertNotNull(part0)
        assertEquals(0, part0!!.partIndex)
        assertArrayEquals(frame1, part0.bifImageBytes)

        val part1 = stacked.resolve(20_500L, baseUrl = "https://jf.example", apiKey = "k1")
        assertNotNull(part1)
        assertEquals(1, part1!!.partIndex)
        assertEquals(5_500L, part1.localPositionMs)
        assertEquals(1, part1.trickplayCrop!!.tileIndexInSheet)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `emby bif parser rejects invalid magic bytes`() {
        val bad = ByteArray(80)
        assertNotNull(EmbyBifScrubParser.parse(bad))
    }
}
