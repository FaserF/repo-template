// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import de.faserf.desktop.windows.WindowsFfm.bind
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_SHORT

enum class GamepadButton {
    DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT,
    LEFT_SHOULDER, RIGHT_SHOULDER, START, BACK, A, B, X, Y,
}

enum class GamepadMediaCommand {
    NAV_UP, NAV_DOWN, NAV_LEFT, NAV_RIGHT,
    SELECT, BACK, CONTEXT_MENU, PLAY_PAUSE,
    PREV_TAB, NEXT_TAB, SEEK_BACKWARD, SEEK_FORWARD,
}

interface GamepadSource : AutoCloseable {
    fun resume()
    fun pause()
    override fun close() = pause()
}

interface GamepadEvents {
    fun button(button: GamepadButton, down: Boolean)
    fun stick(x: Float, y: Float)
    fun disconnected()
}

data class XInputState(val buttons: Int, val thumbX: Short, val thumbY: Short)

fun interface XInputReader {
    fun state(slot: Int): XInputState?
}

/** Pure JDK 25 FFM Windows XInput controller poller (`xinput1_4.dll`, ~60 Hz). */
class XInputGamepads(
    private val events: GamepadEvents,
    private val reader: XInputReader = XInputFfm,
) : GamepadSource {
    @Volatile private var thread: Thread? = null

    @Synchronized
    override fun resume() {
        if (thread != null) return
        val poller = Thread(::poll, "xinput").apply { isDaemon = true }
        thread = poller
        poller.start()
    }

    @Synchronized
    override fun pause() {
        val running = thread ?: return
        thread = null
        running.interrupt()
    }

    private fun poll() {
        val me = Thread.currentThread()
        val last = arrayOfNulls<XInputState>(SLOTS)
        for (slot in 0 until SLOTS) last[slot] = reader.state(slot)
        var tick = 0
        while (thread === me) {
            try { Thread.sleep(POLL_MILLIS) } catch (_: InterruptedException) { return }
            tick++
            for (slot in 0 until SLOTS) {
                val before = last[slot]
                if (before == null && tick % EMPTY_SLOT_TICKS != 0) continue
                val now = reader.state(slot)
                if (thread !== me) return
                when {
                    now == null -> if (before != null) events.disconnected()
                    before == null -> Unit
                    else -> now.changesFrom(before, events)
                }
                last[slot] = now
            }
        }
    }

    companion object {
        private const val SLOTS = 4
        private const val POLL_MILLIS = 16L
        private const val EMPTY_SLOT_TICKS = 60

        fun toMediaCommand(button: GamepadButton): GamepadMediaCommand = when (button) {
            GamepadButton.DPAD_UP -> GamepadMediaCommand.NAV_UP
            GamepadButton.DPAD_DOWN -> GamepadMediaCommand.NAV_DOWN
            GamepadButton.DPAD_LEFT -> GamepadMediaCommand.NAV_LEFT
            GamepadButton.DPAD_RIGHT -> GamepadMediaCommand.NAV_RIGHT
            GamepadButton.A -> GamepadMediaCommand.SELECT
            GamepadButton.B -> GamepadMediaCommand.BACK
            GamepadButton.X -> GamepadMediaCommand.CONTEXT_MENU
            GamepadButton.Y -> GamepadMediaCommand.PLAY_PAUSE
            GamepadButton.START -> GamepadMediaCommand.PLAY_PAUSE
            GamepadButton.BACK -> GamepadMediaCommand.BACK
            GamepadButton.LEFT_SHOULDER -> GamepadMediaCommand.PREV_TAB
            GamepadButton.RIGHT_SHOULDER -> GamepadMediaCommand.NEXT_TAB
        }
    }
}

fun XInputState.changesFrom(before: XInputState, events: GamepadEvents) {
    for ((mask, button) in XINPUT_BUTTONS) {
        val down = (buttons and mask) != 0
        if (down != ((before.buttons and mask) != 0)) events.button(button, down)
    }
    if (thumbX != before.thumbX || thumbY != before.thumbY) {
        events.stick((thumbX / 32767f).coerceIn(-1f, 1f), -(thumbY / 32767f).coerceIn(-1f, 1f))
    }
}

private val XINPUT_BUTTONS = listOf(
    0x0001 to GamepadButton.DPAD_UP, 0x0002 to GamepadButton.DPAD_DOWN,
    0x0004 to GamepadButton.DPAD_LEFT, 0x0008 to GamepadButton.DPAD_RIGHT,
    0x0010 to GamepadButton.START, 0x0020 to GamepadButton.BACK,
    0x0100 to GamepadButton.LEFT_SHOULDER, 0x0200 to GamepadButton.RIGHT_SHOULDER,
    0x1000 to GamepadButton.A, 0x2000 to GamepadButton.B,
    0x4000 to GamepadButton.X, 0x8000 to GamepadButton.Y,
)

private object XInputFfm : XInputReader {
    private const val ERROR_DEVICE_NOT_CONNECTED = 1167
    private val lib by lazy { WindowsFfm.loadLibraryOrNull("xinput1_4") }
    private val xInputGetState by lazy {
        lib?.bind("XInputGetState", FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS))
    }

    override fun state(slot: Int): XInputState? {
        val fn = xInputGetState ?: return null
        return Arena.ofConfined().use { arena ->
            val buf = arena.allocate(16L, 4L)
            val rc = fn.invokeExact(slot, buf) as Int
            if (rc == ERROR_DEVICE_NOT_CONNECTED || rc != 0) return@use null
            XInputState(
                buttons = buf.get(JAVA_SHORT, 4L).toInt() and 0xFFFF,
                thumbX = buf.get(JAVA_SHORT, 8L),
                thumbY = buf.get(JAVA_SHORT, 10L),
            )
        }
    }
}
