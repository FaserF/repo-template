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
    @Volatile var dspScenePreset: DspScenePreset? = null
        set(value) {
            field = value
            value?.let { sceneProcessor.setPreset(it) }
        }
    @Volatile var vocalSuppressAmount: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            sceneProcessor.setVocalSuppress(field)
        }
    @Volatile var lufsTarget: LufsTarget = LufsTarget.OFF
        set(value) {
            field = value
            sceneProcessor.setLufsTarget(value)
        }
    @Volatile var onFftSpectrumSnapshot: ((FftSpectralSnapshot) -> Unit)? = null
    @Volatile var onPcmWindow: ((FloatArray, Int) -> Unit)? = null

    @Volatile private var rampActive: Boolean = false
    @Volatile private var rampStartGain: Double = 1.0
    @Volatile private var rampEndGain: Double = 1.0
    @Volatile private var rampTotalFrames: Long = 1L
    @Volatile private var rampElapsedFrames: Long = 0L

    /** Starts a sample-accurate PCM gain ramp applied per audio frame inside [queueInput]. */
    fun startGainRamp(fromGain: Double, toGain: Double, durationMs: Long) {
        val sr = inputAudioFormat.sampleRate.takeIf { it > 0 } ?: 48_000
        rampStartGain = fromGain.coerceIn(0.0, 2.0)
        rampEndGain = toGain.coerceIn(0.0, 2.0)
        rampTotalFrames = ((sr.toLong() * durationMs.coerceAtLeast(1L)) / 1000L).coerceAtLeast(1L)
        rampElapsedFrames = 0L
        rampActive = true
    }

    /** Clears any active sample-accurate PCM gain ramp. */
    fun clearGainRamp() {
        rampActive = false
        rampElapsedFrames = 0L
    }

    private val sceneProcessor = FullDspSceneProcessor(48_000)
    private val fftMonoRing = FloatArray(2048)
    private var fftWritePos = 0
    private var stereoScratch = FloatArray(2048)

    private var dirty = true
    private var coeffs: List<BiquadCoefficients> = emptyList()
    private var stateZ1: Array<DoubleArray> = emptyArray()
    private var stateZ2: Array<DoubleArray> = emptyArray()

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (shouldBypassProcessor(enabled, inputAudioFormat.encoding)) {
            return AudioFormat.NOT_SET
        }
        sceneProcessor.configureSampleRate(inputAudioFormat.sampleRate)
        dspScenePreset?.let { sceneProcessor.setPreset(it) }
        sceneProcessor.setVocalSuppress(vocalSuppressAmount)
        sceneProcessor.setLufsTarget(lufsTarget)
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
        val totalSamples = remaining / 2
        if (stereoScratch.size < totalSamples) {
            stereoScratch = FloatArray(totalSamples)
        }
        val baseGain = linearGain * 10.0.pow(eqPreset.preampDb / 20.0)
        var ch = 0
        var writeIdx = 0
        while (inputBuffer.remaining() >= 2) {
            var s = inputBuffer.short.toDouble() / 32768.0
            for (i in coeffs.indices) {
                val c = coeffs[i]
                val y = c.b0 * s + stateZ1[i][ch]
                stateZ1[i][ch] = c.b1 * s - c.a1 * y + stateZ2[i][ch]
                stateZ2[i][ch] = c.b2 * s - c.a2 * y
                s = y
            }
            val frameGain = if (rampActive) {
                val t = (rampElapsedFrames.toDouble() / rampTotalFrames.toDouble()).coerceIn(0.0, 1.0)
                if (ch == channels - 1) {
                    if (rampElapsedFrames < rampTotalFrames) rampElapsedFrames++
                    else rampActive = false
                }
                rampStartGain + (rampEndGain - rampStartGain) * t
            } else 1.0
            val scaled = (s * baseGain * frameGain).toFloat()
            stereoScratch[writeIdx++] = scaled
            ch = (ch + 1) % channels
        }

        // Execute FullDspSceneProcessor (reverb, compressor, width, crossfeed, 8D, LUFS, limiter) on stereo frames
        val hasSceneWork = dspScenePreset != null || vocalSuppressAmount > 0.001f || lufsTarget != LufsTarget.OFF
        if (channels == 2 && hasSceneWork && writeIdx >= 2) {
            val view = if (stereoScratch.size == writeIdx) stereoScratch else stereoScratch.copyOf(writeIdx)
            sceneProcessor.processInterleavedStereo(view)
            for (k in 0 until writeIdx) stereoScratch[k] = view[k]
        }

        // Feed mono 2048-sample ring buffer for live FFT spectrum & beat analysis
        val wantFft = onFftSpectrumSnapshot != null || onPcmWindow != null
        val frameCount = writeIdx / channels
        for (f in 0 until frameCount) {
            val base = f * channels
            if (wantFft) {
                var mono = 0f
                for (c in 0 until channels) mono += stereoScratch[base + c]
                mono /= channels.toFloat()
                fftMonoRing[fftWritePos++] = mono
                if (fftWritePos >= fftMonoRing.size) {
                    fftWritePos = 0
                    val sr = inputAudioFormat.sampleRate
                    onPcmWindow?.invoke(fftMonoRing.copyOf(), sr)
                    onFftSpectrumSnapshot?.let { cb ->
                        cb(BeatGridAnalyzer.inspectSpectrum(fftMonoRing, sr, 2048))
                    }
                }
            }
            for (c in 0 until channels) {
                val limited = BiquadFilterMath.softLimit(stereoScratch[base + c].toDouble())
                val pcm = (limited * 32767.0).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                out.putShort(pcm)
            }
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    override fun onFlush() {
        sceneProcessor.reset()
        fftWritePos = 0
        resetStates(inputAudioFormat.channelCount)
    }

    override fun onReset() {
        sceneProcessor.reset()
        clearGainRamp()
        fftWritePos = 0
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
