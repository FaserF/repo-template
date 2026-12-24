// SPDX-License-Identifier: MIT
package de.faserf.mediacore.engine

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/**
 * Look-ahead soft-knee stereo limiter for protecting final audio output against clipping
 * after 10-band EQ or loudness normalization boosts.
 */
class SoftKneeLimiter(
    sampleRateHz: Int = 48_000,
    val thresholdDb: Float = -1.0f,
    val kneeDb: Float = 3.0f,
    attackMs: Float = 5.0f,
    releaseMs: Float = 50.0f,
    lookAheadMs: Float = 3.0f,
) {
    private val lookAheadFrames = max(1, (sampleRateHz * (lookAheadMs / 1000f)).toInt())
    private val attackCoeff = exp(-1.0 / max(1.0, sampleRateHz * (attackMs / 1000.0))).toFloat()
    private val releaseCoeff = exp(-1.0 / max(1.0, sampleRateHz * (releaseMs / 1000.0))).toFloat()
    private val delayL = FloatArray(lookAheadFrames)
    private val delayR = FloatArray(lookAheadFrames)
    private var cursor = 0
    private var envelope = 1.0f

    fun reset() {
        delayL.fill(0f)
        delayR.fill(0f)
        cursor = 0
        envelope = 1.0f
    }

    /** Compute target gain multiplier for a given linear peak using a soft-knee curve. */
    fun targetGainForPeak(peak: Float): Float {
        if (peak <= 1e-6f) return 1.0f
        val levelDb = 20f * log10(peak)
        val halfKnee = kneeDb * 0.5f
        val outputDb = when {
            levelDb <= thresholdDb - halfKnee -> levelDb
            levelDb >= thresholdDb + halfKnee -> thresholdDb
            else -> {
                val x = levelDb - thresholdDb + halfKnee
                levelDb - (x * x) / (2f * max(0.01f, kneeDb))
            }
        }
        val gainDb = outputDb - levelDb
        return 10.0.pow((gainDb / 20f).toDouble()).toFloat().coerceIn(0.0f, 1.0f)
    }

    /** Process interleaved stereo samples in-place. */
    fun processInterleavedStereo(samples: FloatArray) {
        var i = 0
        while (i + 1 < samples.size) {
            val inL = samples[i]
            val inR = samples[i + 1]
            val peak = max(abs(inL), abs(inR))
            val desiredGain = targetGainForPeak(peak)
            envelope = if (desiredGain < envelope) {
                attackCoeff * envelope + (1f - attackCoeff) * desiredGain
            } else {
                releaseCoeff * envelope + (1f - releaseCoeff) * desiredGain
            }

            val outL = delayL[cursor] * envelope
            val outR = delayR[cursor] * envelope
            delayL[cursor] = inL
            delayR[cursor] = inR
            cursor = (cursor + 1) % lookAheadFrames

            samples[i] = outL.coerceIn(-1.0f, 1.0f)
            samples[i + 1] = outR.coerceIn(-1.0f, 1.0f)
            i += 2
        }
    }
}
