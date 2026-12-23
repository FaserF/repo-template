package de.faserf.mediacore

import androidx.media3.common.C
import de.faserf.mediacore.cache.BackgroundBudget
import de.faserf.mediacore.cache.LibraryMutationOutbox
import de.faserf.mediacore.cache.MutationKind
import de.faserf.mediacore.cache.OutboxMutation
import de.faserf.mediacore.cache.PredictiveCachePlanner
import de.faserf.mediacore.cache.PrefetchRequest
import de.faserf.mediacore.cache.PrefetchTier
import de.faserf.mediacore.engine.BiquadFilterMath
import de.faserf.mediacore.engine.CrossfadeFilterAudioProcessor
import de.faserf.mediacore.engine.DualDeckStateMachine
import de.faserf.mediacore.engine.TransitionEngine
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediacore.extensions.ExtensionActionTier
import de.faserf.mediacore.extensions.ExtensionUiPatch
import de.faserf.mediacore.extensions.SurfaceGuard
import de.faserf.mediacore.extensions.SurfaceGuardVerdict
import de.faserf.mediacore.queue.QueueDragMath
import de.faserf.mediacore.resolvers.SponsorBlockSegment
import de.faserf.mediacore.resolvers.StreamSourceTier
import de.faserf.mediacore.resolvers.TrackCandidate
import de.faserf.mediacore.resolvers.WaterfallStreamResolver
import de.faserf.mediacore.sync.BackoffSchedule
import de.faserf.mediacore.sync.DriftCorrection
import de.faserf.mediacore.sync.OrpheonPassInvite
import de.faserf.mediacore.sync.PlaybackSnapshot
import de.faserf.mediacore.sync.PlaybackStateReducer
import de.faserf.mediacore.sync.TogetherAndPassSync
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCoreTest {
    @Test
    fun `24-bit hi-res PCM bypasses PCM16 DSP processor`() {
        assertTrue(CrossfadeFilterAudioProcessor.shouldBypassProcessor(enabled = false, pcmEncoding = C.ENCODING_PCM_16BIT))
        assertTrue(CrossfadeFilterAudioProcessor.shouldBypassProcessor(enabled = true, pcmEncoding = C.ENCODING_PCM_24BIT))
        assertTrue(CrossfadeFilterAudioProcessor.shouldBypassProcessor(enabled = true, pcmEncoding = C.ENCODING_PCM_FLOAT))
        assertFalse(CrossfadeFilterAudioProcessor.shouldBypassProcessor(enabled = true, pcmEncoding = C.ENCODING_PCM_16BIT))
    }

    @Test
    fun `transition engine evaluates SWAP, BRAKE, and 8 percent tempo match`() {
        val swap = TransitionEngine.evaluate(TransitionStyle.SWAP, 0.5f, bpmOut = 120f, bpmIn = 124f)
        assertEquals(0.5f, swap.bassSwapOutGain, 0.01f)
        assertEquals(0.5f, swap.bassSwapInGain, 0.01f)
        assertTrue(swap.playbackSpeedIn in 0.92f..1.08f)

        val brakeEnd = TransitionEngine.evaluate(TransitionStyle.BRAKE, 0.95f)
        assertTrue(brakeEnd.playbackSpeedOut < 0.15f)
        assertTrue(TransitionEngine.shouldUseGaplessBypass(true, "Dark Side", "Dark Side"))
        assertEquals(1.0f, TransitionEngine.tempoMatchRatio(120f, 150f), 0.001f)
    }

    @Test
    fun `autoEQ parser and soft peak limiter behave cleanly`() {
        val text = "Preamp: -4.5 dB\nFilter 1: ON PK Fc 100 Hz Gain 4.0 dB Q 1.4\nFilter 2: ON LSC Fc 80 Hz Gain 2.5 dB Q 0.7"
        val preset = BiquadFilterMath.parseAutoEq("Studio", text)
        assertEquals(-4.5, preset.preampDb, 0.01)
        assertEquals(2, preset.bands.size)
        assertTrue(BiquadFilterMath.softLimit(1.8) < 0.90)
    }

    @Test
    fun `surface guard blocks protected surfaces and unapproved critical actions`() {
        assertTrue(SurfaceGuard.validate(ExtensionUiPatch("ext", "HOME_CHROME")) is SurfaceGuardVerdict.Denied)
        assertTrue(SurfaceGuard.validate(ExtensionUiPatch("ext", "custom_card", ExtensionActionTier.CRITICAL, false)) is SurfaceGuardVerdict.Denied)
        assertTrue(SurfaceGuard.validate(ExtensionUiPatch("ext", "custom_card", ExtensionActionTier.NORMAL)) is SurfaceGuardVerdict.Allowed)
    }

    @Test
    fun `waterfall deduplicates ISRC and skips sponsorblock segments`() {
        val c1 = TrackCandidate("1", "Track", "Artist", 180_000L, isrc = "US123", sourceTier = StreamSourceTier.LOCAL_FLAC)
        val c2 = TrackCandidate("2", "Track", "Artist", 180_500L, isrc = "US123", sourceTier = StreamSourceTier.INNERTUBE_DIRECT)
        val dedup = WaterfallStreamResolver.deduplicate(listOf(c2, c1))
        assertEquals(1, dedup.size)
        assertEquals(StreamSourceTier.LOCAL_FLAC, dedup.first().sourceTier)
        val skip = WaterfallStreamResolver.findSkipTargetMs(15_000L, listOf(SponsorBlockSegment("sponsor", 10_000L, 25_000L)))
        assertEquals(25_000L, skip)
    }

    @Test
    fun `cache planner respects thermal guard, cellular cap, and coalescing`() {
        val planner = PredictiveCachePlanner(coalesceWindowMs = 2_000L)
        val reqs = listOf(
            PrefetchRequest("a", PrefetchTier.NEXT, 5_000L),
            PrefetchRequest("b", PrefetchTier.DEEP, 5_000L),
        )
        assertTrue(planner.plan(reqs, BackgroundBudget(isMetered = false), thermalStatus = 2, nowMs = 5_000L).isEmpty())
        val metered = planner.plan(reqs, BackgroundBudget(isMetered = true), thermalStatus = 0, nowMs = 5_000L)
        assertEquals(listOf("a"), metered.map { it.trackId })
    }

    @Test
    fun `outbox deduplicates mutations and together sync nudges speed`() {
        val outbox = LibraryMutationOutbox()
        val m = OutboxMutation("id-1", MutationKind.LIKE, """{"track":"t1"}""", 1_000L)
        assertTrue(outbox.enqueue(m))
        assertFalse(outbox.enqueue(m))
        assertEquals(1, outbox.size())
        outbox.acknowledge(listOf("id-1"))
        assertEquals(0, outbox.size())

        assertTrue(TogetherAndPassSync.correctDrift(1000L, 1010L) is DriftCorrection.InSync)
        assertTrue(TogetherAndPassSync.correctDrift(1000L, 1150L) is DriftCorrection.RateNudge)
        assertTrue(TogetherAndPassSync.correctDrift(1000L, 2000L) is DriftCorrection.HardSeek)

        val invite = OrpheonPassInvite("192.168.1.5", 8098, "abcXYZ")
        val parsed = TogetherAndPassSync.parsePassUri(TogetherAndPassSync.buildPassUri(invite))
        assertNotNull(parsed)
        assertEquals(invite, parsed)
    }

    @Test
    fun `queue drag math, deck state machine, backoff, and reducer work monotonically`() {
        val expected = QueueDragMath.moveItem(listOf("a", "b", "c"), 0, 2)
        assertEquals(listOf("b", "c", "a"), expected)
        val pending = QueueDragMath.PendingMove(expected, createdAtMs = 1000L)
        val (kept, stillPending) = QueueDragMath.reconcile(listOf("a", "b", "c"), pending, nowMs = 1800L)
        assertEquals(expected, kept)
        val (confirmed, cleared) = QueueDragMath.reconcile(expected, stillPending, nowMs = 2000L)
        assertEquals(expected, confirmed)
        assertNull(cleared)

        val sm = DualDeckStateMachine()
        assertEquals(1000L, BackoffSchedule.delayMs(0, jitterFactor = 0.0))
        assertTrue(sm.tick(positionMs = 98_000L, durationMs = 100_000L, nowEpochMs = 0L).isCrossfading)
        val snap = PlaybackStateReducer.apply(
            PlaybackSnapshot(),
            JSONObject().put("type", "snapshot").put("rev", 3)
                .put("state", JSONObject().put("is_playing", true).put("user_queue", JSONArray().put(JSONObject().put("id", "t1")))),
        )
        assertTrue(snap.isPlaying)
        assertEquals(1, snap.queue.size)
    }

    @Test
    fun `media hub api builds encoded audioStreamUrl`() {
        val api = de.faserf.mediacore.sync.MediaHubApi(
            baseUrlProvider = { "https://example.invalid/" },
            tokenProvider = { "tok" },
        )
        assertEquals(
            "https://example.invalid/api/v1/audio/stream?track_id=abc%20123",
            api.audioStreamUrl("abc 123"),
        )
    }
}
