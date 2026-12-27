// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import de.faserf.desktop.shell.Win32Ffm.allocateWideString
import de.faserf.desktop.shell.Win32Ffm.bind
import de.faserf.desktop.shell.Win32Ffm.writeWideBuffer
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_LONG
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** A native Win32 popup menu entry for [Win32SystemTray]. */
data class TrayMenuItem(
    val id: Int,
    val label: String,
    val isSeparator: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit = {},
) {
    companion object {
        fun separator(id: Int = 0): TrayMenuItem = TrayMenuItem(id = id, label = "", isSeparator = true)
    }
}

/**
 * Pure JDK 25 FFM Win32 system tray icon (`Shell_NotifyIconW` + `CreatePopupMenu` + crisp HiDPI `.ico`).
 * Replaces `java.awt.SystemTray` when running under `compose-dcomp` without `java.desktop`.
 * Safe no-op off Windows.
 */
class Win32SystemTray private constructor(
    private val tooltipInitial: String,
    private val icoPath: Path,
    initialMenuItems: List<TrayMenuItem>,
    private val onActivate: () -> Unit,
) : AutoCloseable {
    private val menuItems = CopyOnWriteArrayList(initialMenuItems)
    private val closed = AtomicBoolean(false)
    private val started = CountDownLatch(1)

    @Volatile private var hwndAddress: Long = 0L
    @Volatile private var hIconAddress: Long = 0L
    @Volatile private var activeFlag: Boolean = false
    @Volatile private var wmTaskbarCreated: Int = 0
    @Volatile private var currentTooltip: String = tooltipInitial
    private var pumpThread: Thread? = null
    private var arena: Arena? = null
    private val actionExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "faserf-win32-tray-actions").apply { isDaemon = true }
    }

    val isActive: Boolean get() = activeFlag && !closed.get()

    private fun start() {
        if (!Win32Ffm.isWindowsOs() || !Files.isRegularFile(icoPath)) return
        val thread = Thread(::runMessageLoop, "faserf-win32-tray").apply { isDaemon = true }
        pumpThread = thread
        thread.start()
        started.await(2, TimeUnit.SECONDS)
    }

    private fun runMessageLoop() {
        val u32 = user32 ?: return
        val s32 = shell32 ?: return
        val k32 = kernel32 ?: return
        val localArena = Arena.ofShared()
        arena = localArena
        try {
            val hInstance = k32.getModuleHandleW.invokeExact(MemorySegment.NULL) as MemorySegment
            val className = allocateWideString(localArena, "FaserfTrayWindow_${System.nanoTime()}")
            val wndProcHandle = MethodHandles.lookup().findVirtual(
                Win32SystemTray::class.java,
                "wndProc",
                MethodType.methodType(
                    Long::class.javaPrimitiveType,
                    MemorySegment::class.java,
                    Int::class.javaPrimitiveType,
                    Long::class.javaPrimitiveType,
                    Long::class.javaPrimitiveType,
                ),
            ).bindTo(this)
            val wndProcStub = Linker.nativeLinker().upcallStub(
                wndProcHandle,
                FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_INT, JAVA_LONG, JAVA_LONG),
                localArena,
            )
            val wc = localArena.allocate(80L, 8L)
            wc.set(JAVA_INT, 0L, 80)
            wc.set(ADDRESS, 8L, wndProcStub)
            wc.set(ADDRESS, 24L, hInstance)
            wc.set(ADDRESS, 64L, className)
            u32.registerClassExW.invokeExact(wc) as Short

            val hwnd = u32.createWindowExW.invokeExact(
                WS_EX_TOOLWINDOW, className, className, 0, 0, 0, 0, 0,
                MemorySegment.NULL, MemorySegment.NULL, hInstance, MemorySegment.NULL,
            ) as MemorySegment
            if (hwnd.address() == 0L) return
            hwndAddress = hwnd.address()

            val taskbarMsgName = allocateWideString(localArena, "TaskbarCreated")
            wmTaskbarCreated = u32.registerWindowMessageW.invokeExact(taskbarMsgName) as Int

            val iconPathStr = allocateWideString(localArena, icoPath.toAbsolutePath().toString())
            val iconW = (u32.getSystemMetrics.invokeExact(SM_CXSMICON) as Int).takeIf { it > 0 } ?: 16
            val iconH = (u32.getSystemMetrics.invokeExact(SM_CYSMICON) as Int).takeIf { it > 0 } ?: 16
            val hIcon = u32.loadImageW.invokeExact(
                MemorySegment.NULL, iconPathStr, IMAGE_ICON, iconW, iconH, LR_LOADFROMFILE,
            ) as MemorySegment
            hIconAddress = hIcon.address()

            val nid = buildNotifyIconData(localArena, hwnd, hIcon, currentTooltip)
            val added = (s32.shellNotifyIconW.invokeExact(NIM_ADD, nid) as Int) != 0
            activeFlag = added
            started.countDown()

            val msg = localArena.allocate(48L, 8L)
            while (!closed.get()) {
                val res = u32.getMessageW.invokeExact(msg, MemorySegment.NULL, 0, 0) as Int
                if (res <= 0) break
                u32.translateMessage.invokeExact(msg) as Int
                u32.dispatchMessageW.invokeExact(msg) as Long
            }
            s32.shellNotifyIconW.invokeExact(NIM_DELETE, nid) as Int
            if (hIconAddress != 0L) {
                u32.destroyIcon.invokeExact(MemorySegment.ofAddress(hIconAddress)) as Int
                hIconAddress = 0L
            }
        } finally {
            activeFlag = false
            started.countDown()
            localArena.close()
        }
    }

    @Suppress("unused")
    private fun wndProc(hwnd: MemorySegment, msg: Int, wParam: Long, lParam: Long): Long {
        val u32 = user32 ?: return 0L
        if (wmTaskbarCreated != 0 && msg == wmTaskbarCreated) {
            readdTrayIcon(hwnd)
            return 0L
        }
        if (msg == WM_TRAY_CALLBACK) {
            when ((lParam and 0xFFFFL).toInt()) {
                WM_LBUTTONUP, WM_LBUTTONDBLCLK, NIN_SELECT, NIN_KEYSELECT -> dispatchAsync(onActivate)
                WM_RBUTTONUP, WM_CONTEXTMENU -> showContextMenu(hwnd)
            }
            return 0L
        }
        if (msg == WM_CLOSE) {
            u32.destroyWindow.invokeExact(hwnd) as Int
            return 0L
        }
        if (msg == WM_DESTROY) {
            u32.postQuitMessage.invokeExact(0)
            return 0L
        }
        return u32.defWindowProcW.invokeExact(hwnd, msg, wParam, lParam) as Long
    }

    private fun dispatchAsync(action: () -> Unit) {
        if (closed.get()) return
        runCatching {
            actionExecutor.execute { runCatching { action() } }
        }
    }

    private fun readdTrayIcon(hwnd: MemorySegment) {
        val s32 = shell32 ?: return
        if (hIconAddress == 0L) return
        runCatching {
            Arena.ofConfined().use { local ->
                val nid = buildNotifyIconData(
                    local,
                    hwnd,
                    MemorySegment.ofAddress(hIconAddress),
                    currentTooltip,
                )
                activeFlag = (s32.shellNotifyIconW.invokeExact(NIM_ADD, nid) as Int) != 0
            }
        }
    }

    private fun showContextMenu(hwnd: MemorySegment) {
        val u32 = user32 ?: return
        Arena.ofConfined().use { local ->
            val menu = u32.createPopupMenu.invokeExact() as MemorySegment
            if (menu.address() == 0L) return
            try {
                for (item in menuItems) {
                    if (item.isSeparator) {
                        u32.appendMenuW.invokeExact(menu, MF_SEPARATOR, 0L, MemorySegment.NULL) as Int
                    } else {
                        val flags = MF_STRING or if (item.enabled) 0 else MF_GRAYED
                        val labelSeg = allocateWideString(local, item.label)
                        u32.appendMenuW.invokeExact(menu, flags, item.id.toLong(), labelSeg) as Int
                    }
                }
                val pt = local.allocate(8L, 4L)
                u32.getCursorPos.invokeExact(pt) as Int
                val x = pt.get(JAVA_INT, 0L)
                val y = pt.get(JAVA_INT, 4L)
                u32.setForegroundWindow.invokeExact(hwnd) as Int
                val selectedId = u32.trackPopupMenuEx.invokeExact(
                    menu, TPM_RETURNCMD or TPM_RIGHTBUTTON or TPM_NONOTIFY, x, y, hwnd, MemorySegment.NULL,
                ) as Int
                // Required by Microsoft KB135788 so subsequent outside clicks dismiss cleanly.
                u32.postMessageW.invokeExact(hwnd, WM_NULL, 0L, 0L) as Int
                if (selectedId > 0) {
                    menuItems.firstOrNull { !it.isSeparator && it.id == selectedId }
                        ?.let { item -> dispatchAsync(item.onClick) }
                }
            } finally {
                u32.destroyMenu.invokeExact(menu) as Int
            }
        }
    }

    /** Updates the tray icon tooltip text while active. */
    fun updateTooltip(tooltip: String): Boolean {
        currentTooltip = tooltip
        if (!isActive || hwndAddress == 0L) return false
        val s32 = shell32 ?: return false
        return runCatching {
            Arena.ofConfined().use { local ->
                val nid = buildNotifyIconData(
                    local,
                    MemorySegment.ofAddress(hwndAddress),
                    MemorySegment.ofAddress(hIconAddress),
                    tooltip,
                )
                (s32.shellNotifyIconW.invokeExact(NIM_MODIFY, nid) as Int) != 0
            }
        }.getOrDefault(false)
    }

    /** Updates the label (and optional enabled state) of a dynamic tray menu item by [id]. */
    fun updateMenuItemLabel(id: Int, newLabel: String, enabled: Boolean? = null): Boolean {
        for (i in menuItems.indices) {
            val current = menuItems[i]
            if (!current.isSeparator && current.id == id) {
                menuItems[i] = current.copy(label = newLabel, enabled = enabled ?: current.enabled)
                return true
            }
        }
        return false
    }

    /** Replaces the tray context menu entries atomically for subsequent right-clicks. */
    fun replaceMenuItems(items: List<TrayMenuItem>) {
        menuItems.clear()
        menuItems.addAll(items)
    }

    /** Returns an immutable snapshot of current menu items. */
    fun currentMenuItems(): List<TrayMenuItem> = menuItems.toList()

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        activeFlag = false
        val hwnd = hwndAddress
        if (hwnd != 0L) {
            user32?.let { u32 ->
                runCatching { u32.postMessageW.invokeExact(MemorySegment.ofAddress(hwnd), WM_CLOSE, 0L, 0L) as Int }
            }
        }
        pumpThread?.join(1500)
        actionExecutor.shutdownNow()
    }

    private fun buildNotifyIconData(
        localArena: Arena,
        hwnd: MemorySegment,
        hIcon: MemorySegment,
        tooltip: String,
    ): MemorySegment {
        val nid = localArena.allocate(976L, 8L)
        nid.set(JAVA_INT, 0L, 976)
        nid.set(ADDRESS, 8L, hwnd)
        nid.set(JAVA_INT, 16L, 1)
        nid.set(JAVA_INT, 20L, NIF_MESSAGE or NIF_ICON or NIF_TIP)
        nid.set(JAVA_INT, 24L, WM_TRAY_CALLBACK)
        nid.set(ADDRESS, 32L, hIcon)
        writeWideBuffer(nid, 40L, 128, tooltip)
        return nid
    }

    private class User32(lib: java.lang.foreign.SymbolLookup) {
        val registerClassExW = lib.bind("RegisterClassExW", FunctionDescriptor.of(java.lang.foreign.ValueLayout.JAVA_SHORT, ADDRESS))
        val createWindowExW = lib.bind("CreateWindowExW", FunctionDescriptor.of(ADDRESS, JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS))
        val defWindowProcW = lib.bind("DefWindowProcW", FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_INT, JAVA_LONG, JAVA_LONG))
        val getMessageW = lib.bind("GetMessageW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT))
        val translateMessage = lib.bind("TranslateMessage", FunctionDescriptor.of(JAVA_INT, ADDRESS))
        val dispatchMessageW = lib.bind("DispatchMessageW", FunctionDescriptor.of(JAVA_LONG, ADDRESS))
        val postMessageW = lib.bind("PostMessageW", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_LONG, JAVA_LONG))
        val postQuitMessage = lib.bind("PostQuitMessage", FunctionDescriptor.ofVoid(JAVA_INT))
        val loadImageW = lib.bind("LoadImageW", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT))
        val destroyIcon = lib.bind("DestroyIcon", FunctionDescriptor.of(JAVA_INT, ADDRESS))
        val createPopupMenu = lib.bind("CreatePopupMenu", FunctionDescriptor.of(ADDRESS))
        val appendMenuW = lib.bind("AppendMenuW", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_LONG, ADDRESS))
        val trackPopupMenuEx = lib.bind("TrackPopupMenuEx", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS))
        val destroyMenu = lib.bind("DestroyMenu", FunctionDescriptor.of(JAVA_INT, ADDRESS))
        val getCursorPos = lib.bind("GetCursorPos", FunctionDescriptor.of(JAVA_INT, ADDRESS))
        val setForegroundWindow = lib.bind("SetForegroundWindow", FunctionDescriptor.of(JAVA_INT, ADDRESS))
        val getSystemMetrics = lib.bind("GetSystemMetrics", FunctionDescriptor.of(JAVA_INT, JAVA_INT))
        val registerWindowMessageW = lib.bind("RegisterWindowMessageW", FunctionDescriptor.of(JAVA_INT, ADDRESS))
        val destroyWindow = lib.bind("DestroyWindow", FunctionDescriptor.of(JAVA_INT, ADDRESS))
    }

    private class Shell32(lib: java.lang.foreign.SymbolLookup) {
        val shellNotifyIconW = lib.bind("Shell_NotifyIconW", FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS))
    }

    private class Kernel32(lib: java.lang.foreign.SymbolLookup) {
        val getModuleHandleW = lib.bind("GetModuleHandleW", FunctionDescriptor.of(ADDRESS, ADDRESS))
    }

    companion object {
        private const val WM_NULL = 0x0000
        private const val WM_DESTROY = 0x0002
        private const val WM_CLOSE = 0x0010
        private const val WM_CONTEXTMENU = 0x007B
        private const val WM_TRAY_CALLBACK = 0x8001
        private const val WM_LBUTTONUP = 0x0202
        private const val WM_LBUTTONDBLCLK = 0x0203
        private const val WM_RBUTTONUP = 0x0205
        private const val NIN_SELECT = 0x0400
        private const val NIN_KEYSELECT = 0x0401
        private const val WS_EX_TOOLWINDOW = 0x00000080
        private const val NIM_ADD = 0x00000000
        private const val NIM_MODIFY = 0x00000001
        private const val NIM_DELETE = 0x00000002
        private const val NIF_MESSAGE = 0x00000001
        private const val NIF_ICON = 0x00000002
        private const val NIF_TIP = 0x00000004
        private const val IMAGE_ICON = 1
        private const val LR_LOADFROMFILE = 0x00000010
        private const val MF_STRING = 0x00000000
        private const val MF_GRAYED = 0x00000001
        private const val MF_SEPARATOR = 0x00000800
        private const val TPM_RIGHTBUTTON = 0x0002
        private const val TPM_NONOTIFY = 0x0080
        private const val TPM_RETURNCMD = 0x0100
        private const val SM_CXSMICON = 49
        private const val SM_CYSMICON = 50

        private val user32 by lazy { Win32Ffm.loadLibraryOrNull("user32")?.let(::User32) }
        private val shell32 by lazy { Win32Ffm.loadLibraryOrNull("shell32")?.let(::Shell32) }
        private val kernel32 by lazy { Win32Ffm.loadLibraryOrNull("kernel32")?.let(::Kernel32) }

        /** Creates and starts a native Win32 system tray icon (safe no-op off Windows). */
        fun create(
            tooltip: String,
            icoPath: Path,
            menuItems: List<TrayMenuItem> = emptyList(),
            onActivate: () -> Unit = {},
        ): Win32SystemTray = Win32SystemTray(tooltip, icoPath, menuItems, onActivate).apply { start() }
    }
}
