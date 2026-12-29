// SPDX-License-Identifier: MIT
package de.faserf.designsystem.dpad

import android.os.SystemClock
import androidx.compose.ui.input.key.Key

/** Result of evaluating a D-pad key event against [DpadNavigationGuard]. */
enum class DpadKeyDecision {
    /** Execute the guarded navigation action and consume the event (`true`). */
    ALLOW,

    /** Suppress the repeat/bounce event AND consume it (`true`) so Compose 2D search never fires. */
    CONSUME_SUPPRESSED,

    /** Unrelated key or non-KeyDown event; pass through (`false`). */
    IGNORE,
}

/**
 * Prevents D-pad double/triple jumps caused by unconsumed key repeats, remote bounce, or
 * in-flight async focus transitions.
 *
 * Always return `true` from `onPreviewKeyEvent` for BOTH [DpadKeyDecision.ALLOW] and
 * [DpadKeyDecision.CONSUME_SUPPRESSED].
 */
class DpadNavigationGuard(
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val nowMs: () -> Long = { SystemClock.uptimeMillis() },
) {
    private var lastAcceptedMs: Long = Long.MIN_VALUE

    fun evaluate(
        key: Key,
        isKeyDown: Boolean,
        repeatCount: Int,
        handledKeys: Set<Key>,
    ): DpadKeyDecision {
        if (key !in handledKeys || !isKeyDown) return DpadKeyDecision.IGNORE
        if (repeatCount > 0) return DpadKeyDecision.CONSUME_SUPPRESSED
        val now = nowMs()
        if (lastAcceptedMs != Long.MIN_VALUE && (now - lastAcceptedMs) in 0 until cooldownMs) {
            return DpadKeyDecision.CONSUME_SUPPRESSED
        }
        lastAcceptedMs = now
        return DpadKeyDecision.ALLOW
    }

    /** Records that an external/async focus transition just started so immediate presses wait out [cooldownMs]. */
    fun markTransition() {
        lastAcceptedMs = nowMs()
    }

    fun reset() {
        lastAcceptedMs = Long.MIN_VALUE
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS = 135L
        const val HEADER_DOWN_COOLDOWN_MS = 150L
    }
}
