package de.faserf.mediacore.engine

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

/**
 * Media3 PCM16 DSP AudioProcessor for DJ crossfade filters, 10-band parametric EQ, and LUFS limiter.
 *
 * CRITICAL 24-BIT HI-RES GUARD:
 * - Never overrides `isActive() = true`.
 * - Returns `AudioFormat.NOT_SET` in [onConfigure] when inactive or when `encoding != C.ENCODING_PCM_16BIT`,
 *   ensuring 24-bit/32-bit Hi-Res FLAC streams bypass PCM16 DSP bit-perfectly instead of playing silently.
 */
@UnstableApi
class CrossfadeFilterAudioProcessor : BaseAudioProcessor() {
    @Volatile var enabled: Boolean = false
    @Volatile var eqPreset: EqPreset = BiquadFilterMath.flat10Band()
        set(value) {
            field = value
            dirty = true
        }
    @Volatile var dynamicLowPassHz: Double = 20_000.0
        set(value) {
            field = value.coerceIn(120.0, 20_000.0)
            dirty = true
        }
    @Volatile var dynamicHighPassHz: Double = 20.0
        set(value) {
            field = value.coerceIn(20.0, 4_000.0)
            dirty = true
        }
    @Volatile var linearGain: Double = 1.0

    private var dirty = true
    private var coeffs: List<BiquadCoefficients> = emptyList()
    private var stateZ1: Array<DoubleArray> = emptyArray()
    private var stateZ2: Array<DoubleArray> = emptyArray()

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (shouldBypassProcessor(enabled, inputAudioFormat.encoding)) {
            return AudioFormat.NOT_SET
        }
        resetStates(inputAudioFormat.channelCount)
        rebuildCoefficients(inputAudioFormat.sampleRate.toDouble())
        return inputAudioFormat
    }

    private fun resetStates(channelCount: Int) {
        val bands = eqPreset.bands.size + 2
        stateZ1 = Array(bands) { DoubleArray(channelCount.coerceAtLeast(1)) }
        stateZ2 = Array(bands) { DoubleArray(channelCount.coerceAtLeast(1)) }
    }

    private fun rebuildCoefficients(sampleRate: Double) {
        val list = mutableListOf<BiquadCoefficients>()
        if (dynamicLowPassHz < 19_500.0) {
            list.add(BiquadFilterMath.design(EqBand(dynamicLowPassHz, 0.0, 0.707, FilterKind.LOW_PASS), sampleRate))
        }
        if (dynamicHighPassHz > 25.0) {
            list.add(BiquadFilterMath.design(EqBand(dynamicHighPassHz, 0.0, 0.707, FilterKind.HIGH_PASS), sampleRate))
        }
        eqPreset.bands.forEach { band ->
            if (kotlin.math.abs(band.gainDb) > 0.05) {
                list.add(BiquadFilterMath.design(band, sampleRate))
            }
        }
        coeffs = list
        val channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        if (stateZ1.size != list.size || (list.isNotEmpty() && stateZ1.firstOrNull()?.size != channels)) {
            stateZ1 = Array(list.size) { DoubleArray(channels) }
            stateZ2 = Array(list.size) { DoubleArray(channels) }
        }
        dirty = false
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        if (dirty) rebuildCoefficients(inputAudioFormat.sampleRate.toDouble())

        val out = replaceOutputBuffer(remaining)
        out.order(ByteOrder.LITTLE_ENDIAN)
        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)

        val channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        val totalGain = linearGain * 10.0.pow(eqPreset.preampDb / 20.0)
        var ch = 0
        while (inputBuffer.remaining() >= 2) {
            var s = inputBuffer.short.toDouble() / 32768.0
            for (i in coeffs.indices) {
                val c = coeffs[i]
                val y = c.b0 * s + stateZ1[i][ch]
                stateZ1[i][ch] = c.b1 * s - c.a1 * y + stateZ2[i][ch]
                stateZ2[i][ch] = c.b2 * s - c.a2 * y
                s = y
            }
            val limited = BiquadFilterMath.softLimit(s * totalGain)
            val pcm = (limited * 32767.0).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            out.putShort(pcm)
            ch = (ch + 1) % channels
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    override fun onFlush() {
        resetStates(inputAudioFormat.channelCount)
    }

    override fun onReset() {
        coeffs = emptyList()
        stateZ1 = emptyArray()
        stateZ2 = emptyArray()
        dirty = true
    }

    companion object {
        /**
         * Pure guard verifying non-16-bit PCM (e.g., 24-bit/32-bit/float Hi-Res FLAC) bypasses PCM16 DSP.
         */
        fun shouldBypassProcessor(enabled: Boolean, pcmEncoding: Int): Boolean =
            !enabled || pcmEncoding != C.ENCODING_PCM_16BIT
    }
}
