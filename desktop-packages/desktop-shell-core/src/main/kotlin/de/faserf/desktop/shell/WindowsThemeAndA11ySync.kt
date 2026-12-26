// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT

/** Reactive snapshot of Windows 11 DWM accent color, theme, transparency & accessibility settings. */
data class WindowsSystemVisualState(
    val isDarkMode: Boolean = true,
    val accentColorArgb: Long = 0xFF38BDF8L,
    val transparencyEnabled: Boolean = true,
    val highContrastEnabled: Boolean = false,
    val reducedMotionEnabled: Boolean = false,
)

/**
 * Reads Windows 11 personalization & accessibility preferences via JDK 25 FFM (`advapi32`/`user32`).
 * Safe default snapshot is returned off Windows for Linux CI tests.
 */
object WindowsThemeAndA11ySync {
    private const val SPI_GETHIGHCONTRAST = 0x0042
    private const val SPI_GETCLIENTAREAANIMATION = 0x1042
    private const val HCF_HIGHCONTRASTON = 0x00000001
    private const val HKCU = 0x80000001L.toInt().toLong()
    private const val RRF_RT_REG_DWORD = 0x10

    private val _state = MutableStateFlow(WindowsSystemVisualState())
    val state: StateFlow<WindowsSystemVisualState> = _state.asStateFlow()

    /** Converts a Windows ABGR DWM AccentColor DWORD into standard ARGB (`0xFFRRGGBB`). */
    fun abgrDwordToArgb(abgr: Long): Long {
        val r = abgr and 0xFFL
        val g = (abgr shr 8) and 0xFFL
        val b = (abgr shr 16) and 0xFFL
        return (0xFFL shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Refreshes [state] from the OS and returns the updated snapshot. */
    fun refresh(): WindowsSystemVisualState {
        if (!Win32Ffm.isWindowsOs()) return _state.value
        val next = readWindowsSystemVisualState()
        _state.value = next
        return next
    }

    fun readWindowsSystemVisualState(): WindowsSystemVisualState {
        if (!Win32Ffm.isWindowsOs()) return WindowsSystemVisualState()
        val appsUseLight = readHkcuDword("Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "AppsUseLightTheme")
        val transparency = readHkcuDword("Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "EnableTransparency")
        val accentAbgr = readHkcuDword("Software\\Microsoft\\Windows\\DWM", "AccentColor")
        val highContrast = queryHighContrastEnabled()
        val animationsEnabled = queryClientAreaAnimationsEnabled()
        return WindowsSystemVisualState(
            isDarkMode = appsUseLight != 1L,
            accentColorArgb = if (accentAbgr != null) abgrDwordToArgb(accentAbgr) else 0xFF38BDF8L,
            transparencyEnabled = transparency != 0L,
            highContrastEnabled = highContrast,
            reducedMotionEnabled = !animationsEnabled,
        )
    }

    private fun readHkcuDword(key: String, valueName: String): Long? = runCatching {
        val advapi = Win32Ffm.loadLibraryOrNull("advapi32") ?: return null
        val fn = with(Win32Ffm) {
            advapi.bind("RegGetValueW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS))
        }
        Arena.ofConfined().use { arena ->
            val buf = arena.allocate(JAVA_INT)
            val size = arena.allocate(JAVA_INT).apply { set(JAVA_INT, 0L, 4) }
            val rc = fn.invokeExact(
                MemorySegment.ofAddress(HKCU),
                Win32Ffm.allocateWideString(arena, key),
                Win32Ffm.allocateWideString(arena, valueName),
                RRF_RT_REG_DWORD,
                MemorySegment.NULL,
                buf,
                size,
            ) as Int
            if (rc != 0) null else buf.get(JAVA_INT, 0L).toUInt().toLong()
        }
    }.getOrNull()

    private fun queryHighContrastEnabled(): Boolean = runCatching {
        val user32 = Win32Ffm.loadLibraryOrNull("user32") ?: return false
        val fn = with(Win32Ffm) {
            user32.bind("SystemParametersInfoW", FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT))
        }
        Arena.ofConfined().use { arena ->
            // HIGHCONTRASTW: cbSize(4), dwFlags(4), lpszDefaultScheme(8) = 16 bytes
            val hc = arena.allocate(16L, 8L)
            hc.set(JAVA_INT, 0L, 16)
            val ok = (fn.invokeExact(SPI_GETHIGHCONTRAST, 16, hc, 0) as Int) != 0
            ok && (hc.get(JAVA_INT, 4L) and HCF_HIGHCONTRASTON) != 0
        }
    }.getOrDefault(false)

    private fun queryClientAreaAnimationsEnabled(): Boolean = runCatching {
        val user32 = Win32Ffm.loadLibraryOrNull("user32") ?: return true
        val fn = with(Win32Ffm) {
            user32.bind("SystemParametersInfoW", FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT))
        }
        Arena.ofConfined().use { arena ->
            val enabled = arena.allocate(JAVA_INT)
            val ok = (fn.invokeExact(SPI_GETCLIENTAREAANIMATION, 0, enabled, 0) as Int) != 0
            !ok || enabled.get(JAVA_INT, 0L) != 0
        }
    }.getOrDefault(true)
}
