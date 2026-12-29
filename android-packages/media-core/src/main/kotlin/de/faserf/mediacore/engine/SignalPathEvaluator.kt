// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediacore.engine

import kotlin.math.abs

/** Single audited link in the end-to-end audio signal chain. */
data class SignalPathCheck(
    val stage: String,
    val detail: String,
    val passed: Boolean,
)

/** Snapshot of source, DSP, playback speed, and hardware output parameters. */
data class SignalPathInput(
    val sourceCodec: String = "FLAC",
    val sourceSampleRateHz: Int = 44_100,
    val sourceBitDepth: Int = 16,
    val sourceChannels: Int = 2,
    val isLosslessSource: Boolean = true,
    val outputSampleRateHz: Int = 48_000,
    val outputBitDepth: Int = 16,
    val outputDeviceName: String = "System Output",
    val isUsbDevice: Boolean = false,
    val bitPerfectMixerActive: Boolean = false,
    val bitPerfectRequested: Boolean = false,
    val hasActiveEq: Boolean = false,
    val hasActiveReplayGain: Boolean = false,
    val hasActiveOtherDsp: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val sampleRateCapHz: Int = 0,
    val surroundDownmixActive: Boolean = false,
    val floatPipelineActive: Boolean = false,
)

/** Evaluated audio signal integrity report with 0..100 fidelity score. */
data class SignalPathReport(
    val verdictTitle: String,
    val verdictSubtitle: String,
    val isBitPerfect: Boolean,
    val checks: List<SignalPathCheck>,
    val dspSummary: String,
    val fidelityScore: Int,
) {
    val badgeLabel: String
        get() = when {
            isBitPerfect -> "BIT-PERFECT"
            checks.firstOrNull { it.stage == "Source" }?.passed == true &&
                checks.firstOrNull { it.stage == "DSP" }?.passed == true -> "LOSSLESS"
            dspSummary.isNotBlank() && dspSummary != "Bypassed" -> "DSP"
            fidelityScore >= 85 -> "HI-RES"
            else -> "STANDARD"
        }
}

/**
 * Evaluates end-to-end audio signal integrity across:
 * Source -> Sample-Rate/Resampling -> DSP/EQ/ReplayGain -> Speed/Pitch -> Output HAL.
 */
object SignalPathEvaluator {
    fun evaluate(input: SignalPathInput): SignalPathReport {
        val checks = mutableListOf<SignalPathCheck>()
        var penalty = 0

        val codecLabel = input.sourceCodec.ifBlank { "PCM" }.uppercase()
        val srcRateKhz = formatKhz(input.sourceSampleRateHz)
        val srcDesc = buildString {
            append(codecLabel)
            if (input.sourceSampleRateHz > 0) append(" · $srcRateKhz")
            if (input.sourceBitDepth > 0) append(" / ${input.sourceBitDepth}-bit")
            if (input.sourceChannels > 0) append(" · ${input.sourceChannels}ch")
        }
        checks += SignalPathCheck(
            stage = "Source",
            detail = if (input.isLosslessSource) "$srcDesc (Lossless)" else "$srcDesc (Lossy)",
            passed = input.isLosslessSource,
        )
        if (!input.isLosslessSource) penalty += 18

        val rateMatched = input.sourceSampleRateHz > 0 &&
            input.outputSampleRateHz > 0 &&
            input.sourceSampleRateHz == input.outputSampleRateHz
        val capActive = input.sampleRateCapHz in 1 until input.sourceSampleRateHz
        checks += SignalPathCheck(
            stage = "Sample Rate",
            detail = when {
                capActive -> "Capped to ${formatKhz(input.sampleRateCapHz)} (from $srcRateKhz)"
                rateMatched -> "Matched ($srcRateKhz)"
                input.outputSampleRateHz > 0 -> "Resampled $srcRateKhz -> ${formatKhz(input.outputSampleRateHz)}"
                else -> "System mixer rate"
            },
            passed = rateMatched && !capActive,
        )
        if (capActive) penalty += 10 else if (!rateMatched) penalty += 6

        val activeDsp = buildList {
            if (input.hasActiveEq) add("EQ")
            if (input.hasActiveReplayGain) add("ReplayGain/DRC")
            if (input.surroundDownmixActive) add("Downmix")
            if (input.hasActiveOtherDsp) add("DSP")
            if (input.floatPipelineActive) add("32-bit float")
        }
        val dspClean = !input.hasActiveEq && !input.hasActiveReplayGain && !input.hasActiveOtherDsp && !input.surroundDownmixActive
        val dspSummary = if (activeDsp.isEmpty()) "Bypassed" else activeDsp.joinToString(" + ")
        checks += SignalPathCheck(
            stage = "DSP",
            detail = dspSummary,
            passed = dspClean,
        )
        if (input.hasActiveEq) penalty += 4
        if (input.hasActiveReplayGain) penalty += 2
        if (input.hasActiveOtherDsp) penalty += 4
        if (input.surroundDownmixActive) penalty += 5

        val speedUnity = abs(input.playbackSpeed - 1.0f) < 0.005f
        checks += SignalPathCheck(
            stage = "Clock / Speed",
            detail = if (speedUnity) "1.00x (native)" else "${"%.2f".format(input.playbackSpeed)}x (time-stretched)",
            passed = speedUnity,
        )
        if (!speedUnity) penalty += 12

        val isBitPerfect = input.isLosslessSource &&
            rateMatched &&
            !capActive &&
            dspClean &&
            speedUnity &&
            input.isUsbDevice &&
            input.bitPerfectMixerActive &&
            input.outputBitDepth >= input.sourceBitDepth

        checks += SignalPathCheck(
            stage = "Output",
            detail = buildString {
                append(input.outputDeviceName.ifBlank { "Device Output" })
                if (input.bitPerfectMixerActive) append(" · Exclusive USB")
                else if (input.isUsbDevice && input.bitPerfectRequested) append(" · Shared Mixer")
            },
            passed = !input.bitPerfectRequested || input.bitPerfectMixerActive,
        )
        if (input.bitPerfectRequested && !input.bitPerfectMixerActive) penalty += 8

        val score = (100 - penalty).coerceIn(10, 100)
        val (title, subtitle) = when {
            isBitPerfect -> "Bit-Perfect Signal Path" to "Direct lossless PCM to ${input.outputDeviceName}"
            input.isLosslessSource && dspClean && speedUnity -> "Lossless Path" to "Clean audio path (${formatKhz(input.outputSampleRateHz)})"
            activeDsp.isNotEmpty() -> "Processed Path" to dspSummary
            else -> "Standard Output" to "Audio routed via system mixer"
        }
        return SignalPathReport(
            verdictTitle = title,
            verdictSubtitle = subtitle,
            isBitPerfect = isBitPerfect,
            checks = checks,
            dspSummary = dspSummary,
            fidelityScore = score,
        )
    }

    private fun formatKhz(hz: Int): String {
        if (hz <= 0) return "—"
        val khz = hz / 1000.0
        return if (hz % 1000 == 0) "${hz / 1000} kHz" else "${"%.1f".format(khz)} kHz"
    }
}
