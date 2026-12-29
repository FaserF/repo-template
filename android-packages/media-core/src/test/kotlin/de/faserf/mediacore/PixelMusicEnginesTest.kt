// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediacore

import de.faserf.mediacore.engine.AudioFocusAction
import de.faserf.mediacore.engine.AudioFocusChangeKind
import de.faserf.mediacore.engine.AudioFocusResumePolicy
import de.faserf.mediacore.engine.SampleRateCapPolicy
import de.faserf.mediacore.engine.SurroundDownmixMath
import de.faserf.mediacore.metadata.ArtistMetadataClient
import de.faserf.mediacore.metadata.MusicStateBackupCodec
import de.faserf.mediacore.metadata.MusicStateBackupSnapshot
import de.faserf.mediacore.playlist.DailyMixGenerator
import de.faserf.mediacore.playlist.DuplicateTrackFinder
import de.faserf.mediacore.playlist.FolderTreeBuilder
import de.faserf.mediacore.playlist.SmartMatchMode
import de.faserf.mediacore.playlist.SmartPlaylistDefinition
import de.faserf.mediacore.playlist.SmartPlaylistEvaluator
import de.faserf.mediacore.playlist.SmartPlaylistRule
import de.faserf.mediacore.playlist.SmartRuleField
import de.faserf.mediacore.playlist.SmartTrackCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelMusicEnginesTest {
    private val sampleTracks = listOf(
        SmartTrackCandidate("1", "Nightcall", "Kavinsky", "Synthwave", "jellyfin", 258_000, 12, true, true, 1411, 91.0),
        SmartTrackCandidate("2", "Nightcall", "Kavinsky", "Synthwave", "youtube", 259_000, 3, false, false, 160, 91.0),
        SmartTrackCandidate("3", "Odd Look", "Kavinsky", "Synthwave", "jellyfin", 290_000, 8, false, true, 900, 108.0),
        SmartTrackCandidate("4", "Resonance", "HOME", "Synthwave", "jellyfin", 212_000, 15, true, true, 1024, 100.0),
    )

    @Test
    fun smartPlaylistsAndDuplicateFinderSelectLosslessKeeper() {
        val def = SmartPlaylistDefinition(
            id = "p1",
            name = "Lossless Favs",
            matchMode = SmartMatchMode.ALL,
            rules = listOf(
                SmartPlaylistRule(SmartRuleField.LOSSLESS_ONLY, "true"),
                SmartPlaylistRule(SmartRuleField.LIKED_ONLY, "true"),
            ),
        )
        val matched = SmartPlaylistEvaluator.evaluate(sampleTracks, def)
        assertEquals(listOf("1", "4"), matched.map { it.id })

        val dupes = DuplicateTrackFinder.findDuplicateGroups(sampleTracks)
        assertEquals(1, dupes.size)
        assertEquals("1", dupes[0].keepId)

        val mix = DailyMixGenerator.buildDailyMix(sampleTracks, dayOfYear = 123, limit = 4)
        assertEquals(4, mix.size)
    }

    @Test
    fun folderTreeBuildsNestedCounts() {
        val tree = FolderTreeBuilder.build(
            listOf("Synth/Kavinsky/01.flac", "Synth/Kavinsky/02.flac", "Synth/HOME/03.flac"),
        )
        assertEquals(1, tree.size)
        assertEquals("Synth", tree[0].name)
        assertEquals(3, tree[0].totalTrackCount)
    }

    @Test
    fun audioFocusResumePolicyRespectsManualPauseAndSurroundDownmixFolds6Ch() {
        val policy = AudioFocusResumePolicy(maxTransientPauseMs = 60_000L)
        assertEquals(AudioFocusAction.PAUSE_AND_REMEMBER, policy.onFocusChange(AudioFocusChangeKind.LOSS_TRANSIENT, true, 1_000L))
        assertEquals(AudioFocusAction.RESUME_PLAYBACK, policy.onFocusChange(AudioFocusChangeKind.GAIN, false, 15_000L))

        policy.onFocusChange(AudioFocusChangeKind.LOSS_TRANSIENT, true, 20_000L)
        policy.onUserPaused()
        assertEquals(AudioFocusAction.NONE, policy.onFocusChange(AudioFocusChangeKind.GAIN, false, 25_000L))

        val sixCh = floatArrayOf(0.5f, 0.5f, 0.8f, 0.2f, 0.1f, 0.1f)
        val stereo = SurroundDownmixMath.downmixToStereo(sixCh, 1, 6)
        assertEquals(2, stereo.size)
        assertTrue(stereo[0] > 0.7f)

        val (res, rate) = SampleRateCapPolicy.resampleStereoIfNeeded(FloatArray(1920), 960, 96_000, 48_000)
        assertEquals(48_000, rate)
        assertEquals(960, res.size)
    }

    @Test
    fun artistParsersAndBackupCodecRoundTrip() {
        val dz = ArtistMetadataClient.parseDeezerArtistJson(
            """{"data":[{"name":"Kavinsky","picture_xl":"https://cdn.example.org/k.jpg"}]}""",
            "Kavinsky",
        )
        assertEquals("https://cdn.example.org/k.jpg", dz?.pictureUrl)

        val mb = ArtistMetadataClient.parseMusicBrainzArtistJson(
            """{"artists":[{"id":"mbid-1","name":"HOME","tags":[{"name":"synthwave"}]}]}""",
            "HOME",
        )
        assertEquals("mbid-1", mb?.musicBrainzId)
        assertEquals(listOf("synthwave"), mb?.genres)

        val snap = MusicStateBackupSnapshot(
            schemaVersion = 1,
            exportedAtMs = 123456L,
            bookmarksJson = """[{"id":"b1","position_ms":42000}]""",
            lyricsOffsetsJson = """{"t1":200}""",
        )
        val decoded = MusicStateBackupCodec.decode(MusicStateBackupCodec.encode(snap))
        assertNotNull(decoded)
        assertEquals(123456L, decoded?.exportedAtMs)
        assertTrue(decoded?.bookmarksJson?.contains("b1") == true)
    }
}
