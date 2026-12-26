// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import de.faserf.desktop.windows.WindowsFfm.bind
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Window placement modes persisted across launches. */
enum class WindowPlacementMode { Normal, Maximized, Minimized, Fullscreen }

/** Cross-layer snapshot of window bounds and mode. */
data class WindowPlacementSnapshot(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val mode: WindowPlacementMode,
)

/** Returns true when the window is fullscreen or minimized directly from fullscreen. */
fun showsFullscreen(current: WindowPlacementMode, previousNonMinimized: WindowPlacementMode): Boolean =
    current == WindowPlacementMode.Fullscreen ||
        (current == WindowPlacementMode.Minimized && previousNonMinimized == WindowPlacementMode.Fullscreen)

/** Win32 `RECT`. */
data class PlacementRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top

    fun offset(dx: Int, dy: Int) = PlacementRect(left + dx, top + dy, right + dx, bottom + dy)
}

/** Monitor full bounds and work area (excluding taskbar) in screen coordinates. */
data class PlacementMonitor(val bounds: PlacementRect, val work: PlacementRect)

/**
 * Clamps persisted window bounds onto the active monitor topology reported by AWT
 * [GraphicsEnvironment.getLocalGraphicsEnvironment] so multi-monitor unplugs or DPI changes
 * never restore an off-screen window.
 */
fun clampBoundsToMonitors(
    x: Int,
    y: Int,
    width: Int,
    height: Int,
    minWidth: Int = 960,
    minHeight: Int = 640,
): PlacementRect = clampBoundsToMonitors(
    x = x,
    y = y,
    width = width,
    height = height,
    monitors = queryAwtMonitorWorkAreas(),
    minWidth = minWidth,
    minHeight = minHeight,
)

/**
 * Pure monitor clamping helper selecting the monitor with the largest overlap (or nearest center
 * when fully off-screen), capping dimensions to that monitor, and clamping origin inside it.
 */
fun clampBoundsToMonitors(
    x: Int,
    y: Int,
    width: Int,
    height: Int,
    monitors: List<PlacementRect>,
    minWidth: Int = 960,
    minHeight: Int = 640,
): PlacementRect {
    val safeMinW = minWidth.coerceAtLeast(1)
    val safeMinH = minHeight.coerceAtLeast(1)
    val desiredW = width.coerceAtLeast(safeMinW)
    val desiredH = height.coerceAtLeast(safeMinH)
    if (monitors.isEmpty()) {
        return PlacementRect(x, y, x + desiredW, y + desiredH)
    }
    val requested = PlacementRect(x, y, x + desiredW, y + desiredH)
    val validMonitors = monitors.filter { it.width > 0 && it.height > 0 }
    if (validMonitors.isEmpty()) {
        return requested
    }
    val target = validMonitors
        .maxByOrNull { intersectionArea(requested, it) }
        ?.takeIf { intersectionArea(requested, it) > 0L }
        ?: validMonitors.minByOrNull { centerDistanceSq(requested, it) }
        ?: validMonitors.first()

    val clampedW = desiredW.coerceAtMost(target.width)
    val clampedH = desiredH.coerceAtMost(target.height)
    val maxX = (target.right - clampedW).coerceAtLeast(target.left)
    val maxY = (target.bottom - clampedH).coerceAtLeast(target.top)
    val clampedX = x.coerceIn(target.left, maxX)
    val clampedY = y.coerceIn(target.top, maxY)
    return PlacementRect(clampedX, clampedY, clampedX + clampedW, clampedY + clampedH)
}

private fun queryAwtMonitorWorkAreas(): List<PlacementRect> = runCatching {
    if (GraphicsEnvironment.isHeadless()) return@runCatching emptyList()
    val toolkit = runCatching { Toolkit.getDefaultToolkit() }.getOrNull()
    GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.mapNotNull { device ->
        val gc = device.defaultConfiguration ?: return@mapNotNull null
        val b = gc.bounds
        val insets = toolkit?.let { runCatching { it.getScreenInsets(gc) }.getOrNull() }
        val work = if (insets != null) {
            PlacementRect(
                left = b.x + insets.left,
                top = b.y + insets.top,
                right = b.x + b.width - insets.right,
                bottom = b.y + b.height - insets.bottom,
            )
        } else {
            PlacementRect(b.x, b.y, b.x + b.width, b.y + b.height)
        }
        if (work.width > 0 && work.height > 0) {
            work
        } else {
            PlacementRect(b.x, b.y, b.x + b.width, b.y + b.height).takeIf { it.width > 0 && it.height > 0 }
        }
    }
}.getOrDefault(emptyList())

private fun intersectionArea(a: PlacementRect, b: PlacementRect): Long {
    val ix = (minOf(a.right, b.right) - maxOf(a.left, b.left)).toLong()
    val iy = (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)).toLong()
    return if (ix > 0L && iy > 0L) ix * iy else 0L
}

private fun centerDistanceSq(a: PlacementRect, b: PlacementRect): Double {
    val ax = a.left + a.width / 2.0
    val ay = a.top + a.height / 2.0
    val bx = b.left + b.width / 2.0
    val by = b.top + b.height / 2.0
    val dx = ax - bx
    val dy = ay - by
    return dx * dx + dy * dy
}

/** Win32 `WINDOWPLACEMENT` (44 bytes little-endian). */
data class WindowPlacement(
    val flags: Int,
    val showCmd: Int,
    val minX: Int,
    val minY: Int,
    val maxX: Int,
    val maxY: Int,
    val normal: PlacementRect,
) {
    val maximized: Boolean get() = showCmd == SW_SHOWMAXIMIZED || (flags and WPF_RESTORETOMAXIMIZED) != 0

    fun snapshot() = WindowPlacementSnapshot(
        left = normal.left,
        top = normal.top,
        width = normal.width,
        height = normal.height,
        mode = if (maximized) WindowPlacementMode.Maximized else WindowPlacementMode.Normal,
    )

    fun encode(): ByteArray = ByteBuffer.allocate(SIZE).order(ByteOrder.LITTLE_ENDIAN).apply {
        putInt(SIZE); putInt(flags); putInt(showCmd)
        putInt(minX); putInt(minY); putInt(maxX); putInt(maxY)
        putInt(normal.left); putInt(normal.top); putInt(normal.right); putInt(normal.bottom)
    }.array()

    companion object {
        const val SIZE = 44
        const val SW_SHOWMAXIMIZED = 3
        const val WPF_RESTORETOMAXIMIZED = 2

        fun decode(bytes: ByteArray): WindowPlacement? {
            if (bytes.size != SIZE) return null
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            b.getInt()
            return WindowPlacement(
                flags = b.getInt(), showCmd = b.getInt(),
                minX = b.getInt(), minY = b.getInt(), maxX = b.getInt(), maxY = b.getInt(),
                normal = PlacementRect(b.getInt(), b.getInt(), b.getInt(), b.getInt()),
            ).takeIf { it.normal.width > 0 && it.normal.height > 0 }
        }

        /** Converts an Aero Snap arranged window's screen rect into its monitor's workspace coordinates. */
        fun arranged(placement: WindowPlacement, windowRect: PlacementRect, monitor: PlacementMonitor): WindowPlacement =
            placement.copy(
                normal = windowRect.offset(monitor.bounds.left - monitor.work.left, monitor.bounds.top - monitor.work.top),
            )
    }
}

/** Manages borderless fullscreen toggling and persistent window bounds via JDK 25 FFM `user32.dll`. */
class WindowsWindowPlacement(
    private val hwndProvider: () -> Long,
    private val isFullscreen: () -> Boolean,
    private val registryKey: String = DEFAULT_KEY,
    private val registryValue: String = DEFAULT_VALUE,
) {
    private var beforeFullscreen: WindowPlacement? = null
    private var savedStyle: Int = 0

    fun fullscreenChanging(entering: Boolean) {
        val hwnd = hwndProvider()
        if (hwnd == 0L || !WindowsFfm.isWindowsOs()) return
        if (entering) {
            beforeFullscreen = query(hwnd)
            enterBorderlessFullscreen(hwnd)
        } else {
            exitBorderlessFullscreen(hwnd)
            beforeFullscreen = null
        }
    }

    fun saveOnClose() {
        val hwnd = hwndProvider()
        if (hwnd == 0L || !WindowsFfm.isWindowsOs()) return
        val before = beforeFullscreen
        if (isFullscreen() && before != null) {
            write(before)
        } else if (Win32PlacementFfm.isVisible(hwnd)) {
            query(hwnd)?.let(::write)
        }
    }

    private fun enterBorderlessFullscreen(hwnd: Long) {
        val monitor = Win32PlacementFfm.monitorOf(hwnd) ?: return
        savedStyle = Win32PlacementFfm.getWindowLong(hwnd, GWL_STYLE)
        Win32PlacementFfm.setWindowLong(hwnd, GWL_STYLE, savedStyle and WS_OVERLAPPEDWINDOW.inv())
        val b = monitor.bounds
        Win32PlacementFfm.setWindowPos(hwnd, b.left, b.top, b.width, b.height, SWP_NOZORDER or SWP_FRAMECHANGED)
    }

    private fun exitBorderlessFullscreen(hwnd: Long) {
        if (savedStyle != 0) Win32PlacementFfm.setWindowLong(hwnd, GWL_STYLE, savedStyle)
        val prev = beforeFullscreen ?: return
        val monitor = Win32PlacementFfm.monitorOf(hwnd)
        val dx = if (monitor != null) monitor.work.left - monitor.bounds.left else 0
        val dy = if (monitor != null) monitor.work.top - monitor.bounds.top else 0
        val r = prev.normal.offset(dx, dy)
        Win32PlacementFfm.setWindowPos(hwnd, r.left, r.top, r.width, r.height, SWP_NOZORDER or SWP_FRAMECHANGED)
    }

    private fun query(hwnd: Long): WindowPlacement? {
        val placement = Win32PlacementFfm.get(hwnd) ?: return null
        if (!Win32PlacementFfm.isArranged(hwnd)) return placement
        val rect = Win32PlacementFfm.windowRect(hwnd) ?: return placement
        val monitor = Win32PlacementFfm.monitorOf(hwnd) ?: return placement
        return WindowPlacement.arranged(placement, rect, monitor)
    }

    private fun write(placement: WindowPlacement) {
        WindowsRegistry.setBinary(WindowsRegistry.Root.CURRENT_USER, registryKey, registryValue, placement.encode())
    }

    companion object {
        const val DEFAULT_KEY = "Software\\FaserF\\DesktopApp"
        const val DEFAULT_VALUE = "WindowPlacement"
        private const val GWL_STYLE = -16
        private const val WS_OVERLAPPEDWINDOW = 0x00CF0000
        private const val SWP_NOZORDER = 0x0004
        private const val SWP_FRAMECHANGED = 0x0020

        fun saved(
            registryKey: String = DEFAULT_KEY,
            registryValue: String = DEFAULT_VALUE,
        ): WindowPlacementSnapshot? =
            WindowsRegistry.binary(WindowsRegistry.Root.CURRENT_USER, registryKey, registryValue)
                ?.let(WindowPlacement::decode)
                ?.snapshot()
    }
}

private object Win32PlacementFfm {
    private const val MONITOR_DEFAULTTONEAREST = 2
    private const val MONITORINFO_SIZE = 40L
    private val u32 by lazy { WindowsFfm.loadLibraryOrNull("user32") }
    private val getWindowPlacement by lazy { u32?.bind("GetWindowPlacement", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS)) }
    private val isWindowVisible by lazy { u32?.bind("IsWindowVisible", FunctionDescriptor.of(JAVA_INT, ADDRESS)) }
    private val isIconic by lazy { u32?.bind("IsIconic", FunctionDescriptor.of(JAVA_INT, ADDRESS)) }
    private val isZoomed by lazy { u32?.bind("IsZoomed", FunctionDescriptor.of(JAVA_INT, ADDRESS)) }
    private val isWindowArranged by lazy { runCatching { u32?.bind("IsWindowArranged", FunctionDescriptor.of(JAVA_INT, ADDRESS)) }.getOrNull() }
    private val getWindowRect by lazy { u32?.bind("GetWindowRect", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS)) }
    private val monitorFromWindow by lazy { u32?.bind("MonitorFromWindow", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT)) }
    private val getMonitorInfoW by lazy { u32?.bind("GetMonitorInfoW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS)) }
    private val getWindowLongW by lazy { u32?.bind("GetWindowLongW", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT)) }
    private val setWindowLongW by lazy { u32?.bind("SetWindowLongW", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT)) }
    private val setWindowPosFn by lazy { u32?.bind("SetWindowPos", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT)) }

    fun get(hwnd: Long): WindowPlacement? = getWindowPlacement?.let { fn ->
        Arena.ofConfined().use { arena ->
            val buf = arena.allocate(WindowPlacement.SIZE.toLong(), 4L)
            buf.set(JAVA_INT, 0L, WindowPlacement.SIZE)
            if ((fn.invokeExact(MemorySegment.ofAddress(hwnd), buf) as Int) != 0) {
                WindowPlacement.decode(buf.toArray(JAVA_BYTE))
            } else null
        }
    }

    fun isVisible(hwnd: Long): Boolean = isWindowVisible?.let { (it.invokeExact(MemorySegment.ofAddress(hwnd)) as Int) != 0 } ?: false

    fun isArranged(hwnd: Long): Boolean {
        val seg = MemorySegment.ofAddress(hwnd)
        if ((isIconic?.invokeExact(seg) as? Int ?: 0) != 0 || (isZoomed?.invokeExact(seg) as? Int ?: 0) != 0) return false
        return (isWindowArranged?.invokeExact(seg) as? Int ?: 0) != 0
    }

    fun windowRect(hwnd: Long): PlacementRect? = getWindowRect?.let { fn ->
        Arena.ofConfined().use { arena ->
            val rect = arena.allocate(16L, 4L)
            if ((fn.invokeExact(MemorySegment.ofAddress(hwnd), rect) as Int) != 0) rect.toRect(0L) else null
        }
    }

    fun monitorOf(hwnd: Long): PlacementMonitor? {
        val monFn = monitorFromWindow ?: return null
        val infoFn = getMonitorInfoW ?: return null
        val mon = monFn.invokeExact(MemorySegment.ofAddress(hwnd), MONITOR_DEFAULTTONEAREST) as MemorySegment
        if (mon.address() == 0L) return null
        return Arena.ofConfined().use { arena ->
            val info = arena.allocate(MONITORINFO_SIZE, 4L)
            info.set(JAVA_INT, 0L, MONITORINFO_SIZE.toInt())
            if ((infoFn.invokeExact(mon, info) as Int) != 0) PlacementMonitor(info.toRect(4L), info.toRect(20L)) else null
        }
    }

    fun getWindowLong(hwnd: Long, index: Int): Int =
        getWindowLongW?.let { it.invokeExact(MemorySegment.ofAddress(hwnd), index) as Int } ?: 0

    fun setWindowLong(hwnd: Long, index: Int, value: Int) {
        setWindowLongW?.invokeExact(MemorySegment.ofAddress(hwnd), index, value)
    }

    fun setWindowPos(hwnd: Long, x: Int, y: Int, w: Int, h: Int, flags: Int) {
        setWindowPosFn?.invokeExact(MemorySegment.ofAddress(hwnd), MemorySegment.NULL, x, y, w, h, flags)
    }

    private fun MemorySegment.toRect(off: Long) =
        PlacementRect(get(JAVA_INT, off), get(JAVA_INT, off + 4), get(JAVA_INT, off + 8), get(JAVA_INT, off + 12))
}
