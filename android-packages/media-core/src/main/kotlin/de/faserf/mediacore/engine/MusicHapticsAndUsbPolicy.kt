// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediacore.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Snapshot emitted by [MusicHapticsAnalyzer] per audio buffer window. */
data class HapticPulseFrame(
    val bassEnergy: Float,
    val vocalEnergy: Float,
    val isKick: Boolean,
    val isSharpTransient: Boolean,
    val rhythmLevel: Float,
)

/**
 * Dual-band real-time transient & envelope analyzer separating sub-bass kick energy
 * (100 Hz low-pass) from vocal/snare articulation (1.1 kHz band-pass) with auto-gain
 * peak decay and valley-floor tracking. Pure JVM — safe for Phone haptics & UI beat glow.
 */
class MusicHapticsAnalyzer(
    sampleRateHz: Int = 48_000,
) {
    private var sampleRate = sampleRateHz.coerceAtLeast(8_000)

    private var lpB0 = 1f; private var lpB1 = 0f; private var lpB2 = 0f
    private var lpA1 = 0f; private var lpA2 = 0f
    private var lpX1 = 0f; private var lpX2 = 0f; private var lpY1 = 0f; private var lpY2 = 0f

    private var bpB0 = 1f; private var bpB1 = 0f; private var bpB2 = 0f
    private var bpA1 = 0f; private var bpA2 = 0f
    private var bpX1 = 0f; private var bpX2 = 0f; private var bpY1 = 0f; private var bpY2 = 0f

    private var fastBassEnv = 0f
    private var slowBassEnv = 0.01f
    private var fastVocalEnv = 0f
    private var slowVocalEnv = 0.01f
    private var bassPeak = 0.05f
    private var vocalPeak = 0.05f
    private var framesSinceKick = 10_000

    init {
        configureFilters(sampleRate)
    }

    fun configureFilters(hz: Int) {
        sampleRate = hz.coerceAtLeast(8_000)
        // 100 Hz Butterworth Low-Pass
        val wLp = 2.0 * PI * 100.0 / sampleRate
        val cosLp = cos(wLp)
        val alphaLp = sin(wLp) / (2.0 * 0.7071)
        val a0Lp = 1.0 + alphaLp
        lpB0 = (((1.0 - cosLp) / 2.0) / a0Lp).toFloat()
        lpB1 = ((1.0 - cosLp) / a0Lp).toFloat()
        lpB2 = lpB0
        lpA1 = ((-2.0 * cosLp) / a0Lp).toFloat()
        lpA2 = ((1.0 - alphaLp) / a0Lp).toFloat()

        // 1.1 kHz Band-Pass (Q = 1.2)
        val wBp = 2.0 * PI * 1100.0 / sampleRate
        val cosBp = cos(wBp)
        val alphaBp = sin(wBp) / (2.0 * 1.2)
        val a0Bp = 1.0 + alphaBp
        bpB0 = (alphaBp / a0Bp).toFloat()
        bpB1 = 0f
        bpB2 = (-alphaBp / a0Bp).toFloat()
        bpA1 = ((-2.0 * cosBp) / a0Bp).toFloat()
        bpA2 = ((1.0 - alphaBp) / a0Bp).toFloat()
    }

    fun reset() {
        lpX1 = 0f; lpX2 = 0f; lpY1 = 0f; lpY2 = 0f
        bpX1 = 0f; bpX2 = 0f; bpY1 = 0f; bpY2 = 0f
        fastBassEnv = 0f; slowBassEnv = 0.01f
        fastVocalEnv = 0f; slowVocalEnv = 0.01f
        bassPeak = 0.05f; vocalPeak = 0.05f
        framesSinceKick = 10_000
    }

    fun analyzeInterleaved(samples: FloatArray, frameCount: Int, channels: Int): HapticPulseFrame {
        if (frameCount <= 0 || channels <= 0) return HapticPulseFrame(0f, 0f, false, false, 0f)
        var bassSumSq = 0f
        var vocalSumSq = 0f
        for (f in 0 until frameCount) {
            val base = f * channels
            var mono = 0f
            for (ch in 0 until channels) mono += samples[base + ch]
            mono /= channels

            val lpY = lpB0 * mono + lpB1 * lpX1 + lpB2 * lpX2 - lpA1 * lpY1 - lpA2 * lpY2
            lpX2 = lpX1; lpX1 = mono; lpY2 = lpY1; lpY1 = lpY

            val bpY = bpB0 * mono + bpB1 * bpX1 + bpB2 * bpX2 - bpA1 * bpY1 - bpA2 * bpY2
            bpX2 = bpX1; bpX1 = mono; bpY2 = bpY1; bpY1 = bpY

            bassSumSq += lpY * lpY
            vocalSumSq += bpY * bpY
        }
        val bassRms = sqrt(bassSumSq / frameCount)
        val vocalRms = sqrt(vocalSumSq / frameCount)

        bassPeak = max(bassRms, bassPeak * 0.992f).coerceAtLeast(0.02f)
        vocalPeak = max(vocalRms, vocalPeak * 0.992f).coerceAtLeast(0.02f)
        val normBass = (bassRms / bassPeak).coerceIn(0f, 1f)
        val normVocal = (vocalRms / vocalPeak).coerceIn(0f, 1f)

        fastBassEnv = fastBassEnv * 0.55f + normBass * 0.45f
        slowBassEnv = slowBassEnv * 0.94f + normBass * 0.06f
        fastVocalEnv = fastVocalEnv * 0.60f + normVocal * 0.40f
        slowVocalEnv = slowVocalEnv * 0.93f + normVocal * 0.07f

        framesSinceKick += frameCount
        val minKickGapFrames = (sampleRate * 0.14f).toInt() // 140ms cooldown
        val isKick = fastBassEnv > slowBassEnv * 1.38f && fastBassEnv > 0.36f && framesSinceKick >= minKickGapFrames
        if (isKick) framesSinceKick = 0
        val isSharp = fastVocalEnv > slowVocalEnv * 1.45f && fastVocalEnv > 0.42f
        val rhythmLevel = min(1f, fastBassEnv * 0.7f + fastVocalEnv * 0.3f)
        return HapticPulseFrame(normBass, normVocal, isKick, isSharp, rhythmLevel)
    }
}

/** Platform-decoupled USB DAC mixer profile candidate. */
data class UsbMixerCandidate(
    val encoding: Int,
    val sampleRateHz: Int,
    val channelCount: Int,
    val bitPerfect: Boolean,
)

/** Pure rules for USB DAC detection & exact lossless bit-perfect mixer selection. */
object UsbBitPerfectPolicy {
    const val DEVICE_TYPE_USB_DEVICE = 11
    const val DEVICE_TYPE_USB_ACCESSORY = 12
    const val DEVICE_TYPE_USB_HEADSET = 22
    const val API_BIT_PERFECT_MIXER = 34

    fun isUsbOutputDeviceType(deviceType: Int): Boolean =
        deviceType == DEVICE_TYPE_USB_DEVICE ||
            deviceType == DEVICE_TYPE_USB_ACCESSORY ||
            deviceType == DEVICE_TYPE_USB_HEADSET

    inline fun <T> selectUsbOutputDevice(
        routedDevices: Iterable<T>,
        allOutputDevices: Iterable<T>,
        deviceTypeOf: (T) -> Int,
    ): T? = routedDevices.firstOrNull { isUsbOutputDeviceType(deviceTypeOf(it)) }
        ?: allOutputDevices.firstOrNull { isUsbOutputDeviceType(deviceTypeOf(it)) }

    /**
     * Returns index in [offered] matching exact [pcmEncoding], [sampleRateHz], and [channelCount]
     * with `bitPerfect == true`, or `-1` when no lossless match exists.
     */
    fun selectBitPerfectProfileIndex(
        offered: List<UsbMixerCandidate>,
        pcmEncoding: Int,
        sampleRateHz: Int,
        channelCount: Int,
    ): Int {
        if (pcmEncoding <= 0 || sampleRateHz <= 0 || channelCount <= 0) return -1
        return offered.indexOfFirst { cand ->
            cand.bitPerfect &&
                cand.encoding == pcmEncoding &&
                cand.sampleRateHz == sampleRateHz &&
                cand.channelCount == channelCount
        }
    }
}
