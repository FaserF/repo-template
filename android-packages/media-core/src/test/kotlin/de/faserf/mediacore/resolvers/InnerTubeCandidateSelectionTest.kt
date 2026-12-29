// SPDX-License-Identifier: MIT
package de.faserf.mediacore.resolvers

import de.faserf.mediacore.sync.PlaybackTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InnerTubeCandidateSelectionTest {
    private val client = InnerTubeAudioClient()

    @Test
    fun picksFuzzyMatchedCandidateWithinDurationTolerance() {
        val wrongDuration = PlaybackTrack(
            id = "wrong123456",
            uri = "",
            title = "Midnight City",
            artist = "M83",
            durationMs = 310_000L, // +67s off
            source = "youtube_music",
        )
        val liveCover = PlaybackTrack(
            id = "live1234567",
            uri = "",
            title = "Midnight City (Live)",
            artist = "M83",
            durationMs = 243_000L,
            source = "youtube_music",
        )
        val exact = PlaybackTrack(
            id = "exact123456",
            uri = "",
            title = "Midnight City (Official Audio)",
            artist = "M83",
            durationMs = 244_000L, // +1s off
            source = "youtube_music",
        )
        val picked = client.pickBestCandidate(
            candidates = listOf(wrongDuration, liveCover, exact),
            targetTitle = "Midnight City",
            targetArtist = "M83",
            targetDurationMs = 243_000L,
        )
        assertEquals("exact123456", picked?.id)
    }

    @Test
    fun rejectsCandidatesOutside15sDurationTolerance() {
        val far = PlaybackTrack(
            id = "far12345678",
            uri = "",
            title = "Song A",
            artist = "Artist A",
            durationMs = 120_000L,
            source = "youtube_music",
        )
        assertNull(
            client.pickBestCandidate(
                candidates = listOf(far),
                targetTitle = "Song A",
                targetArtist = "Artist A",
                targetDurationMs = 200_000L,
            ),
        )
    }
}
