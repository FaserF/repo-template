package de.faserf.mediacore.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class BiquadCoefficients(
    val b0: Double,
    val b1: Double,
    val b2: Double,
    val a1: Double,
    val a2: Double,
) {
    companion object {
        val Identity = BiquadCoefficients(1.0, 0.0, 0.0, 0.0, 0.0)
    }
}

enum class FilterKind { PEAKING, LOW_PASS, HIGH_PASS, LOW_SHELF, HIGH_SHELF }

data class EqBand(
    val freqHz: Double,
    val gainDb: Double,
    val q: Double = 1.41,
    val kind: FilterKind = FilterKind.PEAKING,
)

data class EqPreset(
    val name: String,
    val preampDb: Double = 0.0,
    val bands: List<EqBand>,
)

/**
 * Pure-JVM RBJ Audio-EQ-Cookbook biquad filter math, 10-band ISO frequencies,
 * AutoEQ parametric text parser, and LUFS peak limiter helper.
 */
object BiquadFilterMath {
    val ISO_10_BAND_HZ = doubleArrayOf(31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)

    private val PREAMP_REGEX = Regex("""(?i)Preamp:\s*([-+]?\d+(?:\.\d+)?)\s*dB""")
    private val FILTER_REGEX = Regex(
        """(?i)Filter\s+\d+:\s*ON\s+(PK|LSC|HSC|LP|HP)\s+Fc\s+(\d+(?:\.\d+)?)\s*Hz\s+Gain\s*([-+]?\d+(?:\.\d+)?)\s*dB\s+Q\s+(\d+(?:\.\d+)?)""",
    )

    fun flat10Band(name: String = "Flat"): EqPreset = EqPreset(
        name = name,
        preampDb = 0.0,
        bands = ISO_10_BAND_HZ.map { EqBand(freqHz = it, gainDb = 0.0) },
    )

    fun parseAutoEq(name: String, text: String): EqPreset {
        val preamp = PREAMP_REGEX.find(text)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val bands = FILTER_REGEX.findAll(text).mapNotNull { mr ->
            val kind = when (mr.groupValues[1].uppercase()) {
                "PK" -> FilterKind.PEAKING
                "LSC" -> FilterKind.LOW_SHELF
                "HSC" -> FilterKind.HIGH_SHELF
                "LP" -> FilterKind.LOW_PASS
                "HP" -> FilterKind.HIGH_PASS
                else -> return@mapNotNull null
            }
            EqBand(
                freqHz = mr.groupValues[2].toDoubleOrNull() ?: return@mapNotNull null,
                gainDb = mr.groupValues[3].toDoubleOrNull() ?: 0.0,
                q = (mr.groupValues[4].toDoubleOrNull() ?: 1.0).coerceIn(0.1, 18.0),
                kind = kind,
            )
        }.toList()
        return EqPreset(name = name, preampDb = preamp.coerceIn(-18.0, 6.0), bands = bands)
    }

    fun design(band: EqBand, sampleRateHz: Double): BiquadCoefficients {
        val sr = sampleRateHz.coerceAtLeast(8_000.0)
        val fc = band.freqHz.coerceIn(10.0, sr * 0.48)
        val q = band.q.coerceIn(0.1, 18.0)
        val w0 = 2.0 * PI * fc / sr
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * q)
        val amp = 10.0.pow(band.gainDb / 40.0)

        val rawB0: Double
        val rawB1: Double
        val rawB2: Double
        val rawA0: Double
        val rawA1: Double
        val rawA2: Double

        when (band.kind) {
            FilterKind.PEAKING -> {
                rawB0 = 1.0 + alpha * amp
                rawB1 = -2.0 * cosW0
                rawB2 = 1.0 - alpha * amp
                rawA0 = 1.0 + alpha / amp
                rawA1 = -2.0 * cosW0
                rawA2 = 1.0 - alpha / amp
            }
            FilterKind.LOW_PASS -> {
                rawB0 = (1.0 - cosW0) / 2.0
                rawB1 = 1.0 - cosW0
                rawB2 = (1.0 - cosW0) / 2.0
                rawA0 = 1.0 + alpha
                rawA1 = -2.0 * cosW0
                rawA2 = 1.0 - alpha
            }
            FilterKind.HIGH_PASS -> {
                rawB0 = (1.0 + cosW0) / 2.0
                rawB1 = -(1.0 + cosW0)
                rawB2 = (1.0 + cosW0) / 2.0
                rawA0 = 1.0 + alpha
                rawA1 = -2.0 * cosW0
                rawA2 = 1.0 - alpha
            }
            FilterKind.LOW_SHELF -> {
                val twoSqrtAAlpha = 2.0 * sqrt(amp) * alpha
                rawB0 = amp * ((amp + 1.0) - (amp - 1.0) * cosW0 + twoSqrtAAlpha)
                rawB1 = 2.0 * amp * ((amp - 1.0) - (amp + 1.0) * cosW0)
                rawB2 = amp * ((amp + 1.0) - (amp - 1.0) * cosW0 - twoSqrtAAlpha)
                rawA0 = (amp + 1.0) + (amp - 1.0) * cosW0 + twoSqrtAAlpha
                rawA1 = -2.0 * ((amp - 1.0) + (amp + 1.0) * cosW0)
                rawA2 = (amp + 1.0) + (amp - 1.0) * cosW0 - twoSqrtAAlpha
            }
            FilterKind.HIGH_SHELF -> {
                val twoSqrtAAlpha = 2.0 * sqrt(amp) * alpha
                rawB0 = amp * ((amp + 1.0) + (amp - 1.0) * cosW0 + twoSqrtAAlpha)
                rawB1 = -2.0 * amp * ((amp - 1.0) + (amp + 1.0) * cosW0)
                rawB2 = amp * ((amp + 1.0) + (amp - 1.0) * cosW0 - twoSqrtAAlpha)
                rawA0 = (amp + 1.0) - (amp - 1.0) * cosW0 + twoSqrtAAlpha
                rawA1 = 2.0 * ((amp - 1.0) - (amp + 1.0) * cosW0)
                rawA2 = (amp + 1.0) - (amp - 1.0) * cosW0 - twoSqrtAAlpha
            }
        }
        return BiquadCoefficients(rawB0 / rawA0, rawB1 / rawA0, rawB2 / rawA0, rawA1 / rawA0, rawA2 / rawA0)
    }

    fun lufsTargetLinearGain(measuredLufs: Double?, targetLufs: Double = -14.0): Double {
        if (measuredLufs == null || measuredLufs.isNaN()) return 1.0
        val gainDb = (targetLufs - measuredLufs).coerceIn(-12.0, 9.0)
        return 10.0.pow(gainDb / 20.0)
    }

    /** Soft-knee peak limiter clamped strictly below `-1.0 dBTP` (~0.8913 linear). */
    fun softLimit(sample: Double, ceiling: Double = 0.8913): Double {
        val magnitude = abs(sample)
        if (magnitude <= ceiling * 0.85) return sample
        val sign = if (sample >= 0.0) 1.0 else -1.0
        val excess = magnitude - ceiling * 0.85
        val headroom = ceiling * 0.15
        return sign * (ceiling * 0.85 + headroom * (1.0 - kotlin.math.exp(-excess / headroom)))
    }
}
