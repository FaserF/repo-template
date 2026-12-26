// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import de.faserf.desktop.windows.WindowsFfm.bind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.util.concurrent.ConcurrentHashMap

/** Snapshot of Windows AC/Battery and Battery Saver status (`GetSystemPowerStatus`). */
data class WindowsPowerState(
    val onAcPower: Boolean = true,
    val batteryPercent: Int = 100,
    val batterySaverActive: Boolean = false,
    val hasBattery: Boolean = false,
)

/** Session lock/unlock event emitted by `WTSRegisterSessionNotification` or test hooks. */
enum class WindowsSessionEvent { LOCK, UNLOCK, REMOTE_CONNECT, REMOTE_DISCONNECT }

/**
 * Windows OS Lifecycle bridge:
 * - Reference-counted Wake Lock (`kernel32.dll` `SetThreadExecutionState`)
 * - AC / Battery / Battery Saver polling (`kernel32.dll` `GetSystemPowerStatus`)
 * - Session Lock/Unlock event dispatch (`WTS_SESSION_LOCK` / `WTS_SESSION_UNLOCK`)
 */
class WindowsLifecycleBridge(
    private val isWindowsOverride: Boolean? = null,
    private val executionStateHook: ((Int) -> Unit)? = null,
) : Closeable {
    private val isWindows: Boolean get() = isWindowsOverride ?: WindowsFfm.isWindowsOs()
    private val wakeReasons = ConcurrentHashMap.newKeySet<String>()
    private val displayReasons = ConcurrentHashMap.newKeySet<String>()
    private val sessionListeners = ConcurrentHashMap.newKeySet<(WindowsSessionEvent) -> Unit>()
    private val _powerState = MutableStateFlow(WindowsPowerState())
    val powerState: StateFlow<WindowsPowerState> = _powerState.asStateFlow()
    private val _sessionLocked = MutableStateFlow(false)
    val sessionLocked: StateFlow<Boolean> = _sessionLocked.asStateFlow()

    private val kernel32 by lazy { if (isWindows) WindowsFfm.loadLibraryOrNull("kernel32") else null }
    private val setThreadExecutionState by lazy {
        kernel32?.bind("SetThreadExecutionState", FunctionDescriptor.of(JAVA_INT, JAVA_INT))
    }
    private val getSystemPowerStatus by lazy {
        kernel32?.bind("GetSystemPowerStatus", FunctionDescriptor.of(JAVA_INT, java.lang.foreign.ValueLayout.ADDRESS))
    }

    /** Acquires a ref-counted Wake Lock preventing sleep (and optionally display off). */
    fun acquireWakeLock(reason: String, keepDisplayOn: Boolean = false): Int {
        val key = reason.trim().ifEmpty { "default" }
        wakeReasons.add(key)
        if (keepDisplayOn) displayReasons.add(key)
        applyExecutionState()
        return wakeReasons.size
    }

    /** Releases a previously acquired Wake Lock reason. */
    fun releaseWakeLock(reason: String): Int {
        val key = reason.trim().ifEmpty { "default" }
        wakeReasons.remove(key)
        displayReasons.remove(key)
        applyExecutionState()
        return wakeReasons.size
    }

    fun activeWakeLockReasons(): Set<String> = wakeReasons.toSet()

    fun currentExecutionFlags(): Int {
        if (wakeReasons.isEmpty()) return ES_CONTINUOUS
        var flags = ES_CONTINUOUS or ES_SYSTEM_REQUIRED
        if (displayReasons.isNotEmpty()) flags = flags or ES_DISPLAY_REQUIRED
        return flags
    }

    /** Refreshes AC/Battery/Battery Saver state from `GetSystemPowerStatus`. */
    fun refreshPowerState(): WindowsPowerState {
        if (!isWindows) return _powerState.value
        val fn = getSystemPowerStatus ?: return _powerState.value
        val next = runCatching {
            Arena.ofConfined().use { arena ->
                // SYSTEM_POWER_STATUS: ACLineStatus(1), BatteryFlag(1), BatteryLifePercent(1), SystemStatusFlag(1), BatteryLifeTime(4), BatteryFullLifeTime(4)
                val seg = arena.allocate(12L, 4L)
                val ok = (fn.invokeExact(seg) as Int) != 0
                if (!ok) return@use _powerState.value
                val ac = seg.get(JAVA_BYTE, 0L).toInt() and 0xFF
                val flag = seg.get(JAVA_BYTE, 1L).toInt() and 0xFF
                val pct = seg.get(JAVA_BYTE, 2L).toInt() and 0xFF
                val saver = seg.get(JAVA_BYTE, 3L).toInt() and 0xFF
                WindowsPowerState(
                    onAcPower = ac != 0,
                    batteryPercent = if (pct in 0..100) pct else 100,
                    batterySaverActive = saver == 1,
                    hasBattery = (flag and 0x80) == 0 && flag != 0xFF,
                )
            }
        }.getOrDefault(_powerState.value)
        _powerState.value = next
        return next
    }

    /** Registers a callback invoked on session lock/unlock transitions. */
    fun addSessionListener(listener: (WindowsSessionEvent) -> Unit) {
        sessionListeners.add(listener)
    }

    fun removeSessionListener(listener: (WindowsSessionEvent) -> Unit) {
        sessionListeners.remove(listener)
    }

    /** Dispatches a Win32 `WM_WTSSESSION_CHANGE` event code to registered listeners. */
    fun onSessionChangeCode(wtsEventCode: Int) {
        val event = when (wtsEventCode) {
            WTS_SESSION_LOCK -> {
                _sessionLocked.value = true
                WindowsSessionEvent.LOCK
            }
            WTS_SESSION_UNLOCK -> {
                _sessionLocked.value = false
                WindowsSessionEvent.UNLOCK
            }
            WTS_REMOTE_CONNECT -> WindowsSessionEvent.REMOTE_CONNECT
            WTS_REMOTE_DISCONNECT -> WindowsSessionEvent.REMOTE_DISCONNECT
            else -> return
        }
        sessionListeners.forEach { runCatching { it(event) } }
    }

    private fun applyExecutionState() {
        val flags = currentExecutionFlags()
        executionStateHook?.invoke(flags)
        if (!isWindows) return
        runCatching { setThreadExecutionState?.invokeExact(flags) }
    }

    override fun close() {
        wakeReasons.clear()
        displayReasons.clear()
        sessionListeners.clear()
        applyExecutionState()
    }

    companion object {
        const val ES_CONTINUOUS = 0x80000000.toInt()
        const val ES_SYSTEM_REQUIRED = 0x00000001
        const val ES_DISPLAY_REQUIRED = 0x00000002
        const val WTS_REMOTE_CONNECT = 0x3
        const val WTS_REMOTE_DISCONNECT = 0x4
        const val WTS_SESSION_LOCK = 0x7
        const val WTS_SESSION_UNLOCK = 0x8
    }
}
