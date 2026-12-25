// SPDX-License-Identifier: MIT
package de.faserf.videobridge

import de.faserf.videobridge.enhancements.SponsorBlockCategory
import de.faserf.videobridge.enhancements.SponsorBlockChannelWhitelist
import de.faserf.videobridge.innertube.InnerTubeSessionState
import de.faserf.videobridge.innertube.YouTubeClientProfiles
import de.faserf.videobridge.manifest.DashAudioStream
import de.faserf.videobridge.manifest.DashColorInfo
import de.faserf.videobridge.manifest.DashVideoStream
import de.faserf.videobridge.manifest.VideoCodecFamily
import de.faserf.videobridge.manifest.VideoTrackSelectionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave1BPolicyAndStateTest {

    @Test
    fun innerTubeSessionStateTracksAndResetsValues() {
        val state = InnerTubeSessionState(gl = "de", hl = "de-DE")
        assertEquals("DE", state.current().gl)
        assertEquals(YouTubeClientProfiles.DEFAULT_SIGNATURE_TIMESTAMP, state.current().signatureTimestamp)

        state.updateVisitorData("CgtExample==")
        state.updateSignatureTimestamp(20555)
        state.updatePoToken("po-123")
        assertEquals("CgtExample==", state.current().visitorData)
        assertEquals(20555, state.current().signatureTimestamp)
        assertEquals("po-123", state.current().poToken)

        state.reset()
        assertNull(state.current().visitorData)
        assertNull(state.current().poToken)
        assertEquals("DE", state.current().gl)
    }

    @Test
    fun trackSelectionPolicyAppliesResolutionCapHdrCodecAndOriginalAudio() {
        val videos = listOf(
            DashVideoStream(315, "https://cdn/315", "video/webm", "vp9", 3840, 2160, 18_000_000L, fps = 60),
            DashVideoStream(
                itag = 401, url = "https://cdn/401", mimeType = "video/mp4", codecs = "av01.0.12M.10",
                width = 3840, height = 2160, bitrate = 14_000_000L, fps = 60,
                colorInfo = DashColorInfo(transferCharacteristics = "SMPTEST2084"),
            ),
            DashVideoStream(
                itag = 571, url = "https://cdn/571", mimeType = "video/mp4", codecs = "av01.0.16M.08",
                width = 7680, height = 4320, bitrate = 26_000_000L, fps = 60,
                colorInfo = DashColorInfo(transferCharacteristics = "SMPTEST2084"),
            ),
        )
        val audio = listOf(
            DashAudioStream(251, "https://cdn/de", "audio/webm", "opus", 128_000L, language = "de", isOriginal = false),
            DashAudioStream(251, "https://cdn/en", "audio/webm", "opus", 160_000L, language = "en", isOriginal = true),
        )

        val policy = VideoTrackSelectionPolicy(
            forceOriginalAudio = true,
            preferredAudioLanguages = listOf("de"),
            codecPriority = listOf(VideoCodecFamily.AV1, VideoCodecFamily.VP9, VideoCodecFamily.H264),
            preferHdr = true,
            maxHeight = 2160,
        )
        assertEquals(401, policy.selectPreferredVideo(videos)?.itag)
        assertEquals("en", policy.selectPreferredAudio(audio)?.language)
        assertEquals("de", policy.copy(forceOriginalAudio = false).selectPreferredAudio(audio)?.language)
    }

    @Test
    fun sponsorBlockWhitelistSupportsChannelsAndPerCategoryOverrides() {
        val whitelist = SponsorBlockChannelWhitelist(
            initialChannelIds = setOf("UC1234567890123456789012"),
            initialChannelNames = setOf("@CreatorOne"),
        )
        whitelist.allowCategoryForChannel("CreatorTwo", SponsorBlockCategory.SELF_PROMO)

        assertFalse(whitelist.shouldSkip(channelId = "uc1234567890123456789012", category = SponsorBlockCategory.SPONSOR))
        assertFalse(whitelist.shouldSkip(channelName = "creatorone", category = SponsorBlockCategory.INTRO))
        assertFalse(whitelist.shouldSkip(channelName = "CreatorTwo", category = SponsorBlockCategory.SELF_PROMO))
        assertTrue(whitelist.shouldSkip(channelName = "CreatorTwo", category = SponsorBlockCategory.SPONSOR))

        whitelist.removeChannel(channelName = "CreatorOne")
        assertTrue(whitelist.shouldSkip(channelName = "CreatorOne", category = SponsorBlockCategory.SPONSOR))
    }
}
