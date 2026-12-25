// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import de.faserf.desktop.windows.WindowsFfm.allocateWideString
import de.faserf.desktop.windows.WindowsFfm.bind
import de.faserf.desktop.windows.WindowsFfm.readWideString
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_SHORT

/**
 * Pure JDK 25 FFM Windows display mode & HDR control (`user32.dll`).
 * Safe no-op off Windows.
 */
class WindowsDisplay(val device: String) {
    data class Mode(val width: Int, val height: Int, val frequency: Int, val refreshHz: Double)
    data class Hdr(val supported: Boolean, val enabled: Boolean)
    private class Target(val adapterLow: Int, val adapterHigh: Int, val id: Int, val refreshHz: Double?)

    fun currentMode(): Mode? {
        val fn = enumDisplaySettingsExW ?: return null
        return Arena.ofConfined().use { arena ->
            val devMode = allocDevMode(arena)
            if ((fn.invokeExact(allocateWideString(arena, device), ENUM_CURRENT_SETTINGS, devMode, 0) as Int) == 0) return@use null
            val freq = devMode.get(JAVA_INT, DM_FREQUENCY)
            Mode(devMode.get(JAVA_INT, DM_WIDTH), devMode.get(JAVA_INT, DM_HEIGHT), freq, target()?.refreshHz ?: refreshOf(freq))
        }
    }

    fun modes(): List<Mode> {
        val fn = enumDisplaySettingsExW ?: return emptyList()
        val current = currentMode() ?: return emptyList()
        return Arena.ofConfined().use { arena ->
            val name = allocateWideString(arena, device)
            val devMode = allocDevMode(arena)
            val frequencies = sortedSetOf<Int>()
            var i = 0
            while ((fn.invokeExact(name, i++, devMode, 0) as Int) != 0) {
                val progressive = (devMode.get(JAVA_INT, DM_DISPLAY_FLAGS) and DM_INTERLACED) == 0
                if (progressive && devMode.get(JAVA_INT, DM_WIDTH) == current.width && devMode.get(JAVA_INT, DM_HEIGHT) == current.height) {
                    frequencies += devMode.get(JAVA_INT, DM_FREQUENCY)
                }
                devMode.fill(0)
                devMode.set(JAVA_SHORT, DM_SIZE, DEVMODE_BYTES.toShort())
            }
            frequencies.filter { it > 1 }.map { f ->
                if (f == current.frequency) current else Mode(current.width, current.height, f, refreshOf(f))
            }
        }
    }

    fun setMode(mode: Mode): Boolean {
        val enumFn = enumDisplaySettingsExW ?: return false
        val changeFn = changeDisplaySettingsExW ?: return false
        return Arena.ofConfined().use { arena ->
            val name = allocateWideString(arena, device)
            val devMode = allocDevMode(arena).apply {
                set(JAVA_INT, DM_FIELDS, DM_PELSWIDTH or DM_PELSHEIGHT or DM_DISPLAYFREQUENCY)
                set(JAVA_INT, DM_WIDTH, mode.width)
                set(JAVA_INT, DM_HEIGHT, mode.height)
                set(JAVA_INT, DM_FREQUENCY, mode.frequency)
            }
            if (mode.frequency in REGISTRY_RATES) {
                val reg = allocDevMode(arena)
                if ((enumFn.invokeExact(name, ENUM_REGISTRY_SETTINGS, reg, 0) as Int) != 0 &&
                    (changeFn.invokeExact(name, devMode, MemorySegment.NULL, CDS_UPDATEREGISTRY or CDS_NORESET, MemorySegment.NULL) as Int) == DISP_CHANGE_SUCCESSFUL
                ) {
                    val changed = (changeFn.invokeExact(name, MemorySegment.NULL, MemorySegment.NULL, CDS_FULLSCREEN, MemorySegment.NULL) as Int) == DISP_CHANGE_SUCCESSFUL
                    reg.set(JAVA_INT, DM_FIELDS, DM_PELSWIDTH or DM_PELSHEIGHT or DM_DISPLAYFREQUENCY or DM_DISPLAYFLAGS)
                    changeFn.invokeExact(name, reg, MemorySegment.NULL, CDS_UPDATEREGISTRY or CDS_NORESET, MemorySegment.NULL) as Int
                    if (changed) return@use true
                }
            }
            (changeFn.invokeExact(name, devMode, MemorySegment.NULL, CDS_FULLSCREEN, MemorySegment.NULL) as Int) == DISP_CHANGE_SUCCESSFUL
        }
    }

    fun restoreMode(): Boolean {
        val setCfg = setDisplayConfig ?: return false
        if ((setCfg.invokeExact(0, MemorySegment.NULL, 0, MemorySegment.NULL, SDC_APPLY or SDC_USE_DATABASE_CURRENT) as Int) == 0) return true
        val changeFn = changeDisplaySettingsExW ?: return false
        return Arena.ofConfined().use { arena ->
            (changeFn.invokeExact(allocateWideString(arena, device), MemorySegment.NULL, MemorySegment.NULL, 0, MemorySegment.NULL) as Int) == DISP_CHANGE_SUCCESSFUL
        }
    }

    fun restoreMode(width: Int, height: Int, frequency: Int): Boolean {
        if (restoreMode()) {
            val cur = currentMode()
            if (cur != null && cur.width == width && cur.height == height && cur.frequency == frequency) return true
        }
        return setMode(Mode(width, height, frequency, refreshOf(frequency)))
    }

    fun isPresent(): Boolean {
        val fn = enumDisplaySettingsExW ?: return false
        return Arena.ofConfined().use { arena ->
            (fn.invokeExact(allocateWideString(arena, device), ENUM_CURRENT_SETTINGS, allocDevMode(arena), 0) as Int) != 0
        }
    }

    fun hdr(): Hdr? {
        val getFn = displayConfigGetDeviceInfo ?: return null
        val target = target() ?: return null
        return Arena.ofConfined().use { arena ->
            val info = header(arena, GET_ADVANCED_COLOR_INFO_2, 36, target)
            if ((getFn.invokeExact(info) as Int) == 0) {
                return@use Hdr((info.get(JAVA_INT, 20L) and 0x10) != 0, info.get(JAVA_INT, 32L) == ADVANCED_COLOR_MODE_HDR)
            }
            val legacy = header(arena, GET_ADVANCED_COLOR_INFO, 32, target)
            if ((getFn.invokeExact(legacy) as Int) != 0) return@use null
            val v = legacy.get(JAVA_INT, 20L)
            val sup = (v and 0x1) != 0 && (v and 0x4) == 0
            Hdr(sup, sup && (v and 0x2) != 0)
        }
    }

    fun setHdr(enabled: Boolean): Boolean {
        val setFn = displayConfigSetDeviceInfo ?: return false
        val target = target() ?: return false
        val sent = Arena.ofConfined().use { arena ->
            val state = header(arena, SET_HDR_STATE, 24, target).apply { set(JAVA_INT, 20L, if (enabled) 1 else 0) }
            (setFn.invokeExact(state) as Int) == 0 || run {
                val legacy = header(arena, SET_ADVANCED_COLOR_STATE, 24, target).apply { set(JAVA_INT, 20L, if (enabled) 1 else 0) }
                (setFn.invokeExact(legacy) as Int) == 0
            }
        }
        if (!sent) return false
        val deadline = System.nanoTime() + HDR_WAIT_NANOS
        while (System.nanoTime() < deadline) {
            if (hdr()?.enabled == enabled) return true
            Thread.sleep(100)
        }
        return false
    }

    fun sdrWhiteNits(): Double? {
        val getFn = displayConfigGetDeviceInfo ?: return null
        val target = target() ?: return null
        return Arena.ofConfined().use { arena ->
            val level = header(arena, GET_SDR_WHITE_LEVEL, 24, target)
            if ((getFn.invokeExact(level) as Int) != 0) null else level.get(JAVA_INT, 20L).toUInt().toDouble() * 80.0 / 1000.0
        }
    }

    private fun target(): Target? {
        val sizeFn = getDisplayConfigBufferSizes ?: return null
        val queryFn = queryDisplayConfig ?: return null
        val getFn = displayConfigGetDeviceInfo ?: return null
        return Arena.ofConfined().use { arena ->
            val pathCount = arena.allocate(JAVA_INT)
            val modeCount = arena.allocate(JAVA_INT)
            if ((sizeFn.invokeExact(QDC_ONLY_ACTIVE_PATHS, pathCount, modeCount) as Int) != 0) return@use null
            val pCount = pathCount.get(JAVA_INT, 0L)
            val mCount = modeCount.get(JAVA_INT, 0L)
            if (pCount <= 0 || mCount <= 0) return@use null
            val paths = arena.allocate(PATH_BYTES * pCount, 4L)
            val modes = arena.allocate(MODE_BYTES * mCount, 4L)
            if ((queryFn.invokeExact(QDC_ONLY_ACTIVE_PATHS, pathCount, paths, modeCount, modes, MemorySegment.NULL) as Int) != 0) return@use null
            for (i in 0 until pCount) {
                val off = i * PATH_BYTES
                val src = arena.allocate(84L, 4L)
                src.set(JAVA_INT, 0L, GET_SOURCE_NAME); src.set(JAVA_INT, 4L, 84)
                src.set(JAVA_INT, 8L, paths.get(JAVA_INT, off))
                src.set(JAVA_INT, 12L, paths.get(JAVA_INT, off + 4))
                src.set(JAVA_INT, 16L, paths.get(JAVA_INT, off + 8))
                if ((getFn.invokeExact(src) as Int) != 0) continue
                if (!readWideString(src, 20L, 32).equals(device, ignoreCase = true)) continue
                val num = paths.get(JAVA_INT, off + 48).toUInt().toDouble()
                val den = paths.get(JAVA_INT, off + 52).toUInt().toDouble()
                return@use Target(paths.get(JAVA_INT, off + 20), paths.get(JAVA_INT, off + 24), paths.get(JAVA_INT, off + 28), if (den > 0) num / den else null)
            }
            null
        }
    }

    private fun header(arena: Arena, type: Int, size: Int, target: Target): MemorySegment =
        arena.allocate(size.toLong(), 4L).apply {
            set(JAVA_INT, 0L, type); set(JAVA_INT, 4L, size)
            set(JAVA_INT, 8L, target.adapterLow); set(JAVA_INT, 12L, target.adapterHigh); set(JAVA_INT, 16L, target.id)
        }

    companion object {
        private const val DEVMODE_BYTES = 220
        private const val DM_SIZE = 68L; private const val DM_FIELDS = 72L
        private const val DM_WIDTH = 172L; private const val DM_HEIGHT = 176L
        private const val DM_DISPLAY_FLAGS = 180L; private const val DM_FREQUENCY = 184L
        private const val DM_PELSWIDTH = 0x80000; private const val DM_PELSHEIGHT = 0x100000
        private const val DM_DISPLAYFREQUENCY = 0x400000; private const val DM_DISPLAYFLAGS = 0x200000
        private const val DM_INTERLACED = 0x2; private const val ENUM_CURRENT_SETTINGS = -1
        private const val ENUM_REGISTRY_SETTINGS = -2; private const val CDS_UPDATEREGISTRY = 0x1
        private const val CDS_FULLSCREEN = 0x4; private const val CDS_NORESET = 0x10000000
        private const val DISP_CHANGE_SUCCESSFUL = 0; private const val SDC_APPLY = 0x80
        private const val SDC_USE_DATABASE_CURRENT = 0xF; private const val ADVANCED_COLOR_MODE_HDR = 2
        private const val PATH_BYTES = 72L; private const val MODE_BYTES = 64L
        private const val QDC_ONLY_ACTIVE_PATHS = 2; private const val GET_SOURCE_NAME = 1
        private const val GET_ADVANCED_COLOR_INFO = 9; private const val SET_ADVANCED_COLOR_STATE = 10
        private const val GET_SDR_WHITE_LEVEL = 11; private const val GET_ADVANCED_COLOR_INFO_2 = 15
        private const val SET_HDR_STATE = 16; private const val MONITOR_DEFAULTTONEAREST = 2
        private const val HDR_WAIT_NANOS = 5_000_000_000L
        private val REGISTRY_RATES = setOf(24, 48, 60)
        private val NTSC_FLOORS = setOf(23, 29, 47, 59, 71, 89, 95, 119, 143, 164, 239, 359, 479)

        private val u32 by lazy { WindowsFfm.loadLibraryOrNull("user32") }
        private val monitorFromWindow by lazy { u32?.bind("MonitorFromWindow", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT)) }
        private val getMonitorInfoW by lazy { u32?.bind("GetMonitorInfoW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS)) }
        private val enumDisplaySettingsExW by lazy { u32?.bind("EnumDisplaySettingsExW", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT)) }
        private val changeDisplaySettingsExW by lazy { u32?.bind("ChangeDisplaySettingsExW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS)) }
        private val getDisplayConfigBufferSizes by lazy { u32?.bind("GetDisplayConfigBufferSizes", FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, ADDRESS)) }
        private val queryDisplayConfig by lazy { u32?.bind("QueryDisplayConfig", FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS)) }
        private val displayConfigGetDeviceInfo by lazy { u32?.bind("DisplayConfigGetDeviceInfo", FunctionDescriptor.of(JAVA_INT, ADDRESS)) }
        private val displayConfigSetDeviceInfo by lazy { u32?.bind("DisplayConfigSetDeviceInfo", FunctionDescriptor.of(JAVA_INT, ADDRESS)) }
        private val setDisplayConfig by lazy { u32?.bind("SetDisplayConfig", FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT)) }

        /** Converts a GDI integer floor frequency (e.g. 23 -> 23.976 Hz, 59 -> 59.94 Hz). */
        fun refreshOf(frequency: Int): Double =
            if (frequency in NTSC_FLOORS) (frequency + 1) / 1.001 else frequency.toDouble()

        fun primaryMode(): Pair<Int, Int>? {
            val fn = enumDisplaySettingsExW ?: return null
            return Arena.ofConfined().use { arena ->
                val mode = allocDevMode(arena)
                if ((fn.invokeExact(MemorySegment.NULL, ENUM_CURRENT_SETTINGS, mode, 0) as Int) == 0) null
                else mode.get(JAVA_INT, DM_WIDTH) to mode.get(JAVA_INT, DM_HEIGHT)
            }
        }

        fun forWindow(hwnd: Long): WindowsDisplay {
            val monFn = monitorFromWindow ?: error("user32 unavailable")
            val infoFn = getMonitorInfoW ?: error("user32 unavailable")
            val mon = monFn.invokeExact(MemorySegment.ofAddress(hwnd), MONITOR_DEFAULTTONEAREST) as MemorySegment
            check(mon.address() != 0L) { "MonitorFromWindow returned null" }
            return Arena.ofConfined().use { arena ->
                val info = arena.allocate(104L, 4L).apply { set(JAVA_INT, 0L, 104) }
                check((infoFn.invokeExact(mon, info) as Int) != 0) { "GetMonitorInfoW failed" }
                WindowsDisplay(readWideString(info, 40L, 32))
            }
        }

        private fun allocDevMode(arena: Arena): MemorySegment =
            arena.allocate(DEVMODE_BYTES.toLong(), 4L).apply { set(JAVA_SHORT, DM_SIZE, DEVMODE_BYTES.toShort()) }
    }
}
