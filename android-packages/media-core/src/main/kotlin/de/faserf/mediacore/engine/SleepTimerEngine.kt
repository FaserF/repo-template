// SPDX-License-Identifier: MIT
package de.faserf.mediacore.engine

import kotlin.math.max

enum class SleepTimerMode { OFF, COUNTDOWN, END_OF_TRACK }

data class SleepTimerSnapshot(
    val mode: SleepTimerMode,
    val remainingMs: Long,
    val gainMultiplier: Float,
    val shouldPause: Boolean,
)

/**
 * Deterministic sleep timer supporting countdown minutes, end-of-track stop,
 * and a smooth quadratic fade-out over the final 15 seconds.
 */
class SleepTimerEngine(private val fadeWindowMs: Long = 15_000L) {
    var mode: SleepTimerMode = SleepTimerMode.OFF
        private set
    private var deadlineMs: Long = 0L

    fun startMinutes(minutes: Int, nowMs: Long) {
        if (minutes <= 0) {
            cancel()
            return
        }
        mode = SleepTimerMode.COUNTDOWN
        deadlineMs = nowMs + minutes * 60_000L
    }

    fun startEndOfTrack() {
        mode = SleepTimerMode.END_OF_TRACK
        deadlineMs = 0L
    }

    fun cancel() {
        mode = SleepTimerMode.OFF
        deadlineMs = 0L
    }

    fun onTrackEnded(): Boolean {
        if (mode != SleepTimerMode.END_OF_TRACK) return false
        cancel()
        return true
    }

    fun tick(nowMs: Long): SleepTimerSnapshot = when (mode) {
        SleepTimerMode.OFF -> SleepTimerSnapshot(mode, 0L, 1.0f, false)
        SleepTimerMode.END_OF_TRACK -> SleepTimerSnapshot(mode, 0L, 1.0f, false)
        SleepTimerMode.COUNTDOWN -> {
            val remaining = max(0L, deadlineMs - nowMs)
            if (remaining == 0L) {
                cancel()
                SleepTimerSnapshot(SleepTimerMode.OFF, 0L, 0.0f, true)
            } else {
                val gain = if (remaining >= fadeWindowMs) {
                    1.0f
                } else {
                    val ratio = remaining.toFloat() / max(1L, fadeWindowMs).toFloat()
                    (ratio * ratio).coerceIn(0.0f, 1.0f)
                }
                SleepTimerSnapshot(SleepTimerMode.COUNTDOWN, remaining, gain, false)
            }
        }
    }
}
