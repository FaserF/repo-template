// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class DisplayMode(val id: Int, val width: Int, val height: Int, val refreshRate: Double) {
    fun describe(): String = "${width}x$height@${"%.3f".format(Locale.ROOT, refreshRate)}"
}

data class DisplayInfo(
    val modes: List<DisplayMode>,
    val current: DisplayMode?,
    val hdrSupported: Boolean,
    val hdrEnabled: Boolean,
)

data class OutputPlan(
    val frameRate: Double?,
    val mode: DisplayMode?,
    val enableHdr: Boolean,
    val hdr: Boolean,
    val hdrOutput: Boolean,
    val audioPassthrough: Boolean,
    val switchDelaySeconds: Int = 0,
)

data class DeviceFeatures(val hdr: Boolean, val audioPassthrough: Boolean)

interface DisplayOutputSink {
    fun holdForDisplay(hold: Boolean)
    fun setDisplayFps(fps: Double?)
    fun setHdrOutput(enabled: Boolean, done: (Boolean) -> Unit = {})
    fun setSdrWhite(nits: Double?)
    fun setAudioPassthrough(enabled: Boolean)
}

interface PlaybackOutputHost {
    suspend fun display(): DisplayInfo
    suspend fun apply(plan: OutputPlan): Boolean
    fun restore()
}

class DisplayRestore(var modeChanged: Boolean = false, var hdrChanged: Boolean = false) {
    val anyChanged: Boolean get() = modeChanged || hdrChanged
    fun restoreAll(restoreHdr: () -> Boolean, restoreMode: () -> Boolean) {
        if (hdrChanged) restoreHdr()
        if (modeChanged) restoreMode()
    }
}

suspend fun heldSwitch(
    display: CoroutineDispatcher,
    switch: () -> Boolean,
    settle: suspend () -> Unit,
    release: () -> Unit,
) {
    try {
        if (withContext(display) { switch() }) settle()
    } finally {
        release()
    }
}

/** Serialized refresh-rate matching and Windows HDR dynamic range manager. */
class WindowsDisplayMatching(
    private val window: () -> Long,
    private val backend: DisplayRecovery.Backend = RegistryRecoveryBackend(),
    private val onEvent: (name: String, detail: Map<String, Any?>) -> Unit = { _, _ -> },
) : AutoCloseable {
    private val thread: ExecutorService = Executors.newSingleThreadExecutor {
        Thread(it, "display-matching").apply { isDaemon = true }
    }
    private val dispatcher = thread.asCoroutineDispatcher()
    private val shutdownHook = Thread(::close, "display-restore")
    private val holds = AtomicInteger()

    private var display: WindowsDisplay? = null
    private var switchedTo: WindowsDisplay.Mode? = null
    private var modeDisplay: WindowsDisplay? = null
    private var originalMode: WindowsDisplay.Mode? = null
    private var hdrDisplay: WindowsDisplay? = null
    private var originalHdr: Boolean? = null
    private val restore = DisplayRestore()
    private var modeLive = false
    private var hdrLive = false

    init {
        Runtime.getRuntime().addShutdownHook(shutdownHook)
        post("recovery") { recover() }
    }

    fun features(): DeviceFeatures {
        val current = runCatching { window().takeIf { it != 0L }?.let(WindowsDisplay::forWindow) }.getOrNull()
        return DeviceFeatures(hdr = current?.hdr()?.supported == true, audioPassthrough = true)
    }

    fun host(sink: DisplayOutputSink): PlaybackOutputHost = object : PlaybackOutputHost {
        override suspend fun display(): DisplayInfo {
            val hwnd = window()
            return withContext(dispatcher) { read(hwnd) }
        }

        override suspend fun apply(plan: OutputPlan): Boolean {
            sink.setAudioPassthrough(plan.audioPassthrough)
            if (thread.isShutdown) return false
            val hold = holds.incrementAndGet()
            val hdrTaken = CompletableDeferred<Boolean>()
            heldSwitch(
                dispatcher,
                switch = { applyPlan(plan, sink) { hdrTaken.complete(it) } },
                settle = { delay(plan.switchDelaySeconds.coerceAtLeast(0) * 1000L) },
                release = { if (holds.get() == hold) sink.holdForDisplay(false) },
            )
            return hdrTaken.await()
        }

        override fun restore() = post("restore") { restoreDisplay(sink) }
    }

    fun notifyDisplayChanged() = post("recovery") { recover() }

    override fun close() {
        if (thread.isShutdown) return
        runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        post("restore") { restoreDisplay(null) }
        thread.shutdown()
        thread.awaitTermination(15, TimeUnit.SECONDS)
    }

    private fun post(what: String, block: () -> Unit) {
        if (thread.isShutdown) return
        thread.execute { runCatching(block).onFailure { onEvent("displayError", mapOf("op" to what, "error" to it.message)) } }
    }

    private fun read(hwnd: Long): DisplayInfo {
        restoreDisplay(null)
        val current = WindowsDisplay.forWindow(hwnd).also { display = it }
        val hdr = current.hdr()
        return DisplayInfo(
            modes = current.modes().map { it.toDisplayMode() },
            current = current.currentMode()?.toDisplayMode(),
            hdrSupported = hdr?.supported == true,
            hdrEnabled = hdr?.enabled == true,
        )
    }

    private fun applyPlan(plan: OutputPlan, sink: DisplayOutputSink, hdrTaken: (Boolean) -> Unit): Boolean {
        val active = display ?: run { sink.setHdrOutput(plan.hdrOutput, hdrTaken); return false }
        val mode = plan.mode
        val held = plan.enableHdr != (originalHdr != null) ||
            (if (mode == null) switchedTo != null else switchedTo?.frequency != mode.id)
        if (held) sink.holdForDisplay(true)
        val (hdrSet, modeSet) = applySwitch(active, plan, sink)
        sink.setHdrOutput(plan.hdrOutput, hdrTaken)
        val currentMode = active.currentMode()
        val hdrEnabled = active.hdr()?.enabled
        if (modeSet != null) sink.setDisplayFps(if (switchedTo != null) currentMode?.refreshHz else null)
        val sdrWhite = if (plan.hdrOutput && hdrEnabled == true) active.sdrWhiteNits() else null
        sink.setSdrWhite(sdrWhite)
        onEvent("displayApplied", mapOf("mode" to mode?.describe(), "hdrSet" to hdrSet, "modeSet" to modeSet, "held" to held))
        return held
    }

    private fun applySwitch(active: WindowsDisplay, plan: OutputPlan, sink: DisplayOutputSink): Pair<Boolean?, Boolean?> {
        var hdrSet: Boolean? = null
        var modeSet: Boolean? = null
        if (plan.enableHdr != (originalHdr != null)) {
            hdrSet = if (plan.enableHdr) setHdr(active, true) else restoreHdr(sink)
            if (switchedTo != null && active.currentMode()?.frequency != switchedTo?.frequency) {
                modeRestored()
                if (plan.mode == null) modeSet = true
            }
        }
        val mode = plan.mode
        if (mode == null) {
            if (originalMode != null) modeSet = restoreMode()
        } else if (switchedTo?.frequency != mode.id) {
            modeSet = setMode(active, WindowsDisplay.Mode(mode.width, mode.height, mode.id, mode.refreshRate))
        }
        return hdrSet to modeSet
    }

    private fun restoreDisplay(sink: DisplayOutputSink?) {
        val active = display ?: modeDisplay ?: hdrDisplay
        display = null
        if (active == null || !restore.anyChanged) return
        var hdr: Boolean? = null
        var mode: Boolean? = null
        restore.restoreAll(restoreHdr = { restoreHdr(sink).also { hdr = it } }, restoreMode = { restoreMode().also { mode = it } })
        if (mode == true) sink?.setDisplayFps(null)
        onEvent("displayRestored", mapOf("modeRestored" to mode, "hdrRestored" to hdr))
    }

    private fun setMode(active: WindowsDisplay, target: WindowsDisplay.Mode): Boolean {
        val wasChanged = originalMode != null
        if (!wasChanged) { originalMode = active.currentMode() ?: return false; modeDisplay = active }
        val original = originalMode ?: return false
        val device = modeDisplay?.device ?: return false
        if (!DisplayRecovery.prepareMode(backend, device, original.width.toLong(), original.height.toLong(), original.frequency.toLong())) {
            if (!wasChanged) clearMode(); return false
        }
        modeLive = true
        val changed = active.setMode(target)
        if (changed) {
            DisplayRecovery.finalize(backend, DisplayRecovery.Kind.MODE, true); switchedTo = target; restore.modeChanged = true
        } else if (!wasChanged) {
            val done = DisplayRecovery.finalize(backend, DisplayRecovery.Kind.MODE, false)
            modeLive = false; clearMode()
            if (!done) DisplayRecovery.markTakeoverEligible(backend, DisplayRecovery.Kind.MODE)
        }
        return changed
    }

    private fun restoreMode(): Boolean {
        val target = modeDisplay ?: return false
        if (!target.restoreMode()) { modeLive = false; DisplayRecovery.markTakeoverEligible(backend, DisplayRecovery.Kind.MODE); return false }
        modeRestored(); return true
    }

    private fun modeRestored() {
        clearMode()
        val done = DisplayRecovery.complete(backend, DisplayRecovery.Kind.MODE)
        modeLive = false
        if (!done) DisplayRecovery.markTakeoverEligible(backend, DisplayRecovery.Kind.MODE)
    }

    private fun clearMode() { originalMode = null; modeDisplay = null; switchedTo = null; restore.modeChanged = false }

    private fun setHdr(active: WindowsDisplay, enabled: Boolean): Boolean {
        if (originalHdr != null && hdrDisplay?.device != active.device && !restoreHdr(null)) return false
        val wasChanged = originalHdr != null
        val target = if (wasChanged) hdrDisplay ?: active else active
        if (!wasChanged) { originalHdr = target.hdr()?.enabled ?: return false; hdrDisplay = target }
        val original = originalHdr ?: return false
        if (!DisplayRecovery.prepareHdr(backend, target.device, original)) { if (!wasChanged) clearHdr(); return false }
        hdrLive = true
        val set = target.setHdr(enabled)
        if (set || target.hdr()?.enabled != original) {
            DisplayRecovery.finalize(backend, DisplayRecovery.Kind.HDR, true); restore.hdrChanged = true
        } else if (!wasChanged) {
            val done = DisplayRecovery.finalize(backend, DisplayRecovery.Kind.HDR, false)
            hdrLive = false; clearHdr()
            if (!done) DisplayRecovery.markTakeoverEligible(backend, DisplayRecovery.Kind.HDR)
        }
        return set
    }

    private fun restoreHdr(sink: DisplayOutputSink?): Boolean {
        val original = originalHdr ?: return false
        val target = hdrDisplay ?: return false
        if (sink != null) { sink.setHdrOutput(false); Thread.sleep(200L) }
        val state = target.hdr()
        if (state == null || (state.enabled != original && !target.setHdr(original))) {
            hdrLive = false; DisplayRecovery.markTakeoverEligible(backend, DisplayRecovery.Kind.HDR); return false
        }
        clearHdr()
        val done = DisplayRecovery.complete(backend, DisplayRecovery.Kind.HDR)
        hdrLive = false
        if (!done) DisplayRecovery.markTakeoverEligible(backend, DisplayRecovery.Kind.HDR)
        return true
    }

    private fun clearHdr() { originalHdr = null; hdrDisplay = null; restore.hdrChanged = false }

    private fun recover() {
        if ((modeLive && hdrLive) || !backend.recordExists()) return
        val completed = DisplayRecovery.recover(backend, modeLive, hdrLive)
        onEvent("displayRecovered", mapOf("completed" to completed, "modeLive" to modeLive, "hdrLive" to hdrLive))
    }

    private companion object {
        fun WindowsDisplay.Mode.toDisplayMode() =
            DisplayMode(id = frequency, width = width, height = height, refreshRate = WindowsDisplay.refreshOf(frequency))
    }
}
