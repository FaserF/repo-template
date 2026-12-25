// SPDX-License-Identifier: MIT
package de.faserf.mediacore.video

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Payload carried across seamless 1-tap Song <-> Music Video handoffs.
 * Positive [offsetMs] means the video stream lags the audio track
 * (`videoPositionMs = audioPositionMs + offsetMs`).
 */
data class MediaModeHandoffPayload(
    val trackId: String,
    val videoId: String,
    val positionMs: Long,
    val source: String = "",
    val queueIndex: Int = 0,
    val offsetMs: Long = 0L,
) {
    fun targetPositionForVideo(): Long = AudioVideoVersionAligner.audioToVideoPositionMs(positionMs, offsetMs)

    fun targetPositionForAudio(): Long = AudioVideoVersionAligner.videoToAudioPositionMs(positionMs, offsetMs)

    fun toJson(): JSONObject = JSONObject()
        .put("track_id", trackId)
        .put("video_id", videoId)
        .put("position_ms", positionMs.coerceAtLeast(0L))
        .put("source", source)
        .put("queue_index", queueIndex.coerceAtLeast(0))
        .put("offset_ms", offsetMs)

    companion object {
        fun fromJson(json: JSONObject): MediaModeHandoffPayload = MediaModeHandoffPayload(
            trackId = json.optString("track_id", ""),
            videoId = json.optString("video_id", ""),
            positionMs = json.optLong("position_ms", 0L).coerceAtLeast(0L),
            source = json.optString("source", ""),
            queueIndex = json.optInt("queue_index", 0).coerceAtLeast(0),
            offsetMs = json.optLong("offset_ms", 0L),
        )
    }
}

/** Persistent cache contract for pre-aligned track/video millisecond offsets. */
interface VideoOffsetStore {
    fun getOffset(trackId: String, videoId: String): Long?
    fun putOffset(trackId: String, videoId: String, offsetMs: Long)
    fun removeOffset(trackId: String, videoId: String)
    fun clear()
}

/** Thread-safe in-memory [VideoOffsetStore] for tests and ephemeral sessions. */
class InMemoryVideoOffsetStore : VideoOffsetStore {
    private val map = ConcurrentHashMap<String, Long>()

    private fun key(trackId: String, videoId: String): String =
        "${trackId.trim()}|${videoId.trim()}"

    override fun getOffset(trackId: String, videoId: String): Long? = map[key(trackId, videoId)]

    override fun putOffset(trackId: String, videoId: String, offsetMs: Long) {
        if (trackId.isNotBlank() && videoId.isNotBlank()) {
            map[key(trackId, videoId)] = offsetMs
        }
    }

    override fun removeOffset(trackId: String, videoId: String) {
        map.remove(key(trackId, videoId))
    }

    override fun clear() {
        map.clear()
    }
}

/**
 * Configuration for RMS energy-envelope cross-correlation between an audio track
 * and its music video counterpart.
 */
data class AlignerConfig(
    val windowMs: Int = 40,
    val hopMs: Int = 10,
    val maxSearchWindowMs: Long = 40_000L,
    val minConfidence: Double = 0.35,
    val minOverlapFrames: Int = 25,
) {
    init {
        require(windowMs >= 5) { "windowMs must be >= 5" }
        require(hopMs in 1..windowMs) { "hopMs must be in 1..windowMs" }
        require(maxSearchWindowMs > 0L) { "maxSearchWindowMs must be > 0" }
    }
}

/**
 * Alignment output where [offsetMs] = `videoPositionMs - audioPositionMs`.
 *
 * Example: if a music video has a 12,000 ms cinematic intro before the song starts,
 * [offsetMs] is `+12_000L`, so audio at `t = 5_000 ms` maps to video at `t = 17_000 ms`.
 */
data class AlignmentResult(
    val offsetMs: Long,
    val confidence: Double,
    val matchedOverlapMs: Long,
    val reliable: Boolean,
)

data class AlignedOffsetEntry(
    val audioTrackId: String,
    val videoId: String,
    val offsetMs: Long,
    val confidence: Double,
    val updatedAtEpochMs: Long,
) {
    val compositeKey: String get() = "${audioTrackId.trim()}|${videoId.trim()}"
}

/**
 * Clean-room RMS energy-envelope cross-correlation aligner for 1-tap Song <-> Video switching.
 *
 * Extracts a 40 ms sliding-window RMS envelope at 10 ms hops from both streams and computes
 * normalized Pearson cross-correlation across `[-40s, +40s]` with parabolic sub-hop refinement.
 */
object AudioVideoVersionAligner {
    const val DEFAULT_WINDOW_MS = 40
    const val DEFAULT_HOP_MS = 10
    const val DEFAULT_MAX_SEARCH_MS = 40_000L

    /** Downmix interleaved PCM16 samples (`channels >= 1`) to normalized mono floats in `[-1, 1]`. */
    fun pcm16ToMonoFloat(interleaved: ShortArray, channels: Int = 2): FloatArray {
        val ch = channels.coerceAtLeast(1)
        val frames = interleaved.size / ch
        val mono = FloatArray(frames)
        val invScale = 1.0f / (32768.0f * ch)
        for (f in 0 until frames) {
            var sum = 0f
            val base = f * ch
            for (c in 0 until ch) {
                sum += interleaved[base + c].toFloat()
            }
            mono[f] = sum * invScale
        }
        return mono
    }

    /** Compute sliding-window RMS energy envelope (40 ms window, 10 ms hop by default). */
    fun computeRmsEnvelope(
        monoSamples: FloatArray,
        sampleRateHz: Int,
        config: AlignerConfig = AlignerConfig(),
    ): FloatArray {
        val sr = sampleRateHz.coerceAtLeast(1_000)
        val windowSamples = max(1, (sr.toLong() * config.windowMs / 1_000L).toInt())
        val hopSamples = max(1, (sr.toLong() * config.hopMs / 1_000L).toInt())
        if (monoSamples.size < windowSamples) return FloatArray(0)

        val frameCount = ((monoSamples.size - windowSamples) / hopSamples) + 1
        val envelope = FloatArray(frameCount)
        // Prefix sum of squares gives exact O(N) RMS computation regardless of window overlap.
        val prefixSq = DoubleArray(monoSamples.size + 1)
        for (i in monoSamples.indices) {
            val s = monoSamples[i].toDouble()
            prefixSq[i + 1] = prefixSq[i] + (s * s)
        }
        val invWindow = 1.0 / windowSamples.toDouble()
        for (frame in 0 until frameCount) {
            val start = frame * hopSamples
            val sumSq = (prefixSq[start + windowSamples] - prefixSq[start]).coerceAtLeast(0.0)
            envelope[frame] = sqrt(sumSq * invWindow).toFloat()
        }
        return envelope
    }

    /** Align raw mono PCM buffers directly and return millisecond offset + confidence. */
    fun alignPcm(
        audioMono: FloatArray,
        audioSampleRateHz: Int,
        videoMono: FloatArray,
        videoSampleRateHz: Int,
        config: AlignerConfig = AlignerConfig(),
    ): AlignmentResult {
        val audioEnv = computeRmsEnvelope(audioMono, audioSampleRateHz, config)
        val videoEnv = computeRmsEnvelope(videoMono, videoSampleRateHz, config)
        return alignEnvelopes(audioEnv, videoEnv, config)
    }

    /**
     * Cross-correlate two precomputed RMS envelopes (sampled at [AlignerConfig.hopMs]).
     * Uses exact full scan for typical envelopes and coarse-to-fine scan for long (>40s) envelopes.
     */
    fun alignEnvelopes(
        audioEnvelope: FloatArray,
        videoEnvelope: FloatArray,
        config: AlignerConfig = AlignerConfig(),
    ): AlignmentResult {
        val minFrames = min(audioEnvelope.size, videoEnvelope.size)
        val requiredOverlap = min(minFrames, max(8, min(config.minOverlapFrames, minFrames / 2)))
        if (minFrames < 8) {
            return AlignmentResult(0L, 0.0, 0L, reliable = false)
        }

        val maxLagFrames = (config.maxSearchWindowMs / config.hopMs).toInt()
            .coerceAtMost(max(audioEnvelope.size, videoEnvelope.size) - requiredOverlap)
            .coerceAtLeast(0)

        var bestLag = 0
        var bestCorr = -1.0
        var bestOverlap = 0

        if (audioEnvelope.size <= 4_500 && videoEnvelope.size <= 4_500) {
            for (lag in -maxLagFrames..maxLagFrames) {
                val (corr, overlap) = pearsonAtLag(audioEnvelope, videoEnvelope, lag, requiredOverlap)
                if (corr > bestCorr) {
                    bestCorr = corr
                    bestLag = lag
                    bestOverlap = overlap
                }
            }
        } else {
            // Two-stage coarse-to-fine scan for multi-minute tracks keeps runtime low on mobile CPUs.
            val coarseStep = 4
            val candidates = mutableListOf<Pair<Int, Double>>()
            var lag = -maxLagFrames
            while (lag <= maxLagFrames) {
                val (corr, _) = pearsonAtLag(audioEnvelope, videoEnvelope, lag, requiredOverlap)
                candidates += lag to corr
                lag += coarseStep
            }
            val topPeaks = candidates.sortedByDescending { it.second }.take(5).map { it.first }
            val evaluated = HashSet<Int>()
            for (peak in topPeaks) {
                val lo = max(-maxLagFrames, peak - coarseStep * 2)
                val hi = min(maxLagFrames, peak + coarseStep * 2)
                for (fineLag in lo..hi) {
                    if (!evaluated.add(fineLag)) continue
                    val (corr, overlap) = pearsonAtLag(audioEnvelope, videoEnvelope, fineLag, requiredOverlap)
                    if (corr > bestCorr) {
                        bestCorr = corr
                        bestLag = fineLag
                        bestOverlap = overlap
                    }
                }
            }
        }

        val refinedLag = refineSubHopLag(audioEnvelope, videoEnvelope, bestLag, maxLagFrames, requiredOverlap, bestCorr)
        val rawOffsetMs = (refinedLag * config.hopMs.toDouble()).roundToLong()
            .coerceIn(-config.maxSearchWindowMs, config.maxSearchWindowMs)
        val clampedConfidence = bestCorr.coerceIn(0.0, 1.0)
        val overlapMs = bestOverlap.toLong() * config.hopMs
        val reliable = clampedConfidence >= config.minConfidence && bestOverlap >= requiredOverlap

        return AlignmentResult(
            offsetMs = if (reliable) rawOffsetMs else 0L,
            confidence = clampedConfidence,
            matchedOverlapMs = overlapMs,
            reliable = reliable,
        )
    }

    /** Convert current audio playback timestamp to the equivalent music video position. */
    fun audioToVideoPositionMs(audioPositionMs: Long, offsetMs: Long): Long =
        (audioPositionMs + offsetMs).coerceAtLeast(0L)

    /** Convert current music video playback timestamp back to the equivalent audio track position. */
    fun videoToAudioPositionMs(videoPositionMs: Long, offsetMs: Long): Long =
        (videoPositionMs - offsetMs).coerceAtLeast(0L)

    private fun refineSubHopLag(
        audio: FloatArray,
        video: FloatArray,
        bestLag: Int,
        maxLag: Int,
        minOverlap: Int,
        centerCorr: Double,
    ): Double {
        if (bestLag <= -maxLag || bestLag >= maxLag) return bestLag.toDouble()
        val leftCorr = pearsonAtLag(audio, video, bestLag - 1, minOverlap).first
        val rightCorr = pearsonAtLag(audio, video, bestLag + 1, minOverlap).first
        val denom = leftCorr - 2.0 * centerCorr + rightCorr
        if (denom >= -1e-9) return bestLag.toDouble()
        val delta = (0.5 * (leftCorr - rightCorr) / denom).coerceIn(-0.5, 0.5)
        return bestLag.toDouble() + delta
    }

    private fun pearsonAtLag(
        audio: FloatArray,
        video: FloatArray,
        lag: Int,
        minOverlap: Int,
    ): Pair<Double, Int> {
        val start = max(0, -lag)
        val end = min(audio.size, video.size - lag)
        val count = end - start
        if (count < minOverlap) return -1.0 to 0

        var sumA = 0.0
        var sumV = 0.0
        var sumAA = 0.0
        var sumVV = 0.0
        var sumAV = 0.0
        for (i in start until end) {
            val a = audio[i].toDouble()
            val v = video[i + lag].toDouble()
            sumA += a
            sumV += v
            sumAA += a * a
            sumVV += v * v
            sumAV += a * v
        }
        val n = count.toDouble()
        val cov = sumAV - (sumA * sumV) / n
        val varA = (sumAA - (sumA * sumA) / n).coerceAtLeast(0.0)
        val varV = (sumVV - (sumV * sumV) / n).coerceAtLeast(0.0)
        val denom = sqrt(varA * varV)
        if (denom <= 1e-12) return 0.0 to count
        return (cov / denom).coerceIn(-1.0, 1.0) to count
    }
}

/**
 * Persistent JSON codec + LRU map helper for caching computed Song <-> Video alignment offsets.
 */
object VideoOffsetStoreCodec {
    private const val SCHEMA_VERSION = 1

    fun encode(entries: Map<String, AlignedOffsetEntry>): String {
        val arr = JSONArray()
        entries.values.sortedByDescending { it.updatedAtEpochMs }.forEach { e ->
            arr.put(
                JSONObject()
                    .put("audio_track_id", e.audioTrackId)
                    .put("video_id", e.videoId)
                    .put("offset_ms", e.offsetMs)
                    .put("confidence", e.confidence)
                    .put("updated_at_ms", e.updatedAtEpochMs),
            )
        }
        return JSONObject()
            .put("version", SCHEMA_VERSION)
            .put("entries", arr)
            .toString()
    }

    fun decode(rawJson: String, maxAbsOffsetMs: Long = AudioVideoVersionAligner.DEFAULT_MAX_SEARCH_MS): Map<String, AlignedOffsetEntry> {
        if (rawJson.isBlank()) return emptyMap()
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyMap()
        val arr = root.optJSONArray("entries") ?: return emptyMap()
        val out = LinkedHashMap<String, AlignedOffsetEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val audioId = obj.optString("audio_track_id", "").trim()
            val videoId = obj.optString("video_id", "").trim()
            if (audioId.isEmpty() || videoId.isEmpty()) continue
            val entry = AlignedOffsetEntry(
                audioTrackId = audioId,
                videoId = videoId,
                offsetMs = obj.optLong("offset_ms", 0L).coerceIn(-maxAbsOffsetMs, maxAbsOffsetMs),
                confidence = obj.optDouble("confidence", 0.0).coerceIn(0.0, 1.0),
                updatedAtEpochMs = obj.optLong("updated_at_ms", 0L),
            )
            out[entry.compositeKey] = entry
        }
        return out
    }

    fun upsert(
        current: Map<String, AlignedOffsetEntry>,
        entry: AlignedOffsetEntry,
        maxEntries: Int = 500,
    ): Map<String, AlignedOffsetEntry> {
        val merged = LinkedHashMap(current)
        merged[entry.compositeKey] = entry
        if (merged.size <= maxEntries) return merged
        return merged.values
            .sortedByDescending { it.updatedAtEpochMs }
            .take(maxEntries.coerceAtLeast(1))
            .associateBy { it.compositeKey }
    }
}
