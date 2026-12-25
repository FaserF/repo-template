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
import de.faserf.mediacore.resolvers.CrossServiceLinkResolver
import de.faserf.mediacore.resolvers.CrossServiceLookupBackend
import de.faserf.mediacore.resolvers.CrossServiceTrackMeta
import de.faserf.mediacore.resolvers.MediaEntityKind
import de.faserf.mediacore.resolvers.MusicService
import de.faserf.mediacore.sync.MediaHubApi
import de.faserf.mediacore.video.AlignedOffsetEntry
import de.faserf.mediacore.video.AlignerConfig
import de.faserf.mediacore.video.AudioVideoVersionAligner
import de.faserf.mediacore.video.InMemoryVideoOffsetStore
import de.faserf.mediacore.video.MediaModeHandoffPayload
import de.faserf.mediacore.video.VideoOffsetStoreCodec
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class Wave1CMediaCoreTest {
    private val jsonType = "application/json".toMediaType()
    private val baseUrl = "https://hub.example.invalid"

    private fun bodyOf(req: Request): String {
        val body = req.body ?: return ""
        val buf = Buffer()
        body.writeTo(buf)
        return buf.readUtf8()
    }

    private fun fakeClient(recorded: MutableList<Pair<Request, String>>): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                recorded += req to bodyOf(req)
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{\"ok\":true}".toResponseBody(jsonType))
                    .build()
            }
            .build()

    @Test
    fun `media hub api supports queue array, likes, lyrics, scrobble, ai dj, and origin header safety`() = runTest {
        val recorded = mutableListOf<Pair<Request, String>>()
        val api = MediaHubApi({ baseUrl }, { "tok-123" }, fakeClient(recorded))

        val items = JSONArray().put(JSONObject().put("id", "t1")).put(JSONObject().put("id", "t2"))
        assertTrue(api.updateQueue(items).ok)
        assertEquals("/api/v1/user/queue", recorded.last().first.url.encodedPath)
        assertEquals(2, JSONArray(recorded.last().second).length())

        assertTrue(api.updateQueue(listOf(JSONObject().put("id", "t3"))).ok)
        assertEquals(1, JSONArray(recorded.last().second).length())

        assertTrue(api.resolveDownload(JSONObject().put("id", "t1")).ok)
        assertEquals("/api/v1/resolve/download", recorded.last().first.url.encodedPath)

        assertTrue(api.likeTrack("t1", true, JSONObject().put("title", "Song").put("artist", "Artist")).ok)
        assertEquals("/api/v1/user/like", recorded.last().first.url.encodedPath)
        assertEquals("liked=true", recorded.last().first.url.encodedQuery)
        val likeBody = JSONObject(recorded.last().second)
        assertEquals("t1", likeBody.getString("id"))
        assertEquals("t1", likeBody.getString("track_id"))
        assertEquals("Song", likeBody.getString("title"))

        assertTrue(api.removeLike(trackId = "t1").ok)
        assertEquals("DELETE", recorded.last().first.method)

        assertTrue(api.likedTracks().ok)
        assertEquals("/api/v1/user/likes", recorded.last().first.url.encodedPath)

        assertTrue(api.translateLyrics(listOf("Hello", "World"), "de").ok)
        assertEquals("/api/v1/lyrics/translate", recorded.last().first.url.encodedPath)
        assertEquals("de", JSONObject(recorded.last().second).getString("target_lang"))

        assertTrue(api.songMeaning("Nightcall", "Kavinsky").ok)
        assertEquals("/api/v1/lyrics/meaning", recorded.last().first.url.encodedPath)
        assertTrue(recorded.last().first.url.encodedQuery.orEmpty().contains("title=Nightcall"))

        assertTrue(api.listenBrainzScrobble(JSONObject().put("track_name", "Nightcall")).ok)
        assertEquals("/api/v1/scrobble/listenbrainz", recorded.last().first.url.encodedPath)

        assertTrue(api.aiDjIntro(JSONObject().put("mood", "night drive")).ok)
        assertEquals("/api/v1/ai-dj/intro", recorded.last().first.url.encodedPath)

        val streamUrl = api.playbackStreamUrl(JSONObject().put("id", "sp:9").put("provider", "spotify"), bitrate = 320)
        assertEquals("$baseUrl/api/v1/playback/stream?track_id=sp%3A9&provider=spotify&bitrate=320", streamUrl)

        assertTrue(api.isOwnOrigin("$baseUrl/api/v1/audio/stream"))
        assertFalse(api.isOwnOrigin("https://cdn.example.invalid/file.m4a"))
        assertEquals("Bearer tok-123", api.headersForStreamUrl("$baseUrl/stream")["Authorization"])
        assertFalse(api.headersForStreamUrl("https://cdn.example.invalid/file.m4a").containsKey("Authorization"))
    }

    @Test
    fun `rms aligner recovers synthetic offsets, persists cache, and maps handoff payload`() {
        val len = 800 // 8 seconds at 10ms hop
        val song = FloatArray(len) { i ->
            val t = i * 0.01
            val burst = if (i in 120..180 || i in 300..360 || i in 520..570) 0.9 else 0.08
            (burst * (0.65 + 0.35 * sin(t * 9.0))).toFloat()
        }
        val shiftFrames = 75 // video lags song by +750ms
        val video = FloatArray(len + 150) { j ->
            val srcIdx = j - shiftFrames
            if (srcIdx in song.indices) song[srcIdx] * 1.4f else 0.05f
        }

        val cfg = AlignerConfig(windowMs = 40, hopMs = 10, maxSearchWindowMs = 40_000L)
        val res = AudioVideoVersionAligner.alignEnvelopes(song, video, cfg)
        assertTrue("Expected reliable match", res.reliable)
        assertTrue("Expected high confidence, got ${res.confidence}", res.confidence > 0.95)
        assertTrue("Expected ~750ms offset, got ${res.offsetMs}", abs(res.offsetMs - 750L) <= 10L)

        val rev = AudioVideoVersionAligner.alignEnvelopes(video, song, cfg)
        assertTrue("Expected ~-750ms offset, got ${rev.offsetMs}", abs(rev.offsetMs + 750L) <= 10L)

        val sr = 8_000
        val songPcm = FloatArray(sr * 2) { idx ->
            val burst = if (idx in 2000..4000 || idx in 7000..9000) 0.8f else 0.05f
            burst * sin(idx * 0.08).toFloat()
        }
        val pad = sr / 4 // +250ms lag
        val videoPcm = FloatArray(songPcm.size + pad) { idx ->
            val src = idx - pad
            if (src in songPcm.indices) songPcm[src] else 0f
        }
        val pcmRes = AudioVideoVersionAligner.alignPcm(songPcm, sr, videoPcm, sr, cfg)
        assertTrue(pcmRes.reliable)
        assertTrue("Expected ~250ms PCM offset, got ${pcmRes.offsetMs}", abs(pcmRes.offsetMs - 250L) <= 20L)

        val entry = AlignedOffsetEntry("t1", "v1", 750L, 0.98, 1_000L)
        val decoded = VideoOffsetStoreCodec.decode(VideoOffsetStoreCodec.encode(mapOf(entry.compositeKey to entry)))
        assertEquals(750L, decoded[entry.compositeKey]?.offsetMs)

        val store = InMemoryVideoOffsetStore()
        store.putOffset("t1", "v1", 750L)
        assertEquals(750L, store.getOffset("t1", "v1"))
        store.removeOffset("t1", "v1")
        assertEquals(null, store.getOffset("t1", "v1"))

        val payload = MediaModeHandoffPayload("t1", "v1", positionMs = 10_000L, source = "ytmusic", queueIndex = 3, offsetMs = 750L)
        assertEquals(10_750L, payload.targetPositionForVideo())
        assertEquals(9_250L, payload.targetPositionForAudio())
        assertEquals(payload, MediaModeHandoffPayload.fromJson(payload.toJson()))
    }

    @Test
    fun `cross service link resolver strips tracking params and resolves via mock fetchers`() = runTest {
        val spotify = CrossServiceLinkResolver.parse("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC?si=abc&utm_source=copy&utm_medium=share")
        assertNotNull(spotify)
        assertEquals(MusicService.SPOTIFY, spotify!!.service)
        assertEquals(MediaEntityKind.TRACK, spotify.kind)
        assertEquals("4uLU6hMCjMI75M1A2tKUQC", spotify.entityId)
        assertEquals("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC", spotify.canonicalUrl)
        assertTrue(spotify.strippedTrackingParams.containsAll(setOf("si", "utm_source", "utm_medium")))

        val apple = CrossServiceLinkResolver.parse("https://music.apple.com/de/album/some-album/1440818584?i=1440818590&utm_campaign=x")
        assertNotNull(apple)
        assertEquals(MusicService.APPLE_MUSIC, apple!!.service)
        assertEquals("de", apple.storefront)
        assertEquals("1440818590", apple.entityId)

        val ytm = CrossServiceLinkResolver.parse("https://music.youtube.com/watch?v=dQw4w9WgXcQ&si=track&feature=share&pp=ygU")
        assertNotNull(ytm)
        assertEquals(MusicService.YOUTUBE_MUSIC, ytm!!.service)
        assertEquals("dQw4w9WgXcQ", ytm.entityId)
        assertEquals("https://music.youtube.com/watch?v=dQw4w9WgXcQ", ytm.canonicalUrl)

        val ytShort = CrossServiceLinkResolver.parse("https://youtu.be/dQw4w9WgXcQ?si=xyz&t=42")
        assertNotNull(ytShort)
        assertEquals(MusicService.YOUTUBE, ytShort!!.service)
        assertEquals("dQw4w9WgXcQ", ytShort.entityId)
        assertEquals(42L, ytShort.startSeconds)

        val deezer = CrossServiceLinkResolver.parse("https://www.deezer.com/en/track/3135556?utm_source=web")
        assertEquals("3135556", deezer?.entityId)

        val tidal = CrossServiceLinkResolver.parse("https://tidal.com/browse/track/77610756?feature=app")
        assertEquals("77610756", tidal?.entityId)
        assertEquals("https://tidal.com/browse/track/77610756", tidal?.canonicalUrl)

        val resolution = CrossServiceLinkResolver.resolve(
            rawUrl = "https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC?si=dropme",
            metadata = CrossServiceTrackMeta(title = "Song", artist = "Artist"),
            fetcher = { url ->
                when {
                    url.contains("listenbrainz") -> """{"recording_mbid":"mb-1","recording_name":"Song","artist_credit_name":"Artist","metadata":{"recording":{"isrcs":["GBAYE0601498"]}}}"""
                    url.contains("deezer.com/2.0/track/isrc") -> """{"id":3135556,"title":"Song","isrc":"GBAYE0601498","link":"https://www.deezer.com/track/3135556","artist":{"name":"Artist"}}"""
                    url.contains("itunes.apple.com") -> """{"results":[{"trackId":99,"trackName":"Song","artistName":"Artist","trackViewUrl":"https://music.apple.com/us/album/x/99?i=99&utm_source=x"}]}"""
                    else -> null
                }
            },
        )
        assertNotNull(resolution)
        assertEquals("GBAYE0601498", resolution!!.metadata?.isrc)
        assertTrue(resolution.matches.any { it.service == MusicService.DEEZER && it.matchedVia == CrossServiceLookupBackend.ISRC_INDEX })
        assertTrue(resolution.matches.any { it.service == MusicService.APPLE_MUSIC && !it.canonicalUrl.contains("utm_source") })
    }

    @Test
    fun `dsp 24 scenes, autoeq database, device routing, karaoke capability, and audio output policies work`() {
        assertEquals(24, DspScenePresets.ALL.size)
        assertEquals(24, DspScenePresets.ALL.map { it.id }.toSet().size)
        assertNotNull(DspScenePresets.byName("Warm Vinyl"))
        assertEquals(10, DspScenePresets.byId("hall")!!.toEqPreset().bands.size)

        val parsed = AutoEqDatabase.parseParametricProfile(
            id = "custom_hp",
            modelName = "Studio Pro",
            brand = "Acme",
            parametricText = """
                Preamp: -6.4 dB
                Filter 1: ON LSC Fc 105 Hz Gain 5.5 dB Q 0.70
                Filter 2: ON PK Fc 1450 Hz Gain -3.2 dB Q 2.10
                Filter 3: OFF PK Fc 3000 Hz Gain 9.0 dB Q 1.00
                Filter 4: ON HSC Fc 10000 Hz Gain -2.0 dB Q 0.71
            """.trimIndent(),
        )
        assertEquals(-6.4, parsed.eqPreset.preampDb, 0.001)
        assertEquals(3, parsed.eqPreset.bands.size)
        assertEquals(FilterKind.LOW_SHELF, parsed.eqPreset.bands[0].kind)
        assertTrue(AutoEqDatabase.search("sony xm5").any { it.id == "sony_wh1000xm5" })

        val router = PerDeviceProfileRouter()
        router.putRouteProfile(DeviceAudioProfile(AudioOutputRoute.USB_DAC, bitPerfectPreferred = true))
        router.putDeviceProfile("bt:xm5", DeviceAudioProfile(AudioOutputRoute.BLUETOOTH_A2DP, "bt:xm5", "studio", "sony_wh1000xm5"))
        assertEquals("sony_wh1000xm5", router.resolve(AudioOutputRoute.BLUETOOTH_A2DP, "bt:xm5").autoEqProfileId)
        assertTrue(router.resolve(AudioOutputRoute.USB_DAC).bitPerfectPreferred)

        // tvOnly fallback omits ONNX cleanly
        assertEquals(KaraokeMode.MID_SIDE_DSP, KaraokeRouter.resolveEffectiveMode(KaraokeMode.ONNX_STUDIO_FULL_FLEET, NoOpOnnxAudioSeparation))
        val mockOnnx = object : OnnxAudioSeparationCapability {
            override val isAvailable: Boolean = true
            override val modelVersion: String = "v1"
            override fun supportedModes(): Set<KaraokeMode> = KaraokeMode.entries.toSet()
            override fun separateInterleavedStereo(pcm: FloatArray, sampleRateHz: Int, mix: StemMixLevels): FloatArray = pcm
        }
        assertEquals(KaraokeMode.ONNX_STUDIO_FULL_FLEET, KaraokeRouter.resolveEffectiveMode(KaraokeMode.ONNX_STUDIO_FULL_FLEET, mockOnnx))
        val stereo = floatArrayOf(0.8f, 0.8f, -0.5f, 0.5f)
        KaraokeRouter.applyMidSideVocalSuppression(stereo, suppressionStrength = 1.0f)
        assertEquals(0.0f, stereo[0], 0.001f)
        assertEquals(-0.5f, stereo[2], 0.001f)

        val usbBypass = AudioOutputPolicy.decide(AudioPipelineContext(AudioOutputRoute.USB_DAC, dspEffectsActive = true, bitPerfectRequested = true))
        assertEquals(AudioOutputPath.BIT_PERFECT_USB_BYPASS, usbBypass.path)
        assertTrue(usbBypass.bypassDsp)

        val offload = AudioOutputPolicy.decide(AudioPipelineContext(AudioOutputRoute.BLUETOOTH_A2DP, offloadRequested = true))
        assertEquals(AudioOutputPath.HARDWARE_OFFLOAD, offload.path)
        assertTrue(offload.enableAudioOffload)

        val dspActive = AudioOutputPolicy.decide(AudioPipelineContext(AudioOutputRoute.BLUETOOTH_A2DP, eqActive = true, offloadRequested = true))
        assertEquals(AudioOutputPath.PCM_DSP_PIPELINE, dspActive.path)
        assertFalse(dspActive.enableAudioOffload)

        val mute = PauseWhenMutedPolicy(enabled = true, debounceMs = 1_000L)
        assertEquals(PauseWhenMutedAction.SCHEDULE_PAUSE, mute.evaluate(0f, isPlaying = true, nowMs = 0L))
        assertEquals(PauseWhenMutedAction.PAUSE_NOW, mute.evaluate(0f, isPlaying = true, nowMs = 1_000L))
        assertEquals(PauseWhenMutedAction.RESUME_ON_UNMUTE, mute.evaluate(0.5f, isPlaying = false, nowMs = 1_200L))

        val prefs = LearnedPlaybackPreferences()
        prefs.recordLoudness(TrackLoudnessEntry("t1", "a1", trackLufs = -8.0, albumLufs = -10.0, truePeakLinear = 1.0))
        assertTrue(prefs.computeLinearGain("t1", mode = LoudnessNormalizationMode.TRACK) < 1.0)
        prefs.setIntroStartOffsetMs("t1", 5_000L)
        assertEquals(5_000L, prefs.getIntroStartOffsetMs("t1"))
        prefs.setIntroStartOffsetMs("t1", 0L)
        assertEquals(0L, prefs.getIntroStartOffsetMs("t1"))
    }

    @Test
    fun `advanced lyrics codec handles ttml, duet lanes, ruby, pause dots, and embedded tag descriptors`() {
        val ttml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <head><metadata>
                <ttm:agent xml:id="v1" type="person"/>
                <ttm:agent xml:id="v2" type="person"/>
              </metadata></head>
              <body><div>
                <p begin="00:01.000" end="00:03.000" ttm:agent="v1">
                  <span begin="00:01.000" end="00:01.900">Hello</span>
                  <span begin="00:01.900" end="00:02.800">world</span>
                  <span ttm:role="x-roman">konnichiwa</span>
                </p>
                <p begin="00:11.000" end="00:13.000" ttm:agent="v2">
                  <ruby>東京<rt>とうきょう</rt></ruby>
                </p>
                <p begin="00:14.000" end="00:16.000" ttm:role="x-bg">Ooh yeah</p>
              </div></body>
            </tt>
        """.trimIndent()

        val lines = AdvancedLyricsCodec.parseTtml(ttml)
        val voiced = lines.filterNot { it.isGap }
        assertEquals(3, voiced.size)
        assertEquals(LyricVoiceLane.LEFT, voiced[0].voiceLane)
        assertEquals(2, voiced[0].words.size)
        assertEquals("konnichiwa", voiced[0].romanization)
        assertEquals(LyricVoiceLane.RIGHT, voiced[1].voiceLane)
        assertEquals("東京", voiced[1].text)
        assertEquals("とうきょう", voiced[1].rubyTokens.first().reading)
        assertEquals(LyricVoiceLane.BACKGROUND, voiced[2].voiceLane)

        val gaps = AdvancedLyricsCodec.detectPauseDotGaps(lines, minGapMs = 4_000L)
        assertEquals(1, gaps.size)
        assertEquals(2, gaps[0].dotCount)

        assertEquals("漢字", AdvancedLyricsCodec.stripRubyReadings("漢字《かんじ》"))
        assertEquals("漢字", AdvancedLyricsCodec.stripRubyReadings("漢字(かんじ)"))

        val duetLrc = LrcCodec.parseLrc("[00:01.00]v1: First\n[00:03.00]v2: Second\n[00:05.00]bg: Echo")
        assertEquals(LyricVoiceLane.LEFT, duetLrc[0].voiceLane)
        assertEquals(LyricVoiceLane.RIGHT, duetLrc[1].voiceLane)
        assertEquals(LyricVoiceLane.BACKGROUND, duetLrc[2].voiceLane)

        assertEquals(EmbeddedLyricsFormat.ID3_USLT, AdvancedLyricsCodec.resolveEmbeddedDescriptor("USLT")?.format)
        assertEquals(EmbeddedLyricsFormat.ID3_SYLT, AdvancedLyricsCodec.resolveEmbeddedDescriptor("SYLT")?.format)
        assertEquals(EmbeddedLyricsFormat.MP4_CLYR, AdvancedLyricsCodec.resolveEmbeddedDescriptor("\u00A9lyr")?.format)
        assertEquals(EmbeddedLyricsFormat.VORBIS_LYRICS, AdvancedLyricsCodec.resolveEmbeddedDescriptor("LYRICS")?.format)
        assertEquals(EmbeddedLyricsFormat.VORBIS_LYRICS, AdvancedLyricsCodec.descriptorForContainer("flac").format)

        val sylt = AdvancedLyricsCodec.parseSyltFrames(listOf(1_000L to "v1: Line A", 3_000L to "v2: Line B"))
        assertEquals(2, sylt.size)
        assertEquals(LyricVoiceLane.LEFT, sylt[0].voiceLane)

        val plainEmbedded = AdvancedLyricsCodec.parseEmbeddedTagPayload("Line one\nLine two")
        assertEquals(2, plainEmbedded.size)
        assertEquals("Line one", plainEmbedded[0].text)
    }
}
