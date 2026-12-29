// SPDX-License-Identifier: MIT
package de.faserf.mediacore.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioOffloadSafetyPolicyTest {
    @Test
    fun allowsGaplessOffloadOnlyWhenZeroProcessorsActive() {
        val decision = AudioOffloadSafetyPolicy.evaluate(AudioOffloadInputs(offloadRequested = true))
        assertTrue(decision.allowOffload)
        assertTrue(decision.gaplessSupportRequired)
        assertEquals("safe_gapless_offload", decision.reason)
    }

    @Test
    fun blocksOffloadForEveryActiveDspOrSpeedTransform() {
        val cases = listOf(
            AudioOffloadInputs(offloadRequested = true, eqActive = true) to "eq_active",
            AudioOffloadInputs(offloadRequested = true, dspSceneActive = true) to "dsp_scene_active",
            AudioOffloadInputs(offloadRequested = true, karaokeActive = true) to "karaoke_active",
            AudioOffloadInputs(offloadRequested = true, lufsActive = true) to "lufs_active",
            AudioOffloadInputs(offloadRequested = true, crossfadeActive = true) to "crossfade_active",
            AudioOffloadInputs(offloadRequested = true, skipSilence = true) to "skip_silence_active",
            AudioOffloadInputs(offloadRequested = true, playbackSpeed = 1.25f) to "speed_modified",
            AudioOffloadInputs(offloadRequested = true, playbackPitch = 0.9f) to "pitch_modified",
            AudioOffloadInputs(offloadRequested = true, hapticsEnabled = true) to "haptics_active",
            AudioOffloadInputs(offloadRequested = true, sampleRateCapHz = 48_000) to "sample_rate_cap_active",
        )
        for ((input, reason) in cases) {
            val d = AudioOffloadSafetyPolicy.evaluate(input)
            assertFalse("Expected offload blocked for $reason", d.allowOffload)
            assertFalse(d.gaplessSupportRequired)
            assertEquals(reason, d.reason)
        }
    }

    @Test
    fun returnsDisabledWhenOffloadNotRequested() {
        val d = AudioOffloadSafetyPolicy.evaluate(AudioOffloadInputs(offloadRequested = false))
        assertFalse(d.allowOffload)
        assertFalse(d.gaplessSupportRequired)
        assertEquals("offload_disabled", d.reason)
    }
}
