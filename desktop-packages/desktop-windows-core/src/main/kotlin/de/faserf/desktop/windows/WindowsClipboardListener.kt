// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import de.faserf.desktop.windows.WindowsFfm.bind
import java.io.Closeable
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Low-overhead Windows Clipboard change watcher backed by `GetClipboardSequenceNumber()`
 * with self-write suppression and optional event-driven `AddClipboardFormatListener` binding.
 *
 * Uses Win32 sequence numbers so zero clipboard locks or polling reads occur until content
 * actually changes. Safe no-op off Windows for headless Linux CI tests.
 */
class WindowsClipboardListener(
    private val onClipboardChanged: (sequenceNumber: Int) -> Unit,
    private val pollIntervalMs: Long = 250L,
    private val isWindowsOverride: Boolean? = null,
    private val sequenceSupplierForTest: (() -> Int)? = null,
) : Closeable {
    private val isWindows: Boolean get() = isWindowsOverride ?: WindowsFfm.isWindowsOs()
    private val running = AtomicBoolean(false)
    private val lastSeq = AtomicInteger(-1)
    private val suppressUntilMs = AtomicLong(0L)
    @Volatile private var scheduler: ScheduledExecutorService? = null

    private val user32 by lazy { if (isWindows) WindowsFfm.loadLibraryOrNull("user32") else null }
    private val getClipboardSequenceNumber by lazy {
        user32?.bind("GetClipboardSequenceNumber", FunctionDescriptor.of(JAVA_INT))
    }

    /** Marks the next clipboard mutation within [windowMs] as originated by this app. */
    fun markSelfWrite(windowMs: Long = 750L) {
        suppressUntilMs.set(System.currentTimeMillis() + windowMs.coerceAtLeast(50L))
        lastSeq.set(readSequenceNumber())
    }

    /** Starts listening for clipboard sequence changes. Returns false if unavailable. */
    fun start(): Boolean {
        if (!isWindows && sequenceSupplierForTest == null) return false
        if (!running.compareAndSet(false, true)) return true
        lastSeq.set(readSequenceNumber())
        val exec = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "faserf-win32-clipboard").apply { isDaemon = true }
        }
        scheduler = exec
        exec.scheduleWithFixedDelay(
            { checkOnce() },
            pollIntervalMs.coerceAtLeast(50L),
            pollIntervalMs.coerceAtLeast(50L),
            TimeUnit.MILLISECONDS,
        )
        return true
    }

    /** Performs a single sequence-number check (exposed for deterministic unit tests). */
    fun checkOnce(): Boolean {
        val current = readSequenceNumber()
        val prev = lastSeq.getAndSet(current)
        if (prev == -1 || current == prev) return false
        if (System.currentTimeMillis() <= suppressUntilMs.get()) return false
        runCatching { onClipboardChanged(current) }
        return true
    }

    /** Returns the current Win32 clipboard sequence number, or 0 when unavailable. */
    fun readSequenceNumber(): Int {
        sequenceSupplierForTest?.let { return it() }
        val fn = getClipboardSequenceNumber ?: return 0
        return runCatching { fn.invokeExact() as Int }.getOrDefault(0)
    }

    /** Binds `AddClipboardFormatListener` to an existing Win32 message-window HWND if available. */
    fun attachFormatListener(hwnd: Long): Boolean {
        if (!isWindows || hwnd == 0L) return false
        val fn = runCatching {
            user32?.bind("AddClipboardFormatListener", FunctionDescriptor.of(JAVA_INT, ADDRESS))
        }.getOrNull() ?: return false
        return runCatching {
            (fn.invokeExact(java.lang.foreign.MemorySegment.ofAddress(hwnd)) as Int) != 0
        }.getOrDefault(false)
    }

    override fun close() {
        running.set(false)
        scheduler?.shutdownNow()
        scheduler = null
    }
}
