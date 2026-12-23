// SPDX-License-Identifier: MIT
package de.faserf.tvremote.input

import de.faserf.tvremote.transport.NowPlayingState
import de.faserf.tvremote.transport.PointerEvent
import de.faserf.tvremote.transport.RemoteKey
import de.faserf.tvremote.transport.TvTransport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class InputPadMode {
    DPAD,
    TOUCHPAD,
    POINTER,
    GAMEPAD,
}

enum class HapticCue {
    CLICK,
    HEAVY,
    CONFIRM,
}

/**
 * Unified remote input controller supporting D-Pad/Touchpad/Pointer/Gamepad mode toggling,
 * HDMI fixed-volume auto-gray detection, keyboard text injection, and haptic event cues.
 */
class RemoteKeyAndTouchpad(
    private val onHaptic: (HapticCue) -> Unit = {},
) {
    private val _mode = MutableStateFlow(InputPadMode.DPAD)
    val mode: StateFlow<InputPadMode> = _mode.asStateFlow()

    private val _fixedHdmiVolume = MutableStateFlow(false)
    val fixedHdmiVolume: StateFlow<Boolean> = _fixedHdmiVolume.asStateFlow()

    fun setMode(next: InputPadMode) {
        _mode.value = next
        onHaptic(HapticCue.CLICK)
    }

    fun toggleDpadTouchpad() {
        _mode.value = if (_mode.value == InputPadMode.DPAD) InputPadMode.TOUCHPAD else InputPadMode.DPAD
        onHaptic(HapticCue.CLICK)
    }

    fun syncNowPlaying(state: NowPlayingState) {
        _fixedHdmiVolume.value = state.fixedHdmiVolume
    }

    fun isVolumeControlsEnabled(): Boolean = !_fixedHdmiVolume.value

    suspend fun pressKey(transport: TvTransport, key: RemoteKey): Result<Unit> {
        if (_fixedHdmiVolume.value && key in VOLUME_KEYS) {
            return Result.failure(IllegalStateException("Volume is fixed by HDMI/receiver; adjust on your TV or soundbar."))
        }
        onHaptic(if (key == RemoteKey.DPAD_CENTER || key == RemoteKey.POWER) HapticCue.HEAVY else HapticCue.CLICK)
        return transport.sendKey(key)
    }

    suspend fun handleSwipeDelta(transport: TvTransport, dx: Float, dy: Float, thresholdPx: Float = 42f): Result<Unit>? {
        val key = when {
            kotlin.math.abs(dx) > kotlin.math.abs(dy) && kotlin.math.abs(dx) >= thresholdPx ->
                if (dx > 0f) RemoteKey.DPAD_RIGHT else RemoteKey.DPAD_LEFT
            kotlin.math.abs(dy) >= thresholdPx ->
                if (dy > 0f) RemoteKey.DPAD_DOWN else RemoteKey.DPAD_UP
            else -> return null
        }
        return pressKey(transport, key)
    }

    suspend fun sendPointerEvent(transport: TvTransport, event: PointerEvent): Result<Unit> {
        if (event is PointerEvent.Tap) onHaptic(HapticCue.CLICK)
        return transport.sendPointer(event)
    }

    suspend fun sendKeyboardText(transport: TvTransport, text: String): Result<Unit> {
        if (text.isEmpty()) return Result.success(Unit)
        onHaptic(HapticCue.CONFIRM)
        return transport.sendText(text)
    }

    companion object {
        private val VOLUME_KEYS = setOf(RemoteKey.VOLUME_UP, RemoteKey.VOLUME_DOWN, RemoteKey.VOLUME_MUTE)
    }
}
