// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediacore

import de.faserf.mediacore.engine.AdaptiveDynamicRangeProcessor
import de.faserf.mediacore.engine.AutoMixCamelotClassifier
import de.faserf.mediacore.engine.HarmonicCompatibilityTier
import de.faserf.mediacore.engine.MusicHapticsAnalyzer
import de.faserf.mediacore.engine.ReplayGainCalculator
import de.faserf.mediacore.engine.ReplayGainMode
import de.faserf.mediacore.engine.SignalPathEvaluator
import de.faserf.mediacore.engine.SignalPathInput
import de.faserf.mediacore.engine.SmartTransitionPlanner
import de.faserf.mediacore.engine.UsbBitPerfectPolicy
import de.faserf.mediacore.engine.UsbMixerCandidate
import de.faserf.mediacore.lyrics.LyricVoice
import de.faserf.mediacore.lyrics.LyricsClockEvaluator
import de.faserf.mediacore.lyrics.WordByWordLyricsParser
import de.faserf.mediacore.queue.AdaptiveCacheEvictor
import de.faserf.mediacore.queue.CacheEntryMeta
import de.faserf.mediacore.queue.FisherYatesShuffleOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RhythmEnginesParityTest {
    @Test
    fun signalPathIdentifiesBitPerfectAndPenalizesLossy() {
        val bp = SignalPathEvaluator.evaluate(
            SignalPathInput(
                sourceCodec = "FLAC",
                sourceSampleRateHz = 96_000,
                sourceBitDepth = 24,
                isLosslessSource = true,
                outputSampleRateHz = 96_000,
                outputBitDepth = 24,
                outputDeviceName = "USB DAC",
                isUsbDevice = true,
                bitPerfectMixerActive = true,
                bitPerfectRequested = true,
            ),
        )
        assertTrue(bp.isBitPerfect)
        assertEquals("BIT-PERFECT", bp.badgeLabel)
        assertEquals(100, bp.fidelityScore)

        val lossy = SignalPathEvaluator.evaluate(
            SignalPathInput(sourceCodec = "OPUS", isLosslessSource = false, hasActiveEq = true),
        )
        assertFalse(lossy.isBitPerfect)
        assertTrue(lossy.fidelityScore < 85)
    }

    @Test
    fun camelotClassifierAndTransitionPlannerMatchAdjacentKeys() {
        assertEquals("8A", AutoMixCamelotClassifier.parseToCamelotKey("Am").code)
        assertEquals("8B", AutoMixCamelotClassifier.parseToCamelotKey("C major").code)
        val match = AutoMixCamelotClassifier.evaluate("8A", "9A")
        assertEquals(HarmonicCompatibilityTier.PERFECT_LOCK, match.tier)
        val plan = SmartTransitionPlanner.plan(124.0, "8A", 126.0, "9A", baseCrossfadeSec = 8)
        assertTrue(plan.crossfadeMs in 8_000L..12_000L)
        assertEquals(0.50f, plan.bassSwapAtFraction)
    }

    @Test
    fun replayGainParsesTagsAndDrcNormalizesQuietSignal() {
        val tags = ReplayGainCalculator.parseTags(
            mapOf("REPLAYGAIN_TRACK_GAIN" to "-6.02 dB", "REPLAYGAIN_TRACK_PEAK" to "0.95"),
        )
        val gain = ReplayGainCalculator.computeLinearGain(tags, ReplayGainMode.TRACK)
        assertTrue(gain in 0.48f..0.52f)

        val drc = AdaptiveDynamicRangeProcessor(sampleRateHz = 48_000)
        val buf = FloatArray(48_000) { (sin(it * 2.0 * PI * 440.0 / 48_000.0) * 0.05).toFloat() }
        drc.processInPlace(buf, 24_000, 2, enabled = true)
        assertTrue(drc.currentGain > 1.05f)
    }

    @Test
    fun hapticsAnalyzerAndUsbPolicyWorkPureJvm() {
        val analyzer = MusicHapticsAnalyzer(48_000)
        val kick = FloatArray(1024) { (sin(it * 2.0 * PI * 65.0 / 48_000.0) * 0.85).toFloat() }
        val frame = analyzer.analyzeInterleaved(kick, 512, 2)
        assertTrue(frame.bassEnergy > 0.1f)
        val idx = UsbBitPerfectPolicy.selectBitPerfectProfileIndex(
            offered = listOf(
                UsbMixerCandidate(2, 48_000, 2, true),
                UsbMixerCandidate(4, 96_000, 2, true),
            ),
            pcmEncoding = 4,
            sampleRateHz = 96_000,
            channelCount = 2,
        )
        assertEquals(1, idx)
        assertEquals(-1, UsbBitPerfectPolicy.selectBitPerfectProfileIndex(listOf(UsbMixerCandidate(2, 48_000, 2, true)), 4, 96_000, 2))
    }

    @Test
    fun shuffleOrderPinsAnchorAndCacheEvictorRespectsPins() {
        val order = FisherYatesShuffleOrder.create(length = 8, anchorIndex = 5, random = Random(42))
        assertEquals(5, order.firstIndex)
        assertEquals(8, order.toOrderList().distinct().size)

        val evicted = AdaptiveCacheEvictor.selectEvictionCandidates(
            entries = listOf(
                CacheEntryMeta("pinned", 100, lastAccessEpochMs = 0L, playCount = 1, pinned = true),
                CacheEntryMeta("stale", 100, lastAccessEpochMs = 1_000L, playCount = 1, pinned = false),
                CacheEntryMeta("hot", 100, lastAccessEpochMs = 999_000L, playCount = 20, pinned = false),
            ),
            maxBudgetBytes = 200,
            nowEpochMs = 1_000_000L,
        )
        assertEquals(listOf("stale"), evicted)
    }

    @Test
    fun wordByWordParserHandlesEnhancedLrcAndTtml() {
        val lrc = WordByWordLyricsParser.parse("[00:10.00]v2:<00:10.00>Hello <00:10.50>world")
        assertEquals(1, lrc.size)
        assertEquals(LyricVoice.DUET, lrc[0].voice)
        assertEquals(2, lrc[0].words.size)

        val ttml = WordByWordLyricsParser.parse(
            "<tt><body><div><p begin=\"00:05.000\" end=\"00:08.000\"><span begin=\"00:05.000\" end=\"00:06.000\">Night</span><span begin=\"00:06.000\" end=\"00:07.500\">call</span></p></div></body></tt>",
        )
        assertEquals(1, ttml.size)
        val snap = LyricsClockEvaluator.evaluate(ttml, positionMs = 5_400L, offsetMs = 100L)
        assertEquals(0, snap.lineIndex)
        assertTrue(snap.wordProgresses[0] > 0.3f)
    }
}
