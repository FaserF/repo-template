// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import de.faserf.desktop.shell.Win32Ffm.bind
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_LONG

/** Lightweight screen rectangle in virtual desktop coordinates. */
data class MonitorRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val isPrimary: Boolean = false,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val origin: Pair<Int, Int> get() = left to top
}

/** Platform-neutral target monitor resolution strategy (mirrors `de.faserf.tvshell.FullscreenMonitorTarget`). */
enum class MonitorTargetMode {
    CURRENT,
    PRIMARY,
    REMEMBERED,
    ;

    companion object {
        fun fromWire(raw: String?): MonitorTargetMode = when (raw?.trim()?.lowercase()) {
            "primary", "main" -> PRIMARY
            "remembered", "saved", "last" -> REMEMBERED
            else -> CURRENT
        }
    }
}

/**
 * Keeps the Windows display & system awake while in TV Big Picture or Cast-Only mode.
 * Safely no-ops (returning `false`) off Windows.
 */
object Win32DisplayAwake {
    private const val ES_CONTINUOUS = 0x80000000.toInt()
    private const val ES_SYSTEM_REQUIRED = 0x00000001
    private const val ES_DISPLAY_REQUIRED = 0x00000002

    private val kernel32 by lazy { Win32Ffm.loadLibraryOrNull("kernel32") }
    private val setThreadExecutionState by lazy {
        kernel32?.bind(
            "SetThreadExecutionState",
            FunctionDescriptor.of(JAVA_INT, JAVA_INT),
        )
    }

    @Volatile
    private var lastRequestedAwake: Boolean = false

    fun isAwakeRequested(): Boolean = lastRequestedAwake

    fun setKeepDisplayAwake(enabled: Boolean): Boolean {
        lastRequestedAwake = enabled
        if (!Win32Ffm.isWindowsOs()) return false
        val fn = setThreadExecutionState ?: return false
        val flags = if (enabled) {
            ES_CONTINUOUS or ES_SYSTEM_REQUIRED or ES_DISPLAY_REQUIRED
        } else {
            ES_CONTINUOUS
        }
        return runCatching {
            val prev = fn.invokeExact(flags) as Int
            prev != 0
        }.getOrDefault(false)
    }
}

/**
 * JDK 25 FFM helper for resolving & moving a Win32 window to the chosen target monitor
 * before entering fullscreen. All Win32 calls safely no-op off Windows.
 */
object Win32MonitorSelector {
    private const val MONITOR_DEFAULTTOPRIMARY = 1
    private const val MONITOR_DEFAULTTONEAREST = 2
    private const val SWP_NOSIZE = 0x0001
    private const val SWP_NOZORDER = 0x0004
    private const val SWP_NOACTIVATE = 0x0010
    private const val MONITORINFO_SIZE = 40
    private const val MONITORINFOF_PRIMARY = 1

    private val user32 by lazy { Win32Ffm.loadLibraryOrNull("user32") }

    private val monitorFromPoint by lazy {
        user32?.bind(
            "MonitorFromPoint",
            FunctionDescriptor.of(ADDRESS, JAVA_LONG, JAVA_INT),
        )
    }

    private val monitorFromWindow by lazy {
        user32?.bind(
            "MonitorFromWindow",
            FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT),
        )
    }

    private val getMonitorInfoW by lazy {
        user32?.bind(
            "GetMonitorInfoW",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS),
        )
    }

    private val getWindowRect by lazy {
        user32?.bind(
            "GetWindowRect",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS),
        )
    }

    private val setWindowPos by lazy {
        user32?.bind(
            "SetWindowPos",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT),
        )
    }

    /**
     * Pure Kotlin target-position resolver for unit testing across platforms.
     * Returns `(left, top)` of the target monitor, or `null` to leave the window on its current monitor.
     */
    fun resolveTargetMonitorPosition(
        mode: MonitorTargetMode,
        primaryRect: MonitorRect?,
        currentRect: MonitorRect?,
        rememberedRect: MonitorRect?,
    ): Pair<Int, Int>? = when (mode) {
        MonitorTargetMode.CURRENT -> null
        MonitorTargetMode.PRIMARY -> primaryRect?.origin
        MonitorTargetMode.REMEMBERED -> rememberedRect?.origin ?: primaryRect?.origin ?: currentRect?.origin
    }

    fun packPoint(x: Int, y: Int): Long =
        (x.toLong() and 0xFFFFFFFFL) or (y.toLong() shl 32)

    fun queryMonitorRectForPoint(x: Int, y: Int, defaultToPrimary: Boolean = false): MonitorRect? {
        if (!Win32Ffm.isWindowsOs()) return null
        val monFn = monitorFromPoint ?: return null
        val flags = if (defaultToPrimary) MONITOR_DEFAULTTOPRIMARY else MONITOR_DEFAULTTONEAREST
        return runCatching {
            val hMonitor = monFn.invokeExact(packPoint(x, y), flags) as MemorySegment
            readMonitorInfo(hMonitor)
        }.getOrNull()
    }

    fun queryPrimaryMonitorRect(): MonitorRect? = queryMonitorRectForPoint(0, 0, defaultToPrimary = true)

    fun queryMonitorRectForWindow(hwnd: Long): MonitorRect? {
        if (!Win32Ffm.isWindowsOs() || hwnd == 0L) return null
        val monFn = monitorFromWindow ?: return null
        return runCatching {
            val hMonitor = monFn.invokeExact(MemorySegment.ofAddress(hwnd), MONITOR_DEFAULTTONEAREST) as MemorySegment
            readMonitorInfo(hMonitor)
        }.getOrNull()
    }

    fun queryWindowOrigin(hwnd: Long): Pair<Int, Int>? {
        if (!Win32Ffm.isWindowsOs() || hwnd == 0L) return null
        val fn = getWindowRect ?: return null
        return runCatching {
            Arena.ofConfined().use { arena ->
                val rect = arena.allocate(16L, 4L)
                val ok = (fn.invokeExact(MemorySegment.ofAddress(hwnd), rect) as Int) != 0
                if (!ok) null else rect.get(JAVA_INT, 0L) to rect.get(JAVA_INT, 4L)
            }
        }.getOrNull()
    }

    fun moveWindowToTargetMonitor(
        hwnd: Long,
        mode: MonitorTargetMode,
        rememberedPoint: Pair<Int, Int>? = null,
    ): Boolean {
        if (!Win32Ffm.isWindowsOs() || hwnd == 0L || mode == MonitorTargetMode.CURRENT) return false
        val primary = queryPrimaryMonitorRect()
        val current = queryMonitorRectForWindow(hwnd)
        val remembered = rememberedPoint?.let { (rx, ry) -> queryMonitorRectForPoint(rx, ry) }
        val target = resolveTargetMonitorPosition(mode, primary, current, remembered) ?: return false
        val fn = setWindowPos ?: return false
        return runCatching {
            (fn.invokeExact(
                MemorySegment.ofAddress(hwnd),
                MemorySegment.NULL,
                target.first,
                target.second,
                0,
                0,
                SWP_NOSIZE or SWP_NOZORDER or SWP_NOACTIVATE,
            ) as Int) != 0
        }.getOrDefault(false)
    }

    private fun readMonitorInfo(hMonitor: MemorySegment): MonitorRect? {
        if (hMonitor.address() == 0L) return null
        val infoFn = getMonitorInfoW ?: return null
        return Arena.ofConfined().use { arena ->
            val info = arena.allocate(MONITORINFO_SIZE.toLong(), 4L)
            info.set(JAVA_INT, 0L, MONITORINFO_SIZE)
            val ok = (infoFn.invokeExact(hMonitor, info) as Int) != 0
            if (!ok) return@use null
            val left = info.get(JAVA_INT, 4L)
            val top = info.get(JAVA_INT, 8L)
            val right = info.get(JAVA_INT, 12L)
            val bottom = info.get(JAVA_INT, 16L)
            val flags = info.get(JAVA_INT, 36L)
            MonitorRect(left, top, right, bottom, isPrimary = (flags and MONITORINFOF_PRIMARY) != 0)
        }
    }
}
