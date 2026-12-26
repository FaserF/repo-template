// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediacore

import de.faserf.mediacore.engine.BeatGridAnalyzer
import de.faserf.mediacore.engine.DspScenePresets
import de.faserf.mediacore.engine.FullDspSceneProcessor
import de.faserf.mediacore.engine.LufsTarget
import de.faserf.mediacore.engine.TransitionEngine
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediacore.podcast.OpmlSubscription
import de.faserf.mediacore.podcast.PodcastEngine
import de.faserf.mediacore.podcast.PodcastProgressTracker
import de.faserf.mediacore.radio.DynamicRadioTuner
import de.faserf.mediacore.radio.RadioCandidate
import de.faserf.mediacore.radio.RadioMood
import de.faserf.mediacore.radio.RadioTunerConfig
import de.faserf.mediacore.radio.RadioVariety
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

class Wave2MusicParityTest {

    @Test
    fun fullDspSceneProcessor_handlesAll24PresetsWithoutNanOrClipping() {
        assertEquals(24, DspScenePresets.ALL.size)
        val processor = FullDspSceneProcessor(48_000)
        for (preset in DspScenePresets.ALL) {
            processor.reset()
            processor.setPreset(preset)
            val buf = FloatArray(1024) { i ->
                val t = (i / 2) / 48_000.0
                val s = (0.5 * sin(2.0 * PI * 440.0 * t)).toFloat()
                if (i % 2 == 0) s else s * 0.8f
            }
            processor.processInterleavedStereo(buf)
            for (v in buf) {
                assertFalse("NaN in preset ${preset.id}", v.isNaN())
                assertTrue("Clip in preset ${preset.id}: $v", abs(v) <= 1.0001f)
            }
        }
    }

    @Test
    fun fullDspSceneProcessor_vocalSuppressReducesCenteredMidSignal() {
        val processor = FullDspSceneProcessor(48_000)
        processor.setPreset(DspScenePresets.byId("flat")!!)
        processor.setVocalSuppress(1.0f)
        val buf = FloatArray(2048) { i ->
            val t = (i / 2) / 48_000.0
            (0.6 * sin(2.0 * PI * 1000.0 * t)).toFloat()
        }
        processor.processInterleavedStereo(buf)
        val rms = kotlin.math.sqrt(buf.map { it * it }.average())
        assertTrue("Expected vocal-suppressed mono RMS < 0.08, got $rms", rms < 0.08)
    }

    @Test
    fun fullDspSceneProcessor_monoFoldAndLufsTargetWork() {
        val processor = FullDspSceneProcessor(48_000)
        processor.setPreset(DspScenePresets.byId("mono_fold")!!)
        val buf = FloatArray(512) { i -> if (i % 2 == 0) 0.5f else -0.3f }
        processor.processInterleavedStereo(buf)
        // After look-ahead delay fills, L == R
        for (i in 400 until buf.size step 2) {
            assertEquals(buf[i], buf[i + 1], 1e-4f)
        }

        processor.reset()
        processor.setPreset(DspScenePresets.byId("flat")!!)
        processor.setLufsTarget(LufsTarget.LOUD)
        val quiet = FloatArray(4800) { i -> (0.05 * sin(2.0 * PI * 1000.0 * (i / 2) / 48_000.0)).toFloat() }
        processor.processInterleavedStereo(quiet)
        assertTrue("Expected measured LUFS > -60", processor.lastMeasuredLufs > -60f)
    }

    @Test
    fun beatGridAnalyzer_detectsSpectralCutoffAnd120BpmClickTrack() {
        val sr = 44_100
        // 1 kHz pure sine -> cutoff well below 16.5 kHz -> flagged as transcode
        val sine = FloatArray(2048) { i -> (0.7 * sin(2.0 * PI * 1000.0 * i / sr)).toFloat() }
        val snap = BeatGridAnalyzer.inspectSpectrum(sine, sr, 2048)
        assertTrue("Expected low cutoff on 1kHz sine, got ${snap.cutoffHz}", snap.cutoffHz < 3000)
        assertTrue(snap.isLikelyTranscode)

        // Synthetic 120 BPM click track (beat every 0.5s for 6 seconds)
        val srBeat = 22_050
        val total = srBeat * 6
        val clicks = FloatArray(total)
        val step = srBeat / 2
        var pos = 0
        while (pos < total) {
            for (k in 0 until minOf(800, total - pos)) {
                val env = exp(-k / 160.0)
                clicks[pos + k] = (env * sin(2.0 * PI * 180.0 * k / srBeat)).toFloat()
            }
            pos += step
        }
        val grid = BeatGridAnalyzer.analyzeBeatGrid(clicks, srBeat, fftSize = 1024, hopSize = 512)
        assertTrue("Expected BPM near 120, got ${grid.bpm}", grid.bpm in 114f..126f)
        assertTrue("Expected non-empty beat grid", grid.beatPositionsMs.size >= 8)

        val plan = TransitionEngine.planBeatSync(TransitionStyle.SMART, grid, grid, bars = 2)
        assertEquals(TransitionStyle.SWAP, plan.style)
        val midFrame = TransitionEngine.evaluateWithBeatGrid(TransitionStyle.SWAP, 0.5f, grid, grid)
        assertTrue(midFrame.bassSwapOutGain in 0.4f..0.6f)
        assertTrue(midFrame.bassSwapInGain in 0.4f..0.6f)
        assertTrue(midFrame.midOutGain > 0f && midFrame.highInGain > 0f)
    }

    @Test
    fun podcastEngine_parsesRssAtomOpmlAndYouTubePlaylists() {
        val rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
              <channel>
                <title>Tech Weekly</title>
                <itunes:author>Host</itunes:author>
                <description>Deep tech talk</description>
                <itunes:image href="https://cdn.example.org/art.jpg"/>
                <item>
                  <guid>ep-1</guid>
                  <title>Pilot Episode</title>
                  <description>Intro</description>
                  <enclosure url="https://cdn.example.org/ep1.mp3" type="audio/mpeg" length="12345"/>
                  <itunes:duration>01:02:03</itunes:duration>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val feed = PodcastEngine.parseFeed(rss, "https://cdn.example.org/feed.xml")
        assertEquals("Tech Weekly", feed.title)
        assertEquals(1, feed.episodes.size)
        assertEquals(3723L, feed.episodes.first().durationSec)
        assertEquals("https://cdn.example.org/art.jpg", feed.episodes.first().artworkUrl)

        val tracker = PodcastProgressTracker()
        assertFalse(tracker.update("ep-1", 10_000L, 100_000L))
        assertTrue(tracker.update("ep-1", 96_000L, 100_000L))
        assertTrue(tracker.applyTo(feed.episodes).first().completed)

        val opml = PodcastEngine.exportOpml(listOf(OpmlSubscription("Tech Weekly", "https://cdn.example.org/feed.xml")))
        val parsed = PodcastEngine.parseOpml(opml)
        assertEquals(1, parsed.size)
        assertEquals("https://cdn.example.org/feed.xml", parsed.first().xmlUrl)

        val ytFeed = PodcastEngine.fromYouTubePlaylist(
            playlistId = "PL123",
            playlistTitle = "YT Pod",
            items = listOf(mapOf("id" to "vid1", "title" to "Ep One", "duration_s" to 600)),
        )
        assertEquals("yt:vid1", ytFeed.episodes.first().id)
        assertEquals(600L, ytFeed.episodes.first().durationSec)
    }

    @Test
    fun dynamicRadioTuner_buildsParamsTitleAndRanksByVarietyAndMood() {
        val cfg = RadioTunerConfig(
            seedArtists = listOf("Daft Punk", "Justice", "daft punk"),
            variety = RadioVariety.DISCOVER,
            mood = RadioMood.UPBEAT,
            limit = 10,
        )
        assertEquals(2, cfg.sanitizedSeeds.size)
        val params = DynamicRadioTuner.buildQueryParams(cfg)
        assertEquals("discover", params["variety"])
        assertEquals("upbeat", params["mood"])
        assertTrue(DynamicRadioTuner.buildStationTitle(cfg).contains("Discover"))

        val candidates = listOf(
            RadioCandidate("1", "Seed Hit", "Daft Punk", popularity01 = 0.9f),
            RadioCandidate("2", "Fresh Find", "Kavinsky", popularity01 = 0.4f, tags = listOf("upbeat")),
            RadioCandidate("3", "Hidden Gem", "Unknown", popularity01 = 0.1f),
        )
        val discoverRanked = DynamicRadioTuner.rankCandidates(candidates, cfg)
        assertEquals("2", discoverRanked.first().id)

        val familiarRanked = DynamicRadioTuner.rankCandidates(candidates, cfg.copy(variety = RadioVariety.FAMILIAR))
        assertEquals("1", familiarRanked.first().id)

        val deepRanked = DynamicRadioTuner.rankCandidates(
            candidates,
            cfg.copy(variety = RadioVariety.DEEP_CUTS, mood = RadioMood.ANY),
        )
        assertEquals("3", deepRanked.first().id)
    }
}
