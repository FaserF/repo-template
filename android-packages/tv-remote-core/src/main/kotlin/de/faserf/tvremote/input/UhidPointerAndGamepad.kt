// SPDX-License-Identifier: MIT
package de.faserf.tvremote.input

import de.faserf.tvremote.transport.GamepadEvent
import de.faserf.tvremote.transport.PointerEvent
import de.faserf.tvremote.transport.RemoteKey
import de.faserf.tvremote.transport.TvTransport

data class GamepadButtonSpec(
    val key: RemoteKey,
    val label: String,
    val cluster: String,
)

/**
 * Virtual UHID-compatible mouse pointer delta normalizer (drag, tap, 2-finger scroll)
 * and classic landscape Nintendo-style gamepad layout controller.
 */
class UhidPointerAndGamepad(
    var sensitivity: Float = 1.4f,
    var scrollSensitivity: Float = 1.2f,
) {
    fun normalizeMove(rawDx: Float, rawDy: Float): PointerEvent.Move =
        PointerEvent.Move(dx = rawDx * sensitivity, dy = rawDy * sensitivity)

    fun normalizeTwoFingerScroll(rawDx: Float, rawDy: Float): PointerEvent.Scroll =
        PointerEvent.Scroll(dx = rawDx * scrollSensitivity, dy = rawDy * scrollSensitivity)

    suspend fun onPointerDrag(transport: TvTransport, dx: Float, dy: Float): Result<Unit> =
        transport.sendPointer(normalizeMove(dx, dy))

    suspend fun onPointerTap(transport: TvTransport, x: Float = -1f, y: Float = -1f): Result<Unit> =
        transport.sendPointer(PointerEvent.Tap(x, y))

    suspend fun onTwoFingerScroll(transport: TvTransport, dx: Float, dy: Float): Result<Unit> =
        transport.sendPointer(normalizeTwoFingerScroll(dx, dy))

    suspend fun onGamepadButton(transport: TvTransport, key: RemoteKey, pressed: Boolean): Result<Unit> =
        transport.sendGamepad(GamepadEvent(key = key, pressed = pressed))

    companion object {
        val NINTENDO_LAYOUT_BUTTONS: List<GamepadButtonSpec> = listOf(
            GamepadButtonSpec(RemoteKey.BUTTON_L1, "L", "shoulder"),
            GamepadButtonSpec(RemoteKey.BUTTON_R1, "R", "shoulder"),
            GamepadButtonSpec(RemoteKey.DPAD_UP, "▲", "dpad"),
            GamepadButtonSpec(RemoteKey.DPAD_DOWN, "▼", "dpad"),
            GamepadButtonSpec(RemoteKey.DPAD_LEFT, "◀", "dpad"),
            GamepadButtonSpec(RemoteKey.DPAD_RIGHT, "▶", "dpad"),
            GamepadButtonSpec(RemoteKey.BUTTON_SELECT, "SEL", "center"),
            GamepadButtonSpec(RemoteKey.BUTTON_START, "START", "center"),
            GamepadButtonSpec(RemoteKey.BUTTON_X, "X", "face"),
            GamepadButtonSpec(RemoteKey.BUTTON_Y, "Y", "face"),
            GamepadButtonSpec(RemoteKey.BUTTON_A, "A", "face"),
            GamepadButtonSpec(RemoteKey.BUTTON_B, "B", "face"),
        )
    }
}
