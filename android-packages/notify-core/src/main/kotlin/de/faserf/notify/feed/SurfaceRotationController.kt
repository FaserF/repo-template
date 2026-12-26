// SPDX-License-Identifier: MIT
package de.faserf.notify.feed

/**
 * Pure deterministic rotation controller shared by TV Screensaver, SmartFeed,
 * and Phone SmartSpace: handles manual D-Pad/swipe stepping, 20s pause cooldown,
 * and adaptive 2x dwell duration for urgent/live items.
 */
class SurfaceRotationController(
    private val defaultManualPauseMs: Long = 20_000L,
) {
    var index: Int = 0
        private set
    var pausedUntilMs: Long = 0L
        private set
    var lastAdvanceMs: Long = 0L
        private set

    fun step(delta: Int, itemCount: Int, nowMs: Long = System.currentTimeMillis(), pauseMs: Long = defaultManualPauseMs): Int {
        if (itemCount <= 0) {
            index = 0
            return 0
        }
        index = ((index + delta) % itemCount + itemCount) % itemCount
        lastAdvanceMs = nowMs
        if (pauseMs > 0L) pausedUntilMs = nowMs + pauseMs
        return index
    }

    fun autoAdvanceIfDue(
        itemCount: Int,
        activeItem: AmbientSurfaceItem?,
        baseIntervalSec: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (itemCount <= 1 || nowMs < pausedUntilMs) return false
        val dwellMs = dwellDurationMs(baseIntervalSec, activeItem)
        if (lastAdvanceMs <= 0L) {
            lastAdvanceMs = nowMs
            return false
        }
        if (nowMs - lastAdvanceMs < dwellMs) return false
        index = (index + 1) % itemCount
        lastAdvanceMs = nowMs
        return true
    }

    fun clamp(itemCount: Int) {
        index = if (itemCount <= 0) 0 else index.mod(itemCount)
    }

    fun remainingPauseMs(nowMs: Long = System.currentTimeMillis()): Long =
        (pausedUntilMs - nowMs).coerceAtLeast(0L)

    companion object {
        fun dwellDurationMs(baseIntervalSec: Int, item: AmbientSurfaceItem?): Long {
            val base = baseIntervalSec.coerceIn(5, 300) * 1_000L
            val mult = item?.dwellMultiplier?.coerceIn(1f, 3f) ?: 1f
            return (base * mult).toLong()
        }
    }
}
