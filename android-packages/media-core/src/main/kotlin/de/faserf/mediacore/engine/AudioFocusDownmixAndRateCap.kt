// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediacore.engine

import kotlin.math.min

enum class AudioFocusChangeKind {
    GAIN,
    LOSS_PERMANENT,
    LOSS_TRANSIENT,
    LOSS_TRANSIENT_CAN_DUCK,
}

enum class AudioFocusAction {
    NONE,
    PAUSE_AND_REMEMBER,
    DUCK,
    RESTORE_VOLUME,
    RESUME_PLAYBACK,
    STOP_PERMANENT,
}

/**
 * Pure state machine deciding whether to auto-resume playback after transient audio focus loss
 * (e.g. navigation prompt, notification chime, short call), respecting manual user pauses.
 */
class AudioFocusResumePolicy(
    private val maxTransientPauseMs: Long = 180_000L,
) {
    private var pausedByFocusLoss = false
    private var lostAtEpochMs = 0L
    private var ducked = false

    fun onUserPaused() {
        pausedByFocusLoss = false
        ducked = false
    }

    fun onFocusChange(
        kind: AudioFocusChangeKind,
        isCurrentlyPlaying: Boolean,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): AudioFocusAction = when (kind) {
        AudioFocusChangeKind.LOSS_PERMANENT -> {
            pausedByFocusLoss = false
            ducked = false
            AudioFocusAction.STOP_PERMANENT
        }
        AudioFocusChangeKind.LOSS_TRANSIENT -> {
            if (isCurrentlyPlaying) {
                pausedByFocusLoss = true
                lostAtEpochMs = nowEpochMs
                AudioFocusAction.PAUSE_AND_REMEMBER
            } else {
                AudioFocusAction.NONE
            }
        }
        AudioFocusChangeKind.LOSS_TRANSIENT_CAN_DUCK -> {
            ducked = true
            AudioFocusAction.DUCK
        }
        AudioFocusChangeKind.GAIN -> {
            val wasDucked = ducked
            val wasTransientPaused = pausedByFocusLoss
            ducked = false
            pausedByFocusLoss = false
            when {
                wasTransientPaused && (nowEpochMs - lostAtEpochMs) <= maxTransientPauseMs ->
                    AudioFocusAction.RESUME_PLAYBACK
                wasDucked -> AudioFocusAction.RESTORE_VOLUME
                else -> AudioFocusAction.NONE
            }
        }
    }
}

/** ITU-R BS.775 5.1 (6ch) and 7.1 (8ch) interleaved float PCM -> stereo downmix. */
object SurroundDownmixMath {
    private const val CENTER_SURROUND = 0.70710677f
    private const val PEAK_NORM = 0.70710677f

    fun downmixToStereo(input: FloatArray, frameCount: Int, channels: Int): FloatArray {
        if (frameCount <= 0 || channels <= 2) return input.copyOf((frameCount * channels).coerceAtLeast(0))
        val out = FloatArray(frameCount * 2)
        for (f in 0 until frameCount) {
            val base = f * channels
            val fl = input[base]
            val fr = input[base + 1]
            val fc = if (channels > 2) input[base + 2] else 0f
            // channel 3 is LFE (intentionally omitted to prevent clipping)
            val bl = if (channels > 4) input[base + 4] else 0f
            val br = if (channels > 5) input[base + 5] else 0f
            val sl = if (channels > 6) input[base + 6] else 0f
            val sr = if (channels > 7) input[base + 7] else 0f

            val l = (fl + CENTER_SURROUND * fc + CENTER_SURROUND * bl + CENTER_SURROUND * sl) * PEAK_NORM
            val r = (fr + CENTER_SURROUND * fc + CENTER_SURROUND * br + CENTER_SURROUND * sr) * PEAK_NORM
            out[f * 2] = l.coerceIn(-1.0f, 1.0f)
            out[f * 2 + 1] = r.coerceIn(-1.0f, 1.0f)
        }
        return out
    }
}

/** Policy & pure resampler for capping Hi-Res sample rates (e.g. 192 kHz -> 96 kHz / 48 kHz). */
object SampleRateCapPolicy {
    fun resolveTargetRate(sourceSampleRateHz: Int, capHz: Int): Int {
        if (sourceSampleRateHz <= 0) return capHz.coerceAtLeast(48_000)
        return if (capHz in 1 until sourceSampleRateHz) capHz else sourceSampleRateHz
    }

    /** Downsamples interleaved stereo PCM to [targetRateHz] via linear interpolation when capping is needed. */
    fun resampleStereoIfNeeded(
        samples: FloatArray,
        frameCount: Int,
        sourceRateHz: Int,
        capHz: Int,
    ): Pair<FloatArray, Int> {
        val targetRate = resolveTargetRate(sourceRateHz, capHz)
        if (frameCount <= 1 || targetRate >= sourceRateHz) {
            return samples to sourceRateHz
        }
        val ratio = sourceRateHz.toDouble() / targetRate.toDouble()
        val outFrames = (frameCount / ratio).toInt().coerceAtLeast(1)
        val out = FloatArray(outFrames * 2)
        for (i in 0 until outFrames) {
            val srcPos = i * ratio
            val i0 = srcPos.toInt().coerceIn(0, frameCount - 1)
            val i1 = min(i0 + 1, frameCount - 1)
            val frac = (srcPos - i0).toFloat()
            out[i * 2] = samples[i0 * 2] + (samples[i1 * 2] - samples[i0 * 2]) * frac
            out[i * 2 + 1] = samples[i0 * 2 + 1] + (samples[i1 * 2 + 1] - samples[i0 * 2 + 1]) * frac
        }
        return out to targetRate
    }
}
