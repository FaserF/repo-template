// SPDX-License-Identifier: MIT
package de.faserf.mediacore.engine

import kotlin.math.abs

/** Inputs describing every active audio processor that would be bypassed under hardware offload. */
data class AudioOffloadInputs(
    val offloadRequested: Boolean,
    val eqActive: Boolean = false,
    val dspSceneActive: Boolean = false,
    val karaokeActive: Boolean = false,
    val lufsActive: Boolean = false,
    val crossfadeActive: Boolean = false,
    val skipSilence: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val playbackPitch: Float = 1.0f,
    val replayGainActive: Boolean = false,
    val adaptiveDrcEnabled: Boolean = false,
    val monoFoldEnabled: Boolean = false,
    val bassBoostActive: Boolean = false,
    val hapticsEnabled: Boolean = false,
    val sampleRateCapHz: Int = 0,
)

/** Outcome governing Media3 `AudioOffloadPreferences`. */
data class AudioOffloadDecision(
    val allowOffload: Boolean,
    val gaplessSupportRequired: Boolean,
    val reason: String,
)

/**
 * Ensures hardware audio offload is only enabled when zero PCM `AudioProcessor`s,
 * DSP scenes, speed/pitch transforms, crossfades, or silence-skipping are active,
 * preventing Media3 from silently bypassing user audio processing.
 */
object AudioOffloadSafetyPolicy {
    fun evaluate(inputs: AudioOffloadInputs): AudioOffloadDecision {
        if (!inputs.offloadRequested) {
            return AudioOffloadDecision(false, false, "offload_disabled")
        }
        val blocker = when {
            inputs.eqActive -> "eq_active"
            inputs.dspSceneActive -> "dsp_scene_active"
            inputs.karaokeActive -> "karaoke_active"
            inputs.lufsActive -> "lufs_active"
            inputs.crossfadeActive -> "crossfade_active"
            inputs.skipSilence -> "skip_silence_active"
            abs(inputs.playbackSpeed - 1.0f) > 0.01f -> "speed_modified"
            abs(inputs.playbackPitch - 1.0f) > 0.01f -> "pitch_modified"
            inputs.replayGainActive -> "replay_gain_active"
            inputs.adaptiveDrcEnabled -> "adaptive_drc_active"
            inputs.monoFoldEnabled -> "mono_fold_active"
            inputs.bassBoostActive -> "bass_boost_active"
            inputs.hapticsEnabled -> "haptics_active"
            inputs.sampleRateCapHz > 0 -> "sample_rate_cap_active"
            else -> null
        }
        return if (blocker != null) {
            AudioOffloadDecision(allowOffload = false, gaplessSupportRequired = false, reason = blocker)
        } else {
            AudioOffloadDecision(allowOffload = true, gaplessSupportRequired = true, reason = "safe_gapless_offload")
        }
    }
}
