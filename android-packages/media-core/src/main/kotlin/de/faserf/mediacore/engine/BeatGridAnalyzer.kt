// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediacore.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Estimated beat grid derived from spectral-flux onset envelope and autocorrelation. */
data class BeatGridEstimate(
    val bpm: Float,
    val confidence: Float,
    val downbeatOffsetMs: Long,
    val beatIntervalMs: Long,
    val beatPositionsMs: List<Long>,
)

/** Clean-room spectral quality snapshot computed from a 2048-point radix-2 FFT. */
data class FftSpectralSnapshot(
    val cutoffHz: Int,
    val peakDb: Float,
    val highBandEnergyRatio: Float,
    val isLikelyTranscode: Boolean,
)

/**
 * Clean-room spectral-flux onset envelope + autocorrelation BPM & downbeat phase detector,
 * plus 2048-point FFT magnitude/cutoff analysis.
 */
object BeatGridAnalyzer {
    private const val MIN_BPM = 65f
    private const val MAX_BPM = 185f

    /** In-place radix-2 Cooley-Tukey FFT. Array lengths must be equal powers of two. */
    fun fftRadix2(real: DoubleArray, imag: DoubleArray) {
        val n = real.size
        require(n > 0 && (n and (n - 1)) == 0 && imag.size == n) { "FFT size must be power of two" }

        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }

        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            val wLenR = cos(angle)
            val wLenI = sin(angle)
            var i = 0
            while (i < n) {
                var wR = 1.0
                var wI = 0.0
                val half = len shr 1
                for (k in 0 until half) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val vR = real[i + k + half] * wR - imag[i + k + half] * wI
                    val vI = real[i + k + half] * wI + imag[i + k + half] * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[i + k + half] = uR - vR
                    imag[i + k + half] = uI - vI
                    val nextWR = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextWR
                }
                i += len
            }
            len = len shl 1
        }
    }

    /** Compute Hann-windowed magnitude spectrum (size = fftSize / 2). */
    fun magnitudeSpectrum(monoSamples: FloatArray, fftSize: Int = 2048): FloatArray {
        val real = DoubleArray(fftSize)
        val imag = DoubleArray(fftSize)
        val copyLen = min(monoSamples.size, fftSize)
        for (i in 0 until copyLen) {
            val window = 0.5 * (1.0 - cos(2.0 * PI * i / max(1, fftSize - 1)))
            real[i] = monoSamples[i] * window
        }
        fftRadix2(real, imag)
        val bins = fftSize / 2
        val mags = FloatArray(bins)
        val norm = 2.0 / fftSize
        for (i in 0 until bins) {
            mags[i] = (sqrt(real[i] * real[i] + imag[i] * imag[i]) * norm).toFloat()
        }
        return mags
    }

    /** Inspect a PCM buffer with a 2048-FFT to detect spectral cutoff / lossy transcode shelves. */
    fun inspectSpectrum(monoSamples: FloatArray, sampleRateHz: Int, fftSize: Int = 2048): FftSpectralSnapshot {
        val mags = magnitudeSpectrum(monoSamples, fftSize)
        var maxMag = 1e-6f
        for (m in mags) if (m > maxMag) maxMag = m
        val peakDb = (20.0 * ln(maxMag.toDouble()) / ln(10.0)).toFloat()

        val nyquist = sampleRateHz * 0.5f
        val binHz = nyquist / mags.size
        val threshold = maxMag * 0.01f // -40 dB relative to peak
        var cutoffBin = 0
        var totalEnergy = 1e-9
        var highEnergy = 0.0
        val highStartBin = (14_000f / binHz).toInt().coerceIn(0, mags.size - 1)

        for (i in 1 until mags.size) {
            val e = mags[i].toDouble() * mags[i].toDouble()
            totalEnergy += e
            if (i >= highStartBin) highEnergy += e
            if (mags[i] >= threshold) cutoffBin = i
        }
        val cutoffHz = (cutoffBin * binHz).roundToInt()
        val highRatio = (highEnergy / totalEnergy).toFloat().coerceIn(0f, 1f)
        val isTranscode = sampleRateHz >= 44_100 && cutoffHz < 16_500 && maxMag > 0.01f
        return FftSpectralSnapshot(
            cutoffHz = cutoffHz,
            peakDb = peakDb,
            highBandEnergyRatio = highRatio,
            isLikelyTranscode = isTranscode,
        )
    }

    /** Compute half-wave rectified spectral-flux onset envelope over mono PCM audio. */
    fun computeOnsetEnvelope(
        monoSamples: FloatArray,
        fftSize: Int = 1024,
        hopSize: Int = 512,
    ): FloatArray {
        if (monoSamples.size < fftSize) return FloatArray(0)
        val frames = 1 + (monoSamples.size - fftSize) / hopSize
        val envelope = FloatArray(frames)
        val bins = fftSize / 2
        val prev = FloatArray(bins)
        val frameBuf = FloatArray(fftSize)

        for (f in 0 until frames) {
            val offset = f * hopSize
            for (i in 0 until fftSize) frameBuf[i] = monoSamples[offset + i]
            val mags = magnitudeSpectrum(frameBuf, fftSize)
            var flux = 0f
            for (b in 1 until bins) {
                val logMag = ln(1f + mags[b] * 100f)
                val diff = logMag - prev[b]
                if (diff > 0f) flux += diff
                prev[b] = logMag
            }
            envelope[f] = flux
        }
        // Zero-mean normalize non-negative flux above local baseline
        var mean = 0f
        for (v in envelope) mean += v
        mean /= max(1, envelope.size)
        for (i in envelope.indices) envelope[i] = max(0f, envelope[i] - mean)
        return envelope
    }

    /** Estimate BPM, confidence (0..1), and downbeat phase offset from mono PCM audio. */
    fun analyzeBeatGrid(
        monoSamples: FloatArray,
        sampleRateHz: Int,
        fftSize: Int = 1024,
        hopSize: Int = 512,
    ): BeatGridEstimate {
        val onset = computeOnsetEnvelope(monoSamples, fftSize, hopSize)
        if (onset.size < 16) {
            return BeatGridEstimate(120f, 0f, 0L, 500L, emptyList())
        }
        val envRateHz = sampleRateHz.toFloat() / hopSize.toFloat()
        val minLag = max(1, (envRateHz * 60f / MAX_BPM).toInt())
        val maxLag = min(onset.size / 2, (envRateHz * 60f / MIN_BPM).toInt())
        if (maxLag <= minLag) {
            return BeatGridEstimate(120f, 0f, 0L, 500L, emptyList())
        }

        var energy = 1e-6f
        for (v in onset) energy += v * v

        var bestLag = minLag
        var bestScore = -1f
        val scores = FloatArray(maxLag - minLag + 1)
        for (lag in minLag..maxLag) {
            var sum = 0f
            val limit = onset.size - lag
            for (i in 0 until limit) sum += onset[i] * onset[i + lag]
            val norm = sum / energy
            scores[lag - minLag] = norm
            if (norm > bestScore) {
                bestScore = norm
                bestLag = lag
            }
        }

        // Parabolic interpolation around peak lag for sub-frame BPM precision
        val idx = bestLag - minLag
        var refinedLag = bestLag.toFloat()
        if (idx > 0 && idx < scores.lastIndex) {
            val s0 = scores[idx - 1]
            val s1 = scores[idx]
            val s2 = scores[idx + 1]
            val denom = s0 - 2f * s1 + s2
            if (kotlin.math.abs(denom) > 1e-6f) {
                refinedLag += 0.5f * (s0 - s2) / denom
            }
        }

        val bpm = (60f * envRateHz / max(1f, refinedLag)).coerceIn(MIN_BPM, MAX_BPM)
        val beatIntervalMs = max(1L, (60_000f / bpm).roundToInt().toLong())

        // Downbeat phase alignment: pick offset maximizing onset energy along beat comb
        var bestPhase = 0
        var bestPhaseEnergy = -1f
        val maxPhase = min(onset.size - 1, bestLag)
        for (phase in 0 until max(1, maxPhase)) {
            var sum = 0f
            var p = phase
            while (p < onset.size) {
                sum += onset[p]
                p += bestLag
            }
            if (sum > bestPhaseEnergy) {
                bestPhaseEnergy = sum
                bestPhase = phase
            }
        }

        val downbeatOffsetMs = ((bestPhase * 1000f) / envRateHz).roundToInt().toLong()
        val durationMs = ((monoSamples.size * 1000L) / max(1, sampleRateHz))
        val beats = mutableListOf<Long>()
        var t = downbeatOffsetMs
        while (t < durationMs) {
            beats += t
            t += beatIntervalMs
        }
        val confidence = (bestScore * 2.2f).coerceIn(0f, 1f)
        return BeatGridEstimate(
            bpm = bpm,
            confidence = confidence,
            downbeatOffsetMs = downbeatOffsetMs,
            beatIntervalMs = beatIntervalMs,
            beatPositionsMs = beats,
        )
    }
}
