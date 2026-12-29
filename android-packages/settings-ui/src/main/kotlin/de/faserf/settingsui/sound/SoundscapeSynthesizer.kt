// SPDX-License-Identifier: MIT
package de.faserf.settingsui.sound

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * Pure-JVM deterministic 48 kHz 16-bit mono PCM + WAV synthesizer for calming launcher cues.
 * Zero binary assets, zero clipping, strictly <= 180ms per cue.
 */
object SoundscapeSynthesizer {
    const val SAMPLE_RATE_HZ = 48_000
    const val MAX_DURATION_MS = 180
    const val VELVET_AIR_MAX_MOVE_MS = 35
    const val WAV_HEADER_BYTES = 44
    private const val MAX_PEAK = 0.80

    private val PENTATONIC_HZ = doubleArrayOf(523.25, 587.33, 659.25, 783.99, 880.00)
    private const val TWO_PI = 2.0 * PI

    fun synthesizePcm(
        profile: SoundscapeProfile,
        cue: SoundCue,
        stepIndex: Int = 0,
    ): ShortArray {
        val raw = when (profile) {
            SoundscapeProfile.WARM_FELT_MARIMBA -> synthesizeMarimba(cue)
            SoundscapeProfile.PENTATONIC_RAINDROP_GLASS -> synthesizeRaindrop(cue, stepIndex)
            SoundscapeProfile.VELVET_AIR_ZEN_CHIME -> synthesizeVelvetAir(cue)
        }
        return normalizeToPcm16(raw)
    }

    fun synthesizeWav(
        profile: SoundscapeProfile,
        cue: SoundCue,
        stepIndex: Int = 0,
    ): ByteArray = encodeWavPcm16Mono(synthesizePcm(profile, cue, stepIndex), SAMPLE_RATE_HZ)

    fun durationMsFor(samples: ShortArray): Double =
        (samples.size.toDouble() / SAMPLE_RATE_HZ.toDouble()) * 1000.0

    fun encodeWavPcm16Mono(samples: ShortArray, sampleRateHz: Int = SAMPLE_RATE_HZ): ByteArray {
        val dataBytes = samples.size * 2
        val buf = ByteBuffer.allocate(WAV_HEADER_BYTES + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('R'.code.toByte()).put('I'.code.toByte()).put('F'.code.toByte()).put('F'.code.toByte())
        buf.putInt(36 + dataBytes)
        buf.put('W'.code.toByte()).put('A'.code.toByte()).put('V'.code.toByte()).put('E'.code.toByte())
        buf.put('f'.code.toByte()).put('m'.code.toByte()).put('t'.code.toByte()).put(' '.code.toByte())
        buf.putInt(16) // PCM chunk size
        buf.putShort(1) // PCM format
        buf.putShort(1) // mono
        buf.putInt(sampleRateHz)
        buf.putInt(sampleRateHz * 2) // byte rate
        buf.putShort(2) // block align
        buf.putShort(16) // bits per sample
        buf.put('d'.code.toByte()).put('a'.code.toByte()).put('t'.code.toByte()).put('a'.code.toByte())
        buf.putInt(dataBytes)
        for (sample in samples) {
            buf.putShort(sample)
        }
        return buf.array()
    }

    private fun sampleCount(durationMs: Int): Int {
        val clamped = durationMs.coerceIn(1, MAX_DURATION_MS)
        return (SAMPLE_RATE_HZ * clamped) / 1000
    }

    private fun raisedCosineAttack(t: Double, attackSec: Double): Double =
        if (t < attackSec) 0.5 * (1.0 - cos(PI * (t / attackSec))) else 1.0

    private fun tailFade(idx: Int, total: Int, fadeSamples: Int = 240): Double {
        val remaining = total - idx
        if (remaining >= fadeSamples) return 1.0
        val u = remaining.toDouble() / fadeSamples.toDouble()
        return 0.5 * (1.0 - cos(PI * u.coerceIn(0.0, 1.0)))
    }

    private fun applyOnePoleLowPass(samples: DoubleArray, alpha: Double): DoubleArray {
        var y = 0.0
        for (i in samples.indices) {
            y += alpha * (samples[i] - y)
            samples[i] = y
        }
        return samples
    }

    private fun synthesizeMarimba(cue: SoundCue): DoubleArray {
        val (freqHz, durationMs, decayRate, attackMs) = when (cue) {
            SoundCue.NAV_MOVE -> MarimbaParams(293.66, 95, 34.0, 9.0)       // D4
            SoundCue.CONFIRM_OPEN -> MarimbaParams(369.99, 145, 22.0, 11.0)  // F#4
            SoundCue.BACK_DISMISS -> MarimbaParams(220.00, 105, 30.0, 10.0)  // A3
            SoundCue.TOGGLE_CHIME -> MarimbaParams(440.00, 125, 26.0, 9.5)   // A4
            SoundCue.REJECT_THUD -> return synthesizeRejectThud(145.0)
            SoundCue.EDGE_BUMP -> MarimbaParams(174.61, 48, 62.0, 5.0)       // Soft muted F3 bump
        }
        val n = sampleCount(durationMs)
        val out = DoubleArray(n)
        val attackSec = attackMs / 1000.0
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE_HZ
            val env = raisedCosineAttack(t, attackSec) * exp(-decayRate * t) * tailFade(i, n)
            val fundamental = sin(TWO_PI * freqHz * t)
            val octave = 0.22 * sin(TWO_PI * (freqHz * 2.0) * t) * exp(-18.0 * t)
            val woody = 0.06 * sin(TWO_PI * (freqHz * 3.98) * t) * exp(-48.0 * t)
            out[i] = env * (fundamental + octave + woody)
        }
        return applyOnePoleLowPass(out, alpha = 0.24)
    }

    private fun synthesizeRaindrop(cue: SoundCue, stepIndex: Int): DoubleArray {
        val noteIdx = abs(stepIndex) % PENTATONIC_HZ.size
        val baseHz = PENTATONIC_HZ[noteIdx]
        if (cue == SoundCue.REJECT_THUD) return synthesizeRejectThud(165.0)
        val durationMs = when (cue) {
            SoundCue.NAV_MOVE -> 105
            SoundCue.CONFIRM_OPEN -> 155
            SoundCue.BACK_DISMISS -> 100
            SoundCue.TOGGLE_CHIME -> 130
            SoundCue.EDGE_BUMP -> 48
            SoundCue.REJECT_THUD -> error("handled above")
        }
        val n = sampleCount(durationMs)
        val out = DoubleArray(n)
        var phase = 0.0
        var phase2 = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE_HZ
            val glide = when (cue) {
                SoundCue.NAV_MOVE -> 0.94 + 0.06 * (1.0 - exp(-95.0 * t))
                SoundCue.BACK_DISMISS -> 1.05 - 0.11 * (1.0 - exp(-45.0 * t))
                else -> 0.97 + 0.03 * (1.0 - exp(-70.0 * t))
            }
            val instFreq = when (cue) {
                SoundCue.CONFIRM_OPEN -> 783.99 * glide // G5
                SoundCue.BACK_DISMISS -> 587.33 * glide // D5
                SoundCue.TOGGLE_CHIME -> 880.00 * glide // A5
                SoundCue.EDGE_BUMP -> 261.63 * glide    // C4 soft glass tap
                SoundCue.NAV_MOVE -> baseHz * glide
                SoundCue.REJECT_THUD -> error("handled above")
            }
            phase += TWO_PI * instFreq / SAMPLE_RATE_HZ
            val env = raisedCosineAttack(t, 0.006) * exp(-28.0 * t) * tailFade(i, n)
            var s = sin(phase) + 0.18 * sin(phase * 2.0) * exp(-36.0 * t)
            if (cue == SoundCue.CONFIRM_OPEN) {
                phase2 += TWO_PI * 659.25 / SAMPLE_RATE_HZ // E5 delicate bloom
                s += 0.42 * sin(phase2) * raisedCosineAttack(t, 0.018) * exp(-20.0 * t)
            }
            out[i] = env * s
        }
        return applyOnePoleLowPass(out, alpha = 0.36)
    }

    private fun synthesizeVelvetAir(cue: SoundCue): DoubleArray {
        if (cue == SoundCue.NAV_MOVE) {
            val n = sampleCount(32) // strictly <= 35ms ultra-soft filtered air puff
            val out = DoubleArray(n)
            var state = 0x5A17_9C3Du
            for (i in 0 until n) {
                state = state * 1664525u + 1013904223u
                val white = ((state shr 8).toInt() / 8_388_608.0) - 1.0
                val u = i.toDouble() / (n - 1).coerceAtLeast(1)
                val env = sin(PI * u) * sin(PI * u)
                out[i] = white * env
            }
            return applyOnePoleLowPass(applyOnePoleLowPass(out, alpha = 0.14), alpha = 0.18)
        }
        if (cue == SoundCue.REJECT_THUD) return synthesizeRejectThud(130.0)
        val (freqHz, durationMs, decay) = when (cue) {
            SoundCue.CONFIRM_OPEN -> Triple(396.0, 165, 16.0)
            SoundCue.BACK_DISMISS -> Triple(264.0, 85, 32.0)
            SoundCue.TOGGLE_CHIME -> Triple(528.0, 140, 20.0)
            SoundCue.EDGE_BUMP -> Triple(196.0, 44, 68.0)
            SoundCue.NAV_MOVE, SoundCue.REJECT_THUD -> error("handled above")
        }
        val n = sampleCount(durationMs)
        val out = DoubleArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE_HZ
            val env = raisedCosineAttack(t, 0.014) * exp(-decay * t) * tailFade(i, n, fadeSamples = 320)
            val bell = sin(TWO_PI * freqHz * t) +
                0.20 * sin(TWO_PI * freqHz * 2.0 * t) * exp(-24.0 * t) +
                0.05 * sin(TWO_PI * freqHz * 3.0 * t) * exp(-38.0 * t)
            out[i] = env * bell
        }
        return applyOnePoleLowPass(out, alpha = 0.28)
    }

    private fun synthesizeRejectThud(baseHz: Double): DoubleArray {
        val n = sampleCount(120)
        val out = DoubleArray(n)
        val secondStart = sampleCount(52)
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE_HZ
            val env1 = raisedCosineAttack(t, 0.004) * exp(-55.0 * t)
            var s = 0.72 * env1 * (sin(TWO_PI * baseHz * t) + 0.25 * sin(TWO_PI * (baseHz * 0.72) * t))
            if (i >= secondStart) {
                val t2 = (i - secondStart).toDouble() / SAMPLE_RATE_HZ
                val env2 = raisedCosineAttack(t2, 0.004) * exp(-48.0 * t2)
                s += 0.90 * env2 * (sin(TWO_PI * (baseHz * 0.84) * t2) + 0.22 * sin(TWO_PI * (baseHz * 0.56) * t2))
            }
            out[i] = s * tailFade(i, n, fadeSamples = 200)
        }
        return applyOnePoleLowPass(out, alpha = 0.20)
    }

    private fun normalizeToPcm16(samples: DoubleArray): ShortArray {
        var peak = 0.0
        for (s in samples) peak = max(peak, abs(s))
        val scale = if (peak > 1e-9) (MAX_PEAK * Short.MAX_VALUE) / peak else 0.0
        return ShortArray(samples.size) { i ->
            (samples[i] * scale).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private data class MarimbaParams(
        val freqHz: Double,
        val durationMs: Int,
        val decayRate: Double,
        val attackMs: Double,
    )
}
