// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediacore.engine

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

enum class ReplayGainMode(val id: String, val label: String) {
    OFF("off", "Off"),
    TRACK("track", "Track"),
    ALBUM("album", "Album"),
    ;

    companion object {
        fun fromId(raw: String?): ReplayGainMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: TRACK
    }
}

/** Parsed ReplayGain / EBU R128 loudness metadata. */
data class ReplayGainTags(
    val trackGainDb: Double? = null,
    val trackPeak: Double? = null,
    val albumGainDb: Double? = null,
    val albumPeak: Double? = null,
) {
    val hasAny: Boolean get() = trackGainDb != null || albumGainDb != null
}

/** Parses ID3/Vorbis/R128 ReplayGain tags and computes safe linear gain multipliers. */
object ReplayGainCalculator {
    private val DB_REGEX = Regex("([+-]?\\d+(?:\\.\\d+)?)")
    private const val R128_TO_RG_OFFSET_DB = 5.0 // R128 (-23 LUFS) -> ReplayGain (-18 LUFS)

    fun parseTags(rawTags: Map<String, String>): ReplayGainTags {
        val norm = rawTags.entries.associate { (k, v) -> k.trim().uppercase() to v.trim() }
        val r128Track = norm["R128_TRACK_GAIN"]?.toDoubleOrNull()?.let { it / 256.0 + R128_TO_RG_OFFSET_DB }
        val r128Album = norm["R128_ALBUM_GAIN"]?.toDoubleOrNull()?.let { it / 256.0 + R128_TO_RG_OFFSET_DB }
        return ReplayGainTags(
            trackGainDb = parseDb(norm["REPLAYGAIN_TRACK_GAIN"]) ?: r128Track,
            trackPeak = parsePeak(norm["REPLAYGAIN_TRACK_PEAK"]),
            albumGainDb = parseDb(norm["REPLAYGAIN_ALBUM_GAIN"]) ?: r128Album,
            albumPeak = parsePeak(norm["REPLAYGAIN_ALBUM_PEAK"]),
        )
    }

    fun computeLinearGain(
        tags: ReplayGainTags,
        mode: ReplayGainMode,
        preampDb: Double = 0.0,
        fallbackGainDb: Double = 0.0,
        preventClipping: Boolean = true,
    ): Float {
        if (mode == ReplayGainMode.OFF) return 1.0f
        val gainDb = when (mode) {
            ReplayGainMode.ALBUM -> tags.albumGainDb ?: tags.trackGainDb ?: fallbackGainDb
            ReplayGainMode.TRACK -> tags.trackGainDb ?: tags.albumGainDb ?: fallbackGainDb
            ReplayGainMode.OFF -> 0.0
        }
        val peak = when (mode) {
            ReplayGainMode.ALBUM -> tags.albumPeak ?: tags.trackPeak
            ReplayGainMode.TRACK -> tags.trackPeak ?: tags.albumPeak
            ReplayGainMode.OFF -> null
        }
        var linear = 10.0.pow((gainDb + preampDb) / 20.0)
        if (preventClipping && peak != null && peak > 0.0 && linear * peak > 1.0) {
            linear = 1.0 / peak
        }
        return linear.coerceIn(0.1, 4.0).toFloat()
    }

    private fun parseDb(raw: String?): Double? =
        raw?.let { DB_REGEX.find(it)?.groupValues?.getOrNull(1)?.toDoubleOrNull() }

    private fun parsePeak(raw: String?): Double? =
        raw?.toDoubleOrNull()?.takeIf { it > 0.0 && it <= 16.0 }
}

/**
 * Smooth feed-forward RMS envelope adaptive dynamic range compressor (DRC)
 * normalizing loudness across heterogeneous sources (Jellyfin, InnerTube, Radio, Local).
 */
class AdaptiveDynamicRangeProcessor(
    sampleRateHz: Int = 48_000,
    private val targetRms: Float = 0.18f,
    private val maxBoost: Float = 2.2f,
    private val maxAttenuation: Float = 0.45f,
) {
    private var sampleRate = sampleRateHz.coerceAtLeast(8_000)
    private var rmsSq = targetRms * targetRms
    private var smoothedGain = 1.0f
    private val limiter = SoftKneeLimiter()

    fun setSampleRate(hz: Int) {
        sampleRate = hz.coerceAtLeast(8_000)
    }

    fun reset() {
        rmsSq = targetRms * targetRms
        smoothedGain = 1.0f
    }

    /** Processes interleaved stereo/multi-channel PCM samples in-place (`[-1f..1f]`). */
    fun processInPlace(samples: FloatArray, frameCount: Int, channels: Int, enabled: Boolean) {
        if (!enabled || channels <= 0 || frameCount <= 0) return
        val rmsCoeff = exp(-1.0f / (sampleRate * 0.25f))
        val attackCoeff = exp(-1.0f / (sampleRate * 0.015f))
        val releaseCoeff = exp(-1.0f / (sampleRate * 0.220f))

        for (frame in 0 until frameCount) {
            val base = frame * channels
            var energy = 0f
            for (ch in 0 until channels) {
                val s = samples[base + ch]
                energy += s * s
            }
            energy /= channels
            rmsSq = rmsCoeff * rmsSq + (1f - rmsCoeff) * energy
            val currentRms = sqrt(max(rmsSq, 1e-7f))
            val desiredGain = if (currentRms < 0.008f) {
                1.0f // Silence gate prevents boosting noise floor
            } else {
                val raw = targetRms / currentRms
                // Soft blend (65% compression strength) keeps dynamics natural
                (1.0f + (raw - 1.0f) * 0.65f).coerceIn(maxAttenuation, maxBoost)
            }
            val coeff = if (desiredGain < smoothedGain) attackCoeff else releaseCoeff
            smoothedGain = coeff * smoothedGain + (1f - coeff) * desiredGain
            var peak = 0f
            for (ch in 0 until channels) {
                val candidate = abs(samples[base + ch] * smoothedGain)
                if (candidate > peak) peak = candidate
            }
            val limGain = limiter.targetGainForPeak(peak)
            for (ch in 0 until channels) {
                samples[base + ch] = (samples[base + ch] * smoothedGain * limGain).coerceIn(-1.0f, 1.0f)
            }
        }
    }

    val currentGain: Float get() = smoothedGain
}
