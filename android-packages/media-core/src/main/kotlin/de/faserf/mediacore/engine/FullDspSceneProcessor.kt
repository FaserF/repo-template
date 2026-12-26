// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediacore.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Target integrated loudness profiles for sliding K-weighted normalization. */
enum class LufsTarget(val targetDb: Float) {
    OFF(0f),
    QUIET(-18f),
    NORMAL(-14f),
    LOUD(-11f),
}

/**
 * Real-time interleaved stereo PCM processor executing every parameter of [DspScenePreset]:
 * - Stereo Schroeder/Freeverb reverb (pre-delay, 4 damped comb filters, 2 allpass diffusers per channel)
 * - Feed-forward RMS compressor (threshold, ratio, attack, release, makeup gain)
 * - Mid-Side stereo width & real-time Karaoke vocal suppression
 * - Bauer headphone crossfeed (first-order low-pass opposite-ear bleed)
 * - 8D LFO auto-pan, L/R balance, and mono fold
 * - Sliding ITU-R BS.1770 K-weighted LUFS normalization (-18/-14/-11 LUFS) + [SoftKneeLimiter]
 */
class FullDspSceneProcessor(
    sampleRateHz: Int = 48_000,
) {
    private var sampleRate = sampleRateHz.coerceAtLeast(8_000)
    private var preset: DspScenePreset = DspScenePresets.byId("flat") ?: DspScenePresets.ALL.first()
    private var vocalSuppressAmount: Float = 0f
    private var lufsTarget: LufsTarget = LufsTarget.OFF

    // Reverb state (Freeverb tuning scaled to sample rate)
    private lateinit var preDelayL: FloatArray
    private lateinit var preDelayR: FloatArray
    private var preDelayCursor = 0
    private lateinit var combsL: Array<DampedComb>
    private lateinit var combsR: Array<DampedComb>
    private lateinit var allpassL: Array<AllpassFilter>
    private lateinit var allpassR: Array<AllpassFilter>

    // Compressor state
    private var compRmsSq = 0.0
    private var compGainDb = 0f

    // Crossfeed state (first-order LPF ~700 Hz)
    private var crossLpL = 0f
    private var crossLpR = 0f
    private var crossAlpha = 0.08f

    // 8D LFO phase
    private var lfoPhase = 0.0

    // K-weighted LUFS sliding estimator (~3s momentary/short-term ring)
    private var kHighL = BiquadState()
    private var kHighR = BiquadState()
    private var kShelfL = BiquadState()
    private var kShelfR = BiquadState()
    private lateinit var kShelfCoeffs: BiquadCoefficients
    private lateinit var kHighCoeffs: BiquadCoefficients
    private var lufsEnergyMs = 0.0
    private var lufsGain = 1.0f
    private var lufsWindowAlpha = 0.9999f

    private var limiter = SoftKneeLimiter(sampleRate)

    var lastMeasuredLufs: Float = -70f
        private set

    init {
        configureSampleRate(sampleRate)
    }

    fun configureSampleRate(rateHz: Int) {
        sampleRate = rateHz.coerceAtLeast(8_000)
        val scale = sampleRate / 44_100.0
        val maxPreDelay = max(1, (sampleRate * 0.08f).toInt())
        preDelayL = FloatArray(maxPreDelay)
        preDelayR = FloatArray(maxPreDelay)
        preDelayCursor = 0

        val combTunings = intArrayOf(1116, 1188, 1277, 1356)
        val stereoSpread = 23
        combsL = Array(combTunings.size) { i -> DampedComb(max(8, (combTunings[i] * scale).toInt())) }
        combsR = Array(combTunings.size) { i -> DampedComb(max(8, ((combTunings[i] + stereoSpread) * scale).toInt())) }

        val apTunings = intArrayOf(556, 441)
        allpassL = Array(apTunings.size) { i -> AllpassFilter(max(8, (apTunings[i] * scale).toInt())) }
        allpassR = Array(apTunings.size) { i -> AllpassFilter(max(8, ((apTunings[i] + stereoSpread) * scale).toInt())) }

        val fcCross = 700.0
        crossAlpha = (1.0 - exp(-2.0 * PI * fcCross / sampleRate)).toFloat().coerceIn(0.01f, 0.99f)

        kShelfCoeffs = BiquadFilterMath.design(
            EqBand(freqHz = 1681.97, gainDb = 4.0, q = 0.707, kind = FilterKind.HIGH_SHELF),
            sampleRate.toDouble(),
        )
        kHighCoeffs = BiquadFilterMath.design(
            EqBand(freqHz = 38.13, gainDb = 0.0, q = 0.5, kind = FilterKind.HIGH_PASS),
            sampleRate.toDouble(),
        )
        lufsWindowAlpha = exp(-1.0 / max(1.0, sampleRate * 1.5)).toFloat()
        limiter = SoftKneeLimiter(sampleRate)
        reset()
    }

    fun setPreset(newPreset: DspScenePreset) {
        preset = newPreset
    }

    fun setVocalSuppress(amount01: Float) {
        vocalSuppressAmount = amount01.coerceIn(0f, 1f)
    }

    fun setLufsTarget(target: LufsTarget) {
        lufsTarget = target
    }

    fun reset() {
        preDelayL.fill(0f)
        preDelayR.fill(0f)
        preDelayCursor = 0
        combsL.forEach(DampedComb::reset)
        combsR.forEach(DampedComb::reset)
        allpassL.forEach(AllpassFilter::reset)
        allpassR.forEach(AllpassFilter::reset)
        compRmsSq = 0.0
        compGainDb = 0f
        crossLpL = 0f
        crossLpR = 0f
        lfoPhase = 0.0
        kHighL.reset()
        kHighR.reset()
        kShelfL.reset()
        kShelfR.reset()
        lufsEnergyMs = 0.0
        lufsGain = 1.0f
        lastMeasuredLufs = -70f
        limiter.reset()
    }

    /** Process interleaved stereo float PCM samples in-place. */
    fun processInterleavedStereo(samples: FloatArray) {
        val rev = preset.reverb
        val comp = preset.compressor
        val sp = preset.spatial

        val revWet = if (rev.enabled) rev.wetMix.coerceIn(0f, 1f) else 0f
        val revFeedback = (1.0 - 0.14 / max(0.25, rev.decaySec.toDouble())).toFloat().coerceIn(0.45f, 0.96f)
        val revDamp = rev.damping.coerceIn(0.05f, 0.95f)
        val preDelaySamples = (sampleRate * (rev.preDelayMs.coerceIn(0f, 75f) / 1000f)).toInt()
            .coerceIn(0, preDelayL.size - 1)

        val compAttack = exp(-1.0 / max(1.0, sampleRate * (comp.attackMs.coerceIn(0.5f, 200f) / 1000.0))).toFloat()
        val compRelease = exp(-1.0 / max(1.0, sampleRate * (comp.releaseMs.coerceIn(5f, 1000f) / 1000.0))).toFloat()
        val compRatio = comp.ratio.coerceIn(1f, 20f)
        val compMakeup = 10.0.pow((comp.makeupGainDb.coerceIn(-12f, 24f) / 20.0)).toFloat()
        val lfoInc = (2.0 * PI * sp.eightDRateHz.coerceIn(0.02f, 2.0f)) / sampleRate

        val bal = sp.balance.coerceIn(-1f, 1f)
        val balL = if (bal > 0f) 1f - bal else 1f
        val balR = if (bal < 0f) 1f + bal else 1f
        val width = sp.stereoWidth.coerceIn(0f, 2.5f)
        val crossfeed = sp.crossfeedAmount.coerceIn(0f, 0.8f)

        var i = 0
        while (i + 1 < samples.size) {
            var l = samples[i]
            var r = samples[i + 1]

            // 1. Mid-Side stereo width + Karaoke vocal suppression
            val mid = 0.5f * (l + r)
            val side = 0.5f * (l - r)
            if (sp.monoFold) {
                l = mid
                r = mid
            } else {
                val suppressedMid = mid * (1f - vocalSuppressAmount * 0.92f)
                val scaledSide = side * width
                l = suppressedMid + scaledSide
                r = suppressedMid - scaledSide
            }

            // 2. Bauer headphone crossfeed
            if (crossfeed > 0.001f) {
                crossLpL += crossAlpha * (l - crossLpL)
                crossLpR += crossAlpha * (r - crossLpR)
                val outL = l * (1f - crossfeed * 0.35f) + crossLpR * crossfeed
                val outR = r * (1f - crossfeed * 0.35f) + crossLpL * crossfeed
                l = outL
                r = outR
            }

            // 3. Stereo Schroeder / Freeverb reverb
            if (revWet > 0.001f) {
                val readIdx = (preDelayCursor - preDelaySamples + preDelayL.size) % preDelayL.size
                val pdL = preDelayL[readIdx]
                val pdR = preDelayR[readIdx]
                preDelayL[preDelayCursor] = l
                preDelayR[preDelayCursor] = r
                preDelayCursor = (preDelayCursor + 1) % preDelayL.size

                var wetL = 0f
                var wetR = 0f
                for (c in combsL.indices) {
                    wetL += combsL[c].process(pdL, revFeedback, revDamp)
                    wetR += combsR[c].process(pdR, revFeedback, revDamp)
                }
                wetL *= 0.25f
                wetR *= 0.25f
                for (a in allpassL.indices) {
                    wetL = allpassL[a].process(wetL)
                    wetR = allpassR[a].process(wetR)
                }
                val dry = 1f - revWet * 0.5f
                l = l * dry + wetL * revWet
                r = r * dry + wetR * revWet
            }

            // 4. Feed-forward RMS compressor
            if (comp.enabled && compRatio > 1.01f) {
                val monoEnergy = 0.5 * (l * l + r * r)
                compRmsSq = 0.995 * compRmsSq + 0.005 * monoEnergy
                val rms = sqrt(max(1e-10, compRmsSq)).toFloat()
                val levelDb = 20f * log10(rms)
                val overDb = levelDb - comp.thresholdDb
                val targetGainDb = if (overDb > 0f) -overDb * (1f - 1f / compRatio) else 0f
                compGainDb = if (targetGainDb < compGainDb) {
                    compAttack * compGainDb + (1f - compAttack) * targetGainDb
                } else {
                    compRelease * compGainDb + (1f - compRelease) * targetGainDb
                }
                val mult = 10.0.pow((compGainDb / 20.0)).toFloat() * compMakeup
                l *= mult
                r *= mult
            }

            // 5. 8D LFO auto-pan + L/R balance
            if (sp.eightDEnabled) {
                val pan = sin(lfoPhase).toFloat() // -1..+1
                lfoPhase += lfoInc
                if (lfoPhase > 2.0 * PI) lfoPhase -= 2.0 * PI
                val angle = (pan + 1f) * 0.25f * PI.toFloat()
                l *= cos(angle) * 1.15f
                r *= sin(angle) * 1.15f
            }
            l *= balL
            r *= balR

            // 6. K-weighted sliding LUFS normalization
            val kl = kHighL.process(kShelfL.process(l.toDouble(), kShelfCoeffs), kHighCoeffs)
            val kr = kHighR.process(kShelfR.process(r.toDouble(), kShelfCoeffs), kHighCoeffs)
            lufsEnergyMs = lufsWindowAlpha * lufsEnergyMs + (1.0 - lufsWindowAlpha) * (kl * kl + kr * kr)
            if (lufsTarget != LufsTarget.OFF) {
                val measured = (-0.691 + 10.0 * log10(max(1e-10, lufsEnergyMs))).toFloat()
                lastMeasuredLufs = measured
                val desiredDb = (lufsTarget.targetDb - measured).coerceIn(-12f, 9f)
                val desiredGain = if (measured > -55f) 10.0.pow((desiredDb / 20.0)).toFloat() else 1.0f
                lufsGain = 0.999f * lufsGain + 0.001f * desiredGain
                l *= lufsGain
                r *= lufsGain
            }

            samples[i] = l
            samples[i + 1] = r
            i += 2
        }

        // 7. Look-ahead soft-knee stereo limiter to prevent clipping
        limiter.processInterleavedStereo(samples)
    }

    private class DampedComb(size: Int) {
        private val buffer = FloatArray(size)
        private var index = 0
        private var filterStore = 0f

        fun process(input: Float, feedback: Float, damp: Float): Float {
            val output = buffer[index]
            filterStore = output * (1f - damp) + filterStore * damp
            buffer[index] = input + filterStore * feedback
            index = (index + 1) % buffer.size
            return output
        }

        fun reset() {
            buffer.fill(0f)
            index = 0
            filterStore = 0f
        }
    }

    private class AllpassFilter(size: Int) {
        private val buffer = FloatArray(size)
        private var index = 0

        fun process(input: Float): Float {
            val bufOut = buffer[index]
            val output = -input + bufOut
            buffer[index] = input + bufOut * 0.5f
            index = (index + 1) % buffer.size
            return output
        }

        fun reset() {
            buffer.fill(0f)
            index = 0
        }
    }

    private class BiquadState {
        private var z1 = 0.0
        private var z2 = 0.0

        fun process(x: Double, c: BiquadCoefficients): Double {
            val y = c.b0 * x + z1
            z1 = c.b1 * x - c.a1 * y + z2
            z2 = c.b2 * x - c.a2 * y
            return y
        }

        fun reset() {
            z1 = 0.0
            z2 = 0.0
        }
    }
}
