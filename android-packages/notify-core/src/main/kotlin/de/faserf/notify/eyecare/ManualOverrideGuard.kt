// SPDX-License-Identifier: MIT
package de.faserf.notify.eyecare

/**
 * Pure-JVM guard preventing background automations from fighting manual user overrides.
 *
 * When a system setting drifts away from the last value written by automation within the
 * same natural [boundaryKey] (e.g. circadian stage, network SSID/VPN signature, charging
 * state), the channel enters a manual-override hold until either:
 * - the natural boundary changes,
 * - [cooldownMs] elapses (default `4 hours`), or
 * - [clearOverride] is called explicitly (e.g. user re-enables automation).
 */
class ManualOverrideGuard(
    private val defaultCooldownMs: Long = DEFAULT_COOLDOWN_MS,
) {
    private data class ChannelState(
        var lastWrittenValue: String? = null,
        var lastBoundaryKey: String? = null,
        var overriddenAtBoundary: String? = null,
        var overriddenUntilMs: Long = 0L,
    )

    private val lock = Any()
    private val channels = mutableMapOf<String, ChannelState>()

    /**
     * Checks whether automation should yield to a manual override for [channel].
     *
     * Automatically detects external drift when [lastWrittenValue] differs from
     * [currentSystemValue] on the same boundary, placing the channel on hold.
     */
    fun shouldYieldToManual(
        channel: String,
        currentSystemValue: String?,
        boundaryKey: String,
        nowMs: Long,
        cooldownMs: Long = defaultCooldownMs,
    ): Boolean = synchronized(lock) {
        val state = channels.getOrPut(channel) { ChannelState() }
        if (state.overriddenAtBoundary != null) {
            if (boundaryKey != state.overriddenAtBoundary || nowMs >= state.overriddenUntilMs) {
                state.overriddenAtBoundary = null
                state.overriddenUntilMs = 0L
                state.lastWrittenValue = null
                state.lastBoundaryKey = boundaryKey
            } else {
                return true
            }
        }

        val lastVal = state.lastWrittenValue
        val sameBoundary = state.lastBoundaryKey == boundaryKey
        if (sameBoundary && lastVal != null && currentSystemValue != null && currentSystemValue != lastVal) {
            state.overriddenAtBoundary = boundaryKey
            state.overriddenUntilMs = nowMs + cooldownMs.coerceAtLeast(0L)
            state.lastWrittenValue = null
            return true
        }

        if (!sameBoundary) {
            state.lastBoundaryKey = boundaryKey
            state.lastWrittenValue = null
        }
        return false
    }

    /** Explicitly records a manual user override until boundary change or [cooldownMs] elapses. */
    fun markManualOverride(
        channel: String,
        boundaryKey: String,
        nowMs: Long,
        cooldownMs: Long = defaultCooldownMs,
    ) = synchronized(lock) {
        val state = channels.getOrPut(channel) { ChannelState() }
        state.overriddenAtBoundary = boundaryKey
        state.overriddenUntilMs = nowMs + cooldownMs.coerceAtLeast(0L)
        state.lastBoundaryKey = boundaryKey
        state.lastWrittenValue = null
    }

    /** Records the value just written by automation so subsequent external drift can be detected. */
    fun recordAutomationWrite(
        channel: String,
        writtenValue: String,
        boundaryKey: String,
    ) = synchronized(lock) {
        val state = channels.getOrPut(channel) { ChannelState() }
        state.lastWrittenValue = writtenValue
        state.lastBoundaryKey = boundaryKey
    }

    /** Clears any active manual override and tracked write state for [channel]. */
    fun clearOverride(channel: String) {
        synchronized(lock) {
            channels.remove(channel)
        }
    }

    /** Returns `true` if [channel] is currently held by an active manual override. */
    fun isOverridden(channel: String, boundaryKey: String, nowMs: Long): Boolean = synchronized(lock) {
        val state = channels[channel] ?: return false
        val activeBoundary = state.overriddenAtBoundary ?: return false
        if (boundaryKey != activeBoundary || nowMs >= state.overriddenUntilMs) {
            state.overriddenAtBoundary = null
            state.overriddenUntilMs = 0L
            return false
        }
        return true
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS: Long = 4L * 3_600_000L
    }
}
