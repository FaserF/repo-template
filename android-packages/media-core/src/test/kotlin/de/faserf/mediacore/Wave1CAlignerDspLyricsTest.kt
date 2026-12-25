// SPDX-License-Identifier: MIT
package de.faserf.mediacore

import de.faserf.mediacore.engine.AudioOutputPath
import de.faserf.mediacore.engine.AudioOutputPolicy
import de.faserf.mediacore.engine.AudioOutputRoute
import de.faserf.mediacore.engine.AudioPipelineContext
import de.faserf.mediacore.engine.AutoEqDatabase
import de.faserf.mediacore.engine.DeviceAudioProfile
import de.faserf.mediacore.engine.DspScenePresets
import de.faserf.mediacore.engine.FilterKind
import de.faserf.mediacore.engine.KaraokeMode
import de.faserf.mediacore.engine.KaraokeRouter
import de.faserf.mediacore.engine.LearnedPlaybackPreferences
import de.faserf.mediacore.engine.LoudnessNormalizationMode
import de.faserf.mediacore.engine.NoOpOnnxAudioSeparation
import de.faserf.mediacore.engine.OnnxAudioSeparationCapability
import de.faserf.mediacore.engine.PauseWhenMutedAction
import de.faserf.mediacore.engine.PauseWhenMutedPolicy
import de.faserf.mediacore.engine.PerDeviceProfileRouter
import de.faserf.mediacore.engine.StemMixLevels
import de.faserf.mediacore.engine.TrackLoudnessEntry
import de.faserf.mediacore.lyrics.AdvancedLyricsCodec
import de.faserf.mediacore.lyrics.EmbeddedLyricsFormat
import de.faserf.mediacore.lyrics.LrcCodec
import de.faserf.mediacore.lyrics.LyricVoiceLane
import de.faserf.mediacore.video.AlignedOffsetEntry
import de.faserf.mediacore.video.AlignerConfig
import de.faserf.mediacore.video.AudioVideoVersionAligner
import de.faserf.mediacore.video.VideoOffsetStoreCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class Wave1CAlignerDspLyricsTest {
    private fun synthMusicalSignal(durationSec: Int, sampleRateHz: Int): FloatArray {
        val total = durationSec * sampleRateHz
        val out = FloatArray(total)
        // Amplitude-modulated bursts at irregular intervals produce a distinct RMS fingerprint.
        val burstStartsSec = doubleArrayOf(1.2, 3.0, 4.7, 7.1, 9.8, 12.4, 15.6, 18.0)
        for (i in 0 until total) {
            val t = i.toDouble() / sampleRateHz
            var env = 0.05
            for ((idx, start) in burstStartsSec.withIndex()) {
                val dt = t - start
                if (dt in 0.0..0.9) {
                    val peak = 0.35 + (idx % 3) * 0.25
                    env += peak * sin(PI * (dt / 0.9))
                }
            }
            out[i] = (env * sin(2.0 * PI * 440.0 * t)).toFloat()
        }
        return out
    }

    @Test
    fun `audio video aligner recovers positive intro offset and negative trim offset`() {
        val sr = 4_000
        val audio = synthMusicalSignal(durationSec = 22, sampleRateHz = sr)

        // Case 1: Video has a +5,500 ms cinematic intro before the song starts.
        val introSamples = (5.5 * sr).toInt()
        val videoWithIntro = FloatArray(introSamples + audio.size)
        for (i in audio.indices) {
            videoWithIntro[introSamples + i] = audio[i] * 0.7f // different mastering gain
        }
        val posRes = AudioVideoVersionAligner.alignPcm(audio, sr, videoWithIntro, sr)
        assertTrue("Expected reliable positive alignment: $posRes", posRes.reliable)
        assertTrue("Expected high correlation > 0.9: ${posRes.confidence}", posRes.confidence > 0.9)
        assertTrue("Offset should be near +5500ms, got ${posRes.offsetMs}", abs(posRes.offsetMs - 5_500L) <= 30L)
        assertEquals(15_500L, AudioVideoVersionAligner.audioToVideoPositionMs(10_000L, 5_500L))
        assertEquals(10_000L, AudioVideoVersionAligner.videoToAudioPositionMs(15_500L, 5_500L))

        // Case 2: Video trims first 3,000 ms of audio (offset = -3,000 ms).
        val trimSamples = 3 * sr
        val trimmedVideo = audio.copyOfRange(trimSamples, audio.size)
        val negRes = AudioVideoVersionAligner.alignPcm(audio, sr, trimmedVideo, sr, AlignerConfig())
        assertTrue("Expected reliable negative alignment: $negRes", negRes.reliable)
        assertTrue("Offset should be near -3000ms, got ${negRes.offsetMs}", abs(negRes.offsetMs - (-3_000L)) <= 30L)
    }

    @Test
    fun `video offset store codec round-trips JSON and enforces LRU cap`() {
        var map = emptyMap<String, AlignedOffsetEntry>()
        map = VideoOffsetStoreCodec.upsert(map, AlignedOffsetEntry("a1", "v1", 12_000L, 0.94, 1_000L), maxEntries = 2)
        map = VideoOffsetStoreCodec.upsert(map, AlignedOffsetEntry("a2", "v2", -2_500L, 0.88, 2_000L), maxEntries = 2)
        map = VideoOffsetStoreCodec.upsert(map, AlignedOffsetEntry("a3", "v3", 400L, 0.91, 3_000L), maxEntries = 2)

        assertEquals(2, map.size)
        assertFalse(map.containsKey("a1|v1"))
        val decoded = VideoOffsetStoreCodec.decode(VideoOffsetStoreCodec.encode(map))
        assertEquals(map, decoded)
    }

    @Test
    fun `dsp presets expose all 24 named scenes and AutoEq parses parametric profiles`() {
        assertEquals(24, DspScenePresets.ALL.size)
        val expectedNames = listOf(
            "Flat", "Studio", "Club", "Room", "Hall", "Plate", "Cathedral",
            "Bass Boost", "Vocal Presence", "Night", "Warm Vinyl", "Concert",
            "Live Arena", "Wide Stereo", "Crossfeed", "8D Spatial", "Mono Fold",
            "Podcast Voice", "Lo-Fi", "Electronic", "Classical", "Rock", "Acoustic", "Custom",
        )
        assertEquals(expectedNames, DspScenePresets.ALL.map { it.name })
        assertTrue(DspScenePresets.byName("8D Spatial")!!.spatial.eightDEnabled)
        assertTrue(DspScenePresets.byName("Mono Fold")!!.spatial.monoFold)
        assertEquals(10, DspScenePresets.byName("Bass Boost")!!.toEqPreset().bands.size)

        val autoEq = AutoEqDatabase.parseParametricProfile(
            id = "custom_hp",
            modelName = "Studio Pro",
            brand = "Acme",
            parametricText = """
                Preamp: -5.1 dB
                Filter 1: ON LSC Fc 105 Hz Gain 4.5 dB Q 0.70
                Filter 2: OFF PK Fc 500 Hz Gain -3.0 dB Q 1.00
                Filter 3: ON PK Fc 3100 Hz Gain -2.2 dB Q 2.10
            """.trimIndent(),
        )
        assertEquals(-5.1, autoEq.eqPreset.preampDb, 0.01)
        assertEquals(2, autoEq.eqPreset.bands.size)
        assertEquals(FilterKind.LOW_SHELF, autoEq.eqPreset.bands[0].kind)
        assertTrue(AutoEqDatabase.STARTER_PROFILES.size >= 10)
        assertTrue(AutoEqDatabase.search("sony xm5").any { it.id == "sony_wh1000xm5" })
    }

    @Test
    fun `device profile router, output policy, learned prefs, and karaoke capability work cleanly`() {
        val router = PerDeviceProfileRouter()
        router.putRouteProfile(DeviceAudioProfile(AudioOutputRoute.BLUETOOTH_A2DP, scenePresetId = "bass_boost"))
        router.putDeviceProfile(
            "AA:BB:CC:DD",
            DeviceAudioProfile(AudioOutputRoute.BLUETOOTH_A2DP, scenePresetId = "studio", autoEqProfileId = "sony_wh1000xm5"),
        )
        assertEquals("studio", router.resolve(AudioOutputRoute.BLUETOOTH_A2DP, "aa:bb:cc:dd").scenePresetId)
        assertEquals("bass_boost", router.resolve(AudioOutputRoute.BLUETOOTH_A2DP, "unknown").scenePresetId)

        val usbBitPerfect = AudioOutputPolicy.decide(
            AudioPipelineContext(AudioOutputRoute.USB_DAC, sampleRateHz = 192_000, bitDepth = 24, bitPerfectRequested = true, eqActive = true),
        )
        assertEquals(AudioOutputPath.BIT_PERFECT_USB_BYPASS, usbBitPerfect.path)
        assertTrue(usbBitPerfect.bypassDsp)

        val offload = AudioOutputPolicy.decide(
            AudioPipelineContext(AudioOutputRoute.BLUETOOTH_A2DP, offloadRequested = true, eqActive = false),
        )
        assertEquals(AudioOutputPath.HARDWARE_OFFLOAD, offload.path)
        assertTrue(offload.enableAudioOffload)

        val prefs = LearnedPlaybackPreferences()
        prefs.recordLoudness(TrackLoudnessEntry("t1", albumId = "alb1", trackLufs = -8.0, albumLufs = -10.0, truePeakLinear = 0.98))
        val trackGain = prefs.computeLinearGain("t1", mode = LoudnessNormalizationMode.TRACK, targetLufs = -14.0)
        assertTrue("Loud -8 LUFS track should attenuate: $trackGain", trackGain < 0.6)
        prefs.setIntroStartOffsetMs("t1", 14_500L)
        assertEquals(14_500L, prefs.getIntroStartOffsetMs("t1"))

        val mutePolicy = PauseWhenMutedPolicy(enabled = true, debounceMs = 1_500L)
        assertEquals(PauseWhenMutedAction.SCHEDULE_PAUSE, mutePolicy.evaluate(0f, isPlaying = true, nowMs = 1_000L))
        assertEquals(PauseWhenMutedAction.PAUSE_NOW, mutePolicy.evaluate(0f, isPlaying = true, nowMs = 2_600L))
        assertEquals(PauseWhenMutedAction.RESUME_ON_UNMUTE, mutePolicy.evaluate(0.5f, isPlaying = false, nowMs = 3_000L))

        // tvOnly build uses NoOpOnnxAudioSeparation -> gracefully falls back to MID_SIDE_DSP.
        assertEquals(
            KaraokeMode.MID_SIDE_DSP,
            KaraokeRouter.resolveEffectiveMode(KaraokeMode.ONNX_STUDIO_FULL_FLEET, NoOpOnnxAudioSeparation),
        )
        val fakeFullFleet = object : OnnxAudioSeparationCapability {
            override val isAvailable: Boolean = true
            override val modelVersion: String = "htdemucs-v4"
            override fun supportedModes(): Set<KaraokeMode> = KaraokeMode.entries.toSet()
            override fun separateInterleavedStereo(pcm: FloatArray, sampleRateHz: Int, mix: StemMixLevels): FloatArray = pcm
        }
        assertEquals(
            KaraokeMode.ONNX_STUDIO_FULL_FLEET,
            KaraokeRouter.resolveEffectiveMode(KaraokeMode.ONNX_STUDIO_FULL_FLEET, fakeFullFleet),
        )

        // Mid-Side suppression attenuates centered vocals (L == R) while preserving hard-panned stereo instruments.
        val stereo = floatArrayOf(0.8f, 0.8f, 0.6f, -0.6f)
        KaraokeRouter.applyMidSideVocalSuppression(stereo, suppressionStrength = 0.9f)
        assertTrue("Center vocal should be heavily attenuated", abs(stereo[0]) < 0.12f && abs(stereo[1]) < 0.12f)
        assertEquals(0.6f, stereo[2], 0.01f)
        assertEquals(-0.6f, stereo[3], 0.01f)
    }

    @Test
    fun `lyrics codec parses duet lanes, Apple Music TTML, CJK ruby tokens, and embedded tags`() {
        val duetLrc = """
            [00:01.00]v1: First singer line
            [00:04.00]v2: Second singer reply
            [00:07.00]bg: (ooh yeah)
        """.trimIndent()
        val duetLines = LrcCodec.parseLrc(duetLrc)
        assertEquals(LyricVoiceLane.LEFT, duetLines[0].voiceLane)
        assertEquals("First singer line", duetLines[0].text)
        assertEquals(LyricVoiceLane.RIGHT, duetLines[1].voiceLane)
        assertEquals("Second singer reply", duetLines[1].text)
        assertEquals(LyricVoiceLane.BACKGROUND, duetLines[2].voiceLane)
        val exported = LrcCodec.exportLrc(duetLines)
        assertTrue(exported.contains("[00:01.00]v1: First singer line"))
        assertTrue(exported.contains("[00:04.00]v2: Second singer reply"))

        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <head>
                <metadata>
                  <ttm:agent xml:id="v1" type="person"/>
                  <ttm:agent xml:id="v2" type="person"/>
                </metadata>
              </head>
              <body>
                <div>
                  <p begin="00:01.000" end="00:03.500" ttm:agent="v1">
                    <span begin="00:01.000" end="00:02.000"><ruby>東京<rt>とうきょう</rt></ruby></span>
                    <span begin="00:02.100" end="00:03.500">nights</span>
                    <span ttm:role="x-roman">Tokyo nights</span>
                  </p>
                  <p begin="00:04.000" end="00:06.000" ttm:agent="v2">
                    <span begin="00:04.000" end="00:06.000">Answer back</span>
                  </p>
                </div>
              </body>
            </tt>
        """.trimIndent()
        val ttmlLines = AdvancedLyricsCodec.parseTtml(ttml)
        assertEquals(2, ttmlLines.size)
        assertEquals(LyricVoiceLane.LEFT, ttmlLines[0].voiceLane)
        assertEquals("東京 nights", ttmlLines[0].text)
        assertEquals("Tokyo nights", ttmlLines[0].romanization)
        assertEquals(2, ttmlLines[0].words.size)
        assertEquals(1, ttmlLines[0].rubyTokens.size)
        assertEquals("とうきょう", ttmlLines[0].rubyTokens[0].reading)
        assertEquals(LyricVoiceLane.RIGHT, ttmlLines[1].voiceLane)

        val (cleanRuby, tokens) = AdvancedLyricsCodec.extractRubyTokens("漢字(かんじ)と東京《とうきょう》 (Official Video)")
        assertEquals("漢字と東京 (Official Video)", cleanRuby)
        assertEquals(2, tokens.size)
        assertEquals("かんじ", tokens[0].reading)
        assertEquals("とうきょう", tokens[1].reading)

        assertEquals(EmbeddedLyricsFormat.ID3_USLT, AdvancedLyricsCodec.resolveEmbeddedDescriptor("USLT")?.format)
        assertEquals(EmbeddedLyricsFormat.ID3_SYLT, AdvancedLyricsCodec.resolveEmbeddedDescriptor("SYLT")?.format)
        assertEquals(EmbeddedLyricsFormat.MP4_CLYR, AdvancedLyricsCodec.resolveEmbeddedDescriptor("©lyr")?.format)
        assertEquals(EmbeddedLyricsFormat.VORBIS_LYRICS, AdvancedLyricsCodec.resolveEmbeddedDescriptor("LYRICS")?.format)
        assertNotNull(AdvancedLyricsCodec.descriptorForContainer("flac"))

        val sylt = AdvancedLyricsCodec.parseSyltFrames(listOf(1_000L to "v1: Line A", 3_500L to "v2: Line B"))
        assertEquals(2, sylt.size)
        assertEquals(LyricVoiceLane.LEFT, sylt[0].voiceLane)
        assertEquals(LyricVoiceLane.RIGHT, sylt[1].voiceLane)
    }
}
