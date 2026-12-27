// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import de.faserf.desktop.shell.Win32Ffm.allocateWideString
import de.faserf.desktop.shell.Win32Ffm.bind
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_LONG
import java.nio.file.Files
import java.nio.file.Path

/** Win32 DWM window corner rounding preferences (`DWMWA_WINDOW_CORNER_PREFERENCE`). */
enum class Win32WindowCorner(val nativeValue: Int) {
    DEFAULT(0),
    DO_NOT_ROUND(1),
    ROUND(2),
    ROUND_SMALL(3),
}

/** Win32 DWM system backdrop material (`DWMWA_SYSTEMBACKDROP_TYPE`, Windows 11 22H2+). */
enum class Win32BackdropType(val nativeValue: Int) {
    AUTO(0),
    NONE(1),
    MICA(2),
    ACRYLIC(3),
    MICA_ALT(4),
}

/**
 * JDK 25 FFM helpers for native Windows 11 DWM chrome and crisp `.ico` window icons.
 * All methods safely no-op (returning `false`) off Windows or when `hwnd == 0L`.
 */
object Win32DesktopChrome {
    private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
    private const val DWMWA_WINDOW_CORNER_PREFERENCE = 33
    private const val DWMWA_SYSTEMBACKDROP_TYPE = 38
    private const val WM_SETICON = 0x0080
    private const val ICON_SMALL = 0L
    private const val ICON_BIG = 1L
    private const val IMAGE_ICON = 1
    private const val LR_LOADFROMFILE = 0x00000010
    private const val SW_SHOW = 5
    private const val SW_RESTORE = 9

    private val dwmapi by lazy { Win32Ffm.loadLibraryOrNull("dwmapi") }
    private val user32 by lazy { Win32Ffm.loadLibraryOrNull("user32") }

    private val dwmSetWindowAttribute by lazy {
        dwmapi?.bind(
            "DwmSetWindowAttribute",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT),
        )
    }

    private val loadImageW by lazy {
        user32?.bind(
            "LoadImageW",
            FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT),
        )
    }

    private val sendMessageW by lazy {
        user32?.bind(
            "SendMessageW",
            FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_INT, JAVA_LONG, JAVA_LONG),
        )
    }

    private val showWindow by lazy {
        user32?.bind("ShowWindow", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT))
    }

    private val isIconic by lazy {
        user32?.bind("IsIconic", FunctionDescriptor.of(JAVA_INT, ADDRESS))
    }

    private val setForegroundWindow by lazy {
        user32?.bind("SetForegroundWindow", FunctionDescriptor.of(JAVA_INT, ADDRESS))
    }

    private fun setDwmIntAttribute(hwnd: Long, attribute: Int, value: Int): Boolean {
        if (!Win32Ffm.isWindowsOs() || hwnd == 0L) return false
        val fn = dwmSetWindowAttribute ?: return false
        return runCatching {
            Arena.ofConfined().use { arena ->
                val buf = arena.allocate(JAVA_INT)
                buf.set(JAVA_INT, 0L, value)
                val hr = fn.invokeExact(
                    MemorySegment.ofAddress(hwnd),
                    attribute,
                    buf,
                    JAVA_INT.byteSize().toInt(),
                ) as Int
                hr == 0
            }
        }.getOrDefault(false)
    }

    /** Enables or disables Windows 11 immersive dark title bar (`DWMWA_USE_IMMERSIVE_DARK_MODE`). */
    fun setImmersiveDarkMode(hwnd: Long, enabled: Boolean): Boolean =
        setDwmIntAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, if (enabled) 1 else 0)

    /** Sets Windows 11 rounded corner preference (`DWMWA_WINDOW_CORNER_PREFERENCE`). */
    fun setWindowCornerPreference(hwnd: Long, corner: Win32WindowCorner): Boolean =
        setDwmIntAttribute(hwnd, DWMWA_WINDOW_CORNER_PREFERENCE, corner.nativeValue)

    /** Sets Windows 11 DWM backdrop material such as Mica or Acrylic (`DWMWA_SYSTEMBACKDROP_TYPE`). */
    fun setSystemBackdrop(hwnd: Long, backdrop: Win32BackdropType): Boolean =
        setDwmIntAttribute(hwnd, DWMWA_SYSTEMBACKDROP_TYPE, backdrop.nativeValue)

    /** Applies dark mode, rounded corners, and backdrop in a single convenience call. */
    fun applyWindows11Chrome(
        hwnd: Long,
        darkMode: Boolean = true,
        corner: Win32WindowCorner = Win32WindowCorner.ROUND,
        backdrop: Win32BackdropType = Win32BackdropType.MICA,
    ): Boolean {
        if (!Win32Ffm.isWindowsOs() || hwnd == 0L) return false
        val darkOk = setImmersiveDarkMode(hwnd, darkMode)
        val cornerOk = setWindowCornerPreference(hwnd, corner)
        val backdropOk = setSystemBackdrop(hwnd, backdrop)
        return darkOk || cornerOk || backdropOk
    }

    /** Loads a multi-resolution `.ico` file and applies it to both `ICON_SMALL` and `ICON_BIG`. */
    fun setWindowIconFromIco(hwnd: Long, icoPath: Path): Boolean {
        if (!Win32Ffm.isWindowsOs() || hwnd == 0L || !Files.isRegularFile(icoPath)) return false
        val loadFn = loadImageW ?: return false
        val sendFn = sendMessageW ?: return false
        return runCatching {
            Arena.ofConfined().use { arena ->
                val pathStr = allocateWideString(arena, icoPath.toAbsolutePath().toString())
                val smallIcon = loadFn.invokeExact(
                    MemorySegment.NULL, pathStr, IMAGE_ICON, 32, 32, LR_LOADFROMFILE,
                ) as MemorySegment
                val bigIcon = loadFn.invokeExact(
                    MemorySegment.NULL, pathStr, IMAGE_ICON, 256, 256, LR_LOADFROMFILE,
                ) as MemorySegment
                val hwndSeg = MemorySegment.ofAddress(hwnd)
                var applied = false
                if (smallIcon.address() != 0L) {
                    sendFn.invokeExact(hwndSeg, WM_SETICON, ICON_SMALL, smallIcon.address()) as Long
                    applied = true
                }
                if (bigIcon.address() != 0L) {
                    sendFn.invokeExact(hwndSeg, WM_SETICON, ICON_BIG, bigIcon.address()) as Long
                    applied = true
                }
                applied
            }
        }.getOrDefault(false)
    }

    /** Restores (if minimized), shows, and brings [hwnd] to the foreground on Windows. */
    fun bringWindowToFront(hwnd: Long): Boolean {
        if (!Win32Ffm.isWindowsOs() || hwnd == 0L) return false
        val showFn = showWindow ?: return false
        val fgFn = setForegroundWindow ?: return false
        return runCatching {
            val seg = MemorySegment.ofAddress(hwnd)
            val iconic = isIconic?.let { (it.invokeExact(seg) as Int) != 0 } ?: false
            if (iconic) showFn.invokeExact(seg, SW_RESTORE) as Int
            showFn.invokeExact(seg, SW_SHOW) as Int
            (fgFn.invokeExact(seg) as Int) != 0
        }.getOrDefault(false)
    }
}
