// SPDX-License-Identifier: MIT
package de.faserf.desktop.linux

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.Closeable
import java.util.concurrent.atomic.AtomicLong

enum class LinuxPowerMode { ACTIVE, IDLE_BLANKED, SUSPENDED }

/**
 * Ultra-low-power state machine for Cevlon Linux TV OS:
 * - Safe default for 24/7 HA OS add-on and Dell Worker: pauses Compose animations/timers
 *   (`isIdlePaused = true`) and blanks HDMI (`wlr-randr --off`) without suspending host OS.
 * - Optional deep OS suspend (`systemctl suspend`) ONLY when `allowSystemSuspend = true`
 *   (dedicated iMac12,2 OS image mode).
 * - Instant wake (<300 ms) from HDMI-CEC, Companion `:8765`, Bluetooth/evdev, or HA.
 */
class LinuxPowerManager(
    private val idleSleepMinutes: Int = 5,
    private val allowSystemSuspend: Boolean = false,
    private val isPlaybackActive: () -> Boolean = { false },
    private val runCmd: (List<String>) -> Boolean = { cmd ->
        runCatching {
            val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
            p.waitFor() == 0
        }.getOrDefault(false)
    },
    private val listHdmiOutputs: () -> List<String> = { defaultDetectHdmiOutputs() },
    private val onClaimActiveSource: () -> Unit = {},
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) : Closeable {
    private val lastActivityMs = AtomicLong(clockMs())
    private val _mode = MutableStateFlow(LinuxPowerMode.ACTIVE)
    val mode: StateFlow<LinuxPowerMode> = _mode.asStateFlow()

    private val _isIdlePaused = MutableStateFlow(false)
    val isIdlePaused: StateFlow<Boolean> = _isIdlePaused.asStateFlow()

    private var watchJob: Job? = null

    fun start(scope: CoroutineScope, pollIntervalMs: Long = 15_000L) {
        if (idleSleepMinutes <= 0) return
        watchJob?.cancel()
        watchJob = scope.launch {
            while (isActive) {
                delay(pollIntervalMs)
                evaluateIdle()
            }
        }
    }

    fun recordActivity(source: String = "input"): Boolean {
        lastActivityMs.set(clockMs())
        return if (_mode.value != LinuxPowerMode.ACTIVE) {
            wake(reason = source)
            true
        } else {
            false
        }
    }

    fun evaluateIdle(nowMs: Long = clockMs()): Boolean {
        if (idleSleepMinutes <= 0) return false
        if (_mode.value != LinuxPowerMode.ACTIVE) return false
        if (isPlaybackActive()) {
            lastActivityMs.set(nowMs)
            return false
        }
        val idleMs = nowMs - lastActivityMs.get()
        if (idleMs >= idleSleepMinutes * 60_000L) {
            enterIdleBlank("idle-timeout")
            return true
        }
        return false
    }

    fun enterIdleBlank(reason: String = "manual") {
        if (_mode.value == LinuxPowerMode.IDLE_BLANKED || _mode.value == LinuxPowerMode.SUSPENDED) return
        _isIdlePaused.value = true
        _mode.value = LinuxPowerMode.IDLE_BLANKED
        for (out in listHdmiOutputs()) {
            runCmd(listOf("wlr-randr", "--output", out, "--off"))
        }
        if (allowSystemSuspend && reason == "tv-standby") {
            _mode.value = LinuxPowerMode.SUSPENDED
            runCmd(listOf("systemctl", "suspend"))
        }
    }

    fun onTvStandby() = enterIdleBlank(reason = "tv-standby")

    fun wake(reason: String = "wake") {
        lastActivityMs.set(clockMs())
        val wasInactive = _mode.value != LinuxPowerMode.ACTIVE
        _isIdlePaused.value = false
        _mode.value = LinuxPowerMode.ACTIVE
        if (wasInactive) {
            for (out in listHdmiOutputs()) {
                runCmd(listOf("wlr-randr", "--output", out, "--on"))
            }
            onClaimActiveSource()
        }
    }

    override fun close() {
        watchJob?.cancel()
        watchJob = null
    }

    companion object {
        fun defaultDetectHdmiOutputs(): List<String> = runCatching {
            val p = ProcessBuilder("wlr-randr").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader(Charsets.UTF_8).readText()
            p.waitFor()
            out.lineSequence()
                .mapNotNull { line ->
                    val name = line.substringBefore(' ').trim()
                    if (name.startsWith("HDMI-") || name.startsWith("DP-")) name else null
                }
                .distinct()
                .toList()
        }.getOrDefault(emptyList())
    }
}
