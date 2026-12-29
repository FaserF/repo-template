// SPDX-License-Identifier: MIT
package de.faserf.tvshell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvShellCoreTest {
    @Test
    fun `locked tv-only device always resolves to TV`() {
        val caps = DeviceCapabilities(isLockedTvOnly = true, hasTouch = true, viewportWidthDp = 400)
        assertEquals(ResolvedSurfaceMode.TV, UiModePolicy.resolve(AdaptiveUiMode.MOBILE, caps))
        assertEquals(ResolvedSurfaceMode.TV, UiModePolicy.resolve(AdaptiveUiMode.DESKTOP, caps))
        assertEquals(listOf(AdaptiveUiMode.TV), UiModePolicy.availableModes(caps))
    }

    @Test
    fun `auto mode resolves tv, desktop, and mobile cleanly`() {
        assertEquals(
            ResolvedSurfaceMode.TV,
            UiModePolicy.resolve(AdaptiveUiMode.AUTO, DeviceCapabilities(isTvOsSession = true, isDesktopOs = true)),
        )
        assertEquals(
            ResolvedSurfaceMode.TV,
            UiModePolicy.resolve(AdaptiveUiMode.AUTO, DeviceCapabilities(isDesktopOs = true, hasGamepadFocus = true, viewportWidthDp = 1280)),
        )
        assertEquals(
            ResolvedSurfaceMode.DESKTOP,
            UiModePolicy.resolve(AdaptiveUiMode.AUTO, DeviceCapabilities(isDesktopOs = true, viewportWidthDp = 1440)),
        )
        assertEquals(
            ResolvedSurfaceMode.MOBILE,
            UiModePolicy.resolve(AdaptiveUiMode.AUTO, DeviceCapabilities(hasTouch = true, viewportWidthDp = 412)),
        )
        assertEquals(
            ResolvedSurfaceMode.DESKTOP,
            UiModePolicy.resolve(AdaptiveUiMode.AUTO, DeviceCapabilities(hasTouch = true, viewportWidthDp = 1024)),
        )
    }

    @Test
    fun `remote action aliases parse companion and HA keys`() {
        assertEquals(TvRemoteAction.DPAD_UP, TvRemoteAction.parse("KEY_UP"))
        assertEquals(TvRemoteAction.SELECT, TvRemoteAction.parse("dpad_center"))
        assertEquals(TvRemoteAction.HOME, TvRemoteAction.parse("homepage"))
        assertEquals(TvRemoteAction.PLAY_PAUSE, TvRemoteAction.parse("media-play-pause"))
        assertEquals(TvRemoteAction.SWITCH_TO_TV_MODE, TvRemoteAction.parse("switch_tv_mode"))
        assertEquals(TvRemoteAction.SWITCH_TO_DESKTOP_MODE, TvRemoteAction.parse("desktop_mode"))
        assertNull(TvRemoteAction.parse("unknown_action"))
    }

    @Test
    fun `oobe state machine skips wired network and provisioned hub`() {
        val initial = TvOobeState(
            readiness = TvOobeReadiness(
                ethernetConnected = true,
                bootstrapProvisioned = true,
                hubConnected = true,
                homeAssistantConnected = true,
            ),
        )
        assertTrue(initial.readiness.hasAnyRemoteInput)
        val afterPair = initial.next()
        assertEquals(TvOobeStep.LANGUAGE, afterPair.currentStep)
        val afterLang = afterPair.next()
        assertEquals(TvOobeStep.DISPLAY_AUDIO, afterLang.currentStep)
        val afterDisplay = afterLang.next()
        assertEquals(TvOobeStep.MODE_CHOICE, afterDisplay.currentStep)
        val finished = afterDisplay.next()
        assertEquals(TvOobeStep.DONE, finished.currentStep)
        assertTrue(finished.completed)
        assertFalse(TvOobeState.shouldAutoBypass(forceOobe = true, alreadyCompleted = true, bootstrapSkipOobe = true))
        assertTrue(TvOobeState.shouldAutoBypass(forceOobe = false, alreadyCompleted = false, bootstrapSkipOobe = true))
    }

    @Test
    fun `zero touch qr defaults to cast only while remote interaction defaults to full tv`() {
        val zeroTouch = TvOobeState().completeViaPhoneQr()
        assertTrue(zeroTouch.completed)
        assertEquals(TvOperatingMode.CAST_ONLY, zeroTouch.effectiveOperatingMode)

        val zeroTouchExplicit = TvOobeState().completeViaPhoneQr(requestedMode = TvOperatingMode.FULL_TV)
        assertEquals(TvOperatingMode.FULL_TV, zeroTouchExplicit.effectiveOperatingMode)

        val remoteFlow = TvOobeState().recordLocalRemoteInteraction()
        assertEquals(TvOperatingMode.FULL_TV, remoteFlow.effectiveOperatingMode)
        assertEquals(TvOperatingMode.CAST_ONLY, remoteFlow.selectOperatingMode(TvOperatingMode.CAST_ONLY).effectiveOperatingMode)

        assertEquals(TvOperatingMode.CAST_ONLY, TvOperatingMode.fromWire("cast-only"))
        assertEquals(TvOperatingMode.FULL_TV, TvOperatingMode.fromWire("unknown"))

        assertEquals(DesktopStartupMode.DESKTOP, DesktopStartupMode.fromWire(null))
        assertEquals(DesktopStartupMode.DESKTOP, DesktopStartupMode.fromWire("unknown"))
        assertEquals(DesktopStartupMode.TV_BIG_PICTURE, DesktopStartupMode.fromWire("big_picture"))
        assertEquals(DesktopStartupMode.CAST_ONLY, DesktopStartupMode.fromWire("cast-only"))
        assertEquals("cast_only", DesktopStartupMode.CAST_ONLY.wire)

        assertEquals(FullscreenMonitorTarget.CURRENT, FullscreenMonitorTarget.fromWire(null))
        assertEquals(FullscreenMonitorTarget.PRIMARY, FullscreenMonitorTarget.fromWire("main"))
        assertEquals(FullscreenMonitorTarget.REMEMBERED, FullscreenMonitorTarget.fromWire("last"))

        val cfg = CastReceiverConfig(castOnlyMode = true, airplayEnabled = true)
        val roundtrip = CastReceiverConfig.fromMap(cfg.toMap())
        assertEquals(cfg, roundtrip)
        assertTrue(roundtrip.activeProtocolLabels().contains("AirPlay"))
    }

    @Test
    fun `tab localization supports english and german`() {
        assertEquals("Movies", TvShellTab.MOVIES.localizedLabel("en"))
        assertEquals("Filme", TvShellTab.MOVIES.localizedLabel("de-DE"))
        assertEquals(TvShellTab.STORE, TvShellTab.fromWire("store"))
    }
}
