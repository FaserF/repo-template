// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import de.faserf.desktop.windows.WindowsFfm.bind
import java.io.Closeable
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_LONG
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Parsed Windows global hotkey specification (`RegisterHotKey` modifiers + virtual key code). */
data class GlobalHotkeySpec(
    val modifiers: Int,
    val virtualKey: Int,
    val normalizedCombo: String,
)

/** Registration outcome for a single global hotkey binding. */
enum class HotkeyRegistrationStatus { REGISTERED, CONFLICT, UNSUPPORTED_OS, INVALID_COMBO, FAILED }

/** Snapshot of a registered global hotkey. */
data class RegisteredHotkey(
    val id: String,
    val atomId: Int,
    val combo: String,
    val status: HotkeyRegistrationStatus,
)

/**
 * Pure JDK 25 FFM system-wide Windows Global Hotkey manager (`user32.dll` `RegisterHotKey`).
 *
 * Uses a dedicated daemon Win32 message-loop thread so shortcuts fire even when the app is
 * minimized or unfocused. Safe no-op on non-Windows hosts for headless Linux CI tests.
 */
class WindowsGlobalHotkeys(
    private val isWindowsOverride: Boolean? = null,
) : Closeable {
    private val isWindows: Boolean get() = isWindowsOverride ?: WindowsFfm.isWindowsOs()
    private val nextAtomId = AtomicInteger(0x4000)
    private val bindings = ConcurrentHashMap<String, Binding>()
    private val atomToId = ConcurrentHashMap<Int, String>()
    private val running = AtomicBoolean(false)
    private val commandQueue = ConcurrentLinkedQueue<HotkeyCommand>()
    @Volatile private var loopReady = CountDownLatch(1)
    @Volatile private var loopThread: Thread? = null
    @Volatile private var loopThreadId: Int = 0

    private sealed class HotkeyCommand {
        data class Register(
            val atomId: Int,
            val spec: GlobalHotkeySpec,
            val result: CompletableFuture<HotkeyRegistrationStatus>,
        ) : HotkeyCommand()

        data class Unregister(
            val atomId: Int,
            val result: CompletableFuture<Boolean>,
        ) : HotkeyCommand()

        data class Shutdown(
            val result: CompletableFuture<Unit>,
        ) : HotkeyCommand()
    }

    private data class Binding(
        val id: String,
        val atomId: Int,
        val spec: GlobalHotkeySpec,
        val callback: () -> Unit,
        val status: HotkeyRegistrationStatus,
    )

    private val user32 by lazy { if (isWindows) WindowsFfm.loadLibraryOrNull("user32") else null }
    private val kernel32 by lazy { if (isWindows) WindowsFfm.loadLibraryOrNull("kernel32") else null }
    private val registerHotKey by lazy {
        user32?.bind("RegisterHotKey", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT))
    }
    private val unregisterHotKey by lazy {
        user32?.bind("UnregisterHotKey", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT))
    }
    private val getMessageW by lazy {
        user32?.bind("GetMessageW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT))
    }
    private val peekMessageW by lazy {
        user32?.bind("PeekMessageW", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT))
    }
    private val postThreadMessageW by lazy {
        user32?.bind("PostThreadMessageW", FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, JAVA_LONG, JAVA_LONG))
    }
    private val getCurrentThreadId by lazy {
        kernel32?.bind("GetCurrentThreadId", FunctionDescriptor.of(JAVA_INT))
    }

    /** Registers a global hotkey combo (e.g. `CTRL+ALT+H`) and invokes [onPressed] when fired. */
    fun register(id: String, combo: String, onPressed: () -> Unit): HotkeyRegistrationStatus {
        val spec = parseHotkeyCombo(combo) ?: return HotkeyRegistrationStatus.INVALID_COMBO
        val conflict = bindings.values.any { it.id != id && it.spec.modifiers == spec.modifiers && it.spec.virtualKey == spec.virtualKey }
        if (conflict) return HotkeyRegistrationStatus.CONFLICT
        unregister(id)
        val atomId = nextAtomId.incrementAndGet()
        val status = if (!isWindows) {
            HotkeyRegistrationStatus.UNSUPPORTED_OS
        } else {
            ensureLoopStarted()
            registerOnWindows(atomId, spec)
        }
        bindings[id] = Binding(id, atomId, spec, onPressed, status)
        atomToId[atomId] = id
        return status
    }

    /** Rebinds an existing hotkey ID to a new combo, restoring nothing if the new combo is invalid. */
    fun rebind(id: String, newCombo: String, onPressed: (() -> Unit)? = null): HotkeyRegistrationStatus {
        val cb = onPressed ?: bindings[id]?.callback ?: return HotkeyRegistrationStatus.INVALID_COMBO
        return register(id, newCombo, cb)
    }

    /** Unregisters a single hotkey binding by logical ID. */
    fun unregister(id: String): Boolean {
        val removed = bindings.remove(id) ?: return false
        atomToId.remove(removed.atomId)
        if (isWindows && removed.status == HotkeyRegistrationStatus.REGISTERED) {
            unregisterOnWindows(removed.atomId)
        }
        return true
    }

    fun listBindings(): List<RegisteredHotkey> =
        bindings.values.map { RegisteredHotkey(it.id, it.atomId, it.spec.normalizedCombo, it.status) }
            .sortedBy { it.id }

    /** Dispatches a simulated hotkey event by logical ID (for tests / IPC bridges). */
    fun dispatchForTest(id: String): Boolean {
        val binding = bindings[id] ?: return false
        binding.callback()
        return true
    }

    /**
     * Marshals `RegisterHotKey` onto the `"faserf-win32-hotkeys"` message-loop thread so
     * Win32 delivers `WM_HOTKEY` to that thread's queue.
     */
    private fun registerOnWindows(atomId: Int, spec: GlobalHotkeySpec): HotkeyRegistrationStatus {
        if (!running.get() || loopThreadId == 0) return HotkeyRegistrationStatus.FAILED
        if (Thread.currentThread() === loopThread) return registerHotKeyOnLoopThread(atomId, spec)
        val future = CompletableFuture<HotkeyRegistrationStatus>()
        enqueueAndWake(HotkeyCommand.Register(atomId, spec, future))
        return runCatching { future.get(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
            .getOrDefault(HotkeyRegistrationStatus.FAILED)
    }

    /** Marshals `UnregisterHotKey` onto the `"faserf-win32-hotkeys"` message-loop thread. */
    private fun unregisterOnWindows(atomId: Int): Boolean {
        if (!running.get() || loopThreadId == 0) return false
        if (Thread.currentThread() === loopThread) return unregisterHotKeyOnLoopThread(atomId)
        val future = CompletableFuture<Boolean>()
        enqueueAndWake(HotkeyCommand.Unregister(atomId, future))
        return runCatching { future.get(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS) }.getOrDefault(false)
    }

    private fun registerHotKeyOnLoopThread(atomId: Int, spec: GlobalHotkeySpec): HotkeyRegistrationStatus {
        val fn = registerHotKey ?: return HotkeyRegistrationStatus.FAILED
        return runCatching {
            val ok = (fn.invokeExact(MemorySegment.NULL, atomId, spec.modifiers or MOD_NOREPEAT, spec.virtualKey) as Int) != 0
            if (ok) HotkeyRegistrationStatus.REGISTERED else HotkeyRegistrationStatus.CONFLICT
        }.getOrDefault(HotkeyRegistrationStatus.FAILED)
    }

    private fun unregisterHotKeyOnLoopThread(atomId: Int): Boolean {
        val fn = unregisterHotKey ?: return false
        return runCatching {
            (fn.invokeExact(MemorySegment.NULL, atomId) as Int) != 0
        }.getOrDefault(false)
    }

    private fun enqueueAndWake(command: HotkeyCommand) {
        commandQueue.offer(command)
        val tid = loopThreadId
        if (tid != 0) {
            runCatching { postThreadMessageW?.invokeExact(tid, WM_FASERF_COMMAND, 0L, 0L) }
        }
    }

    /** Drains queued commands on the message-loop thread. Returns `true` if shutdown was requested. */
    private fun drainCommandsOnLoopThread(): Boolean {
        var shouldQuit = false
        while (true) {
            val cmd = commandQueue.poll() ?: break
            when (cmd) {
                is HotkeyCommand.Register -> cmd.result.complete(registerHotKeyOnLoopThread(cmd.atomId, cmd.spec))
                is HotkeyCommand.Unregister -> cmd.result.complete(unregisterHotKeyOnLoopThread(cmd.atomId))
                is HotkeyCommand.Shutdown -> {
                    shouldQuit = true
                    cmd.result.complete(Unit)
                }
            }
        }
        return shouldQuit
    }

    private fun failPendingCommands() {
        while (true) {
            val cmd = commandQueue.poll() ?: break
            when (cmd) {
                is HotkeyCommand.Register -> cmd.result.complete(HotkeyRegistrationStatus.FAILED)
                is HotkeyCommand.Unregister -> cmd.result.complete(false)
                is HotkeyCommand.Shutdown -> cmd.result.complete(Unit)
            }
        }
    }

    private fun ensureLoopStarted() {
        if (!running.compareAndSet(false, true)) {
            runCatching { loopReady.await(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
            return
        }
        val ready = CountDownLatch(1)
        loopReady = ready
        val thread = Thread({
            val msgFn = getMessageW
            if (msgFn == null) {
                running.set(false)
                ready.countDown()
                return@Thread
            }
            Arena.ofConfined().use { arena ->
                // Win32 MSG struct is 48 bytes on 64-bit: hwnd(8), message(4+4pad), wParam(8), lParam(8), time(4), pt(8), lPrivate(4).
                val msg = arena.allocate(48L, 8L)
                // Force creation of this thread's Win32 message queue before releasing waiters.
                runCatching { peekMessageW?.invokeExact(msg, MemorySegment.NULL, 0, 0, PM_NOREMOVE) }
                loopThreadId = runCatching { (getCurrentThreadId?.invokeExact() as Int) }.getOrDefault(0)
                ready.countDown()
                while (running.get()) {
                    if (drainCommandsOnLoopThread()) break
                    val res = runCatching { msgFn.invokeExact(msg, MemorySegment.NULL, 0, 0) as Int }.getOrDefault(-1)
                    if (res <= 0) break
                    val message = msg.get(JAVA_INT, 8L)
                    when (message) {
                        WM_FASERF_COMMAND -> if (drainCommandsOnLoopThread()) return@use
                        WM_HOTKEY -> {
                            val atomId = msg.get(JAVA_LONG, 16L).toInt()
                            val id = atomToId[atomId]
                            if (id != null) {
                                runCatching { bindings[id]?.callback?.invoke() }
                            }
                        }
                    }
                }
            }
            running.set(false)
            loopThreadId = 0
            failPendingCommands()
            ready.countDown()
        }, "faserf-win32-hotkeys").apply { isDaemon = true }
        loopThread = thread
        thread.start()
        runCatching { ready.await(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
    }

    override fun close() {
        val ids = bindings.keys.toList()
        ids.forEach { unregister(it) }
        if (running.get()) {
            val done = CompletableFuture<Unit>()
            enqueueAndWake(HotkeyCommand.Shutdown(done))
            runCatching { done.get(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        }
        val wasRunning = running.getAndSet(false)
        val tid = loopThreadId
        if (wasRunning && tid != 0) {
            runCatching { postThreadMessageW?.invokeExact(tid, WM_QUIT, 0L, 0L) }
        }
        loopThread?.let { thread ->
            if (Thread.currentThread() !== thread) {
                runCatching { thread.join(1500L) }
            }
        }
        loopThread = null
        loopThreadId = 0
        failPendingCommands()
    }

    companion object {
        const val MOD_ALT = 0x0001
        const val MOD_CONTROL = 0x0002
        const val MOD_SHIFT = 0x0004
        const val MOD_WIN = 0x0008
        const val MOD_NOREPEAT = 0x4000
        private const val WM_HOTKEY = 0x0312
        private const val WM_QUIT = 0x0012
        private const val WM_APP = 0x8000
        private const val WM_FASERF_COMMAND = WM_APP + 0x42
        private const val PM_NOREMOVE = 0x0000
        private const val COMMAND_TIMEOUT_MS = 2000L

        /** Parses a human-readable hotkey combo like `CTRL+ALT+SPACE` into Win32 flags + VK code. */
        fun parseHotkeyCombo(raw: String): GlobalHotkeySpec? {
            val parts = raw.trim().uppercase().split("+").map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.isEmpty()) return null
            var modifiers = 0
            val keyPart = parts.last()
            for (mod in parts.dropLast(1)) {
                when (mod) {
                    "CTRL", "CONTROL" -> modifiers = modifiers or MOD_CONTROL
                    "ALT" -> modifiers = modifiers or MOD_ALT
                    "SHIFT" -> modifiers = modifiers or MOD_SHIFT
                    "WIN", "META", "SUPER" -> modifiers = modifiers or MOD_WIN
                    else -> return null
                }
            }
            if (modifiers == 0) return null
            val vk = virtualKeyCodeFor(keyPart) ?: return null
            val normalizedMods = buildList {
                if ((modifiers and MOD_CONTROL) != 0) add("CTRL")
                if ((modifiers and MOD_ALT) != 0) add("ALT")
                if ((modifiers and MOD_SHIFT) != 0) add("SHIFT")
                if ((modifiers and MOD_WIN) != 0) add("WIN")
            }
            return GlobalHotkeySpec(modifiers, vk, (normalizedMods + keyPart).joinToString("+"))
        }

        internal fun virtualKeyCodeFor(name: String): Int? = when {
            name.length == 1 && name[0] in 'A'..'Z' -> name[0].code
            name.length == 1 && name[0] in '0'..'9' -> name[0].code
            name == "SPACE" -> 0x20
            name == "ENTER" || name == "RETURN" -> 0x0D
            name == "TAB" -> 0x09
            name == "ESC" || name == "ESCAPE" -> 0x1B
            name == "LEFT" -> 0x25
            name == "UP" -> 0x26
            name == "RIGHT" -> 0x27
            name == "DOWN" -> 0x28
            name == "SLASH" || name == "/" -> 0xBF
            name == "COMMA" || name == "," -> 0xBC
            name == "PERIOD" || name == "." -> 0xBE
            name.startsWith("F") && name.drop(1).toIntOrNull() in 1..24 -> 0x6F + name.drop(1).toInt()
            else -> null
        }
    }
}
