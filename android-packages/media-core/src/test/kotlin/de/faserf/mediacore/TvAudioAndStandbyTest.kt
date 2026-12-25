// SPDX-License-Identifier: MIT
package de.faserf.mediacore

import de.faserf.mediacore.engine.TvStandbyEvent
import de.faserf.mediacore.engine.TvStandbyGuardState
import de.faserf.mediacore.engine.SpatialAudioTier
import de.faserf.mediacore.engine.detectHdmiEncodings
import de.faserf.mediacore.engine.isIamfOrEclipsaCodecDescriptor
import de.faserf.mediacore.engine.reduceTvStandbyState
import de.faserf.mediacore.engine.selectSpatialAudioTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvAudioAndStandbyTest {
    @Test
    fun `spatial audio tier follows IAMF to Spatializer to HDMI Atmos to DTS-HD to DSP priority`() {
        assertEquals(
            SpatialAudioTier.IAMF_ECLIPSA_NATIVE,
            selectSpatialAudioTier(
                hasIamfEclipsa = true,
                hasPlatformSpatializer = true,
                hasHdmiAtmos = true,
                hasHdmiDtsHd = true,
            ),
        )
        assertEquals(
            SpatialAudioTier.PLATFORM_SPATIALIZER,
            selectSpatialAudioTier(
                hasIamfEclipsa = false,
                hasPlatformSpatializer = true,
                hasHdmiAtmos = true,
                hasHdmiDtsHd = true,
            ),
        )
        assertEquals(
            SpatialAudioTier.HDMI_PASSTHROUGH_ATMOS,
            selectSpatialAudioTier(
                hasIamfEclipsa = false,
                hasPlatformSpatializer = false,
                hasHdmiAtmos = true,
                hasHdmiDtsHd = true,
            ),
        )
        assertEquals(
            SpatialAudioTier.HDMI_PASSTHROUGH_DTS_HD,
            selectSpatialAudioTier(
                hasIamfEclipsa = false,
                hasPlatformSpatializer = false,
                hasHdmiAtmos = false,
                hasHdmiDtsHd = true,
            ),
        )
        assertEquals(
            SpatialAudioTier.DSP_VIRTUAL_FALLBACK,
            selectSpatialAudioTier(
                hasIamfEclipsa = false,
                hasPlatformSpatializer = false,
                hasHdmiAtmos = false,
                hasHdmiDtsHd = false,
            ),
        )
    }

    @Test
    fun `iamf and eclipsa codec matcher and hdmi encoding detector work cleanly`() {
        assertTrue(isIamfOrEclipsaCodecDescriptor(listOf("audio/iamf"), "c2.android.audio.decoder"))
        assertTrue(isIamfOrEclipsaCodecDescriptor(listOf("audio/mp4a-latm"), "c2.google.eclipsa.decoder"))
        assertFalse(isIamfOrEclipsaCodecDescriptor(listOf("audio/mp4a-latm"), "c2.android.aac.decoder"))

        val (hasAtmos, hasDtsHd) = detectHdmiEncodings(
            encodings = intArrayOf(2, 18),
            atmosEncoding = 18,
            dtsHdEncoding = 8,
        )
        assertTrue(hasAtmos)
        assertFalse(hasDtsHd)
    }

    @Test
    fun `standby guard pauses playback and suspends polling on screen off and resumes only when all clears`() {
        var state = TvStandbyGuardState(isPlaybackActive = true)

        // Screen off pauses active playback and suspends polling.
        val screenOff = reduceTvStandbyState(state, TvStandbyEvent.ScreenOff)
        assertTrue(screenOff.shouldPausePlayback)
        assertTrue(screenOff.shouldSuspendPolling)
        assertFalse(screenOff.shouldResumePolling)
        assertFalse(screenOff.state.isPlaybackActive)
        assertTrue(screenOff.state.pausedByStandbyGuard)
        assertFalse(screenOff.state.canPollAndPlay)
        state = screenOff.state

        // Low-power standby while already off keeps suspended without duplicate pause.
        val lowPowerOn = reduceTvStandbyState(state, TvStandbyEvent.LowPowerStandbyChanged(true))
        assertFalse(lowPowerOn.shouldPausePlayback)
        assertFalse(lowPowerOn.shouldSuspendPolling)
        assertFalse(lowPowerOn.shouldResumePolling)
        state = lowPowerOn.state

        // Screen on alone must NOT resume polling while low-power standby is still enabled.
        val screenOn = reduceTvStandbyState(state, TvStandbyEvent.ScreenOn)
        assertFalse(screenOn.shouldResumePolling)
        assertFalse(screenOn.state.canPollAndPlay)
        state = screenOn.state

        // Exiting low-power standby restores polling eligibility (without auto-restarting playback).
        val lowPowerOff = reduceTvStandbyState(state, TvStandbyEvent.LowPowerStandbyChanged(false))
        assertTrue(lowPowerOff.shouldResumePolling)
        assertTrue(lowPowerOff.state.canPollAndPlay)
        assertFalse(lowPowerOff.state.isPlaybackActive)
    }

    @Test
    fun `hdmi disconnect auto-pauses and display state off pauses immediately`() {
        val playing = TvStandbyGuardState(isPlaybackActive = true)
        val hdmiUnplug = reduceTvStandbyState(playing, TvStandbyEvent.HdmiAudioPlugChanged(connected = false))
        assertTrue(hdmiUnplug.shouldPausePlayback)
        assertTrue(hdmiUnplug.shouldSuspendPolling)
        assertFalse(hdmiUnplug.state.canPollAndPlay)

        val hdmiPlug = reduceTvStandbyState(hdmiUnplug.state, TvStandbyEvent.HdmiAudioPlugChanged(connected = true))
        assertTrue(hdmiPlug.shouldResumePolling)
        assertTrue(hdmiPlug.state.canPollAndPlay)

        val pausedUser = TvStandbyGuardState(isPlaybackActive = false)
        val displayOff = reduceTvStandbyState(pausedUser, TvStandbyEvent.DisplayStateChanged(isDisplayOff = true))
        assertFalse(displayOff.shouldPausePlayback)
        assertTrue(displayOff.shouldSuspendPolling)
        assertFalse(displayOff.state.pausedByStandbyGuard)
    }
}
