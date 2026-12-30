// SPDX-License-Identifier: MIT
package de.faserf.cast.handoff

/**
 * Centralized freshness, self-echo suppression, and label sanitization rules for cross-device
 * Live Activities and remote TV/PC MiniPlayer controls across Phone, TV, and Desktop.
 */
object LiveActivityFreshnessPolicy {
    const val PAUSED_FRESHNESS_MS = 600_000L // 10 min paused visibility window
    const val PLAYING_FRESHNESS_MS = 900_000L // 15 min active heartbeat timeout

    private val INACTIVE_STATES = setOf("", "idle", "off", "standby", "unavailable", "stopped", "dismissed")

    fun isInactiveState(rawState: String?): Boolean =
        rawState?.trim()?.lowercase().orEmpty() in INACTIVE_STATES

    fun isSelfDevice(
        candidateId: String,
        candidateName: String,
        localDeviceId: String,
        localDeviceName: String,
    ): Boolean {
        val cid = candidateId.trim()
        if (cid.isEmpty()) return true
        if (localDeviceId.isNotBlank() && cid == localDeviceId.trim()) return true
        val cname = candidateName.trim()
        return localDeviceName.isNotBlank() && cname.isNotEmpty() && cname.equals(localDeviceName.trim(), ignoreCase = true)
    }

    fun isFreshRemoteSession(
        isPlaying: Boolean,
        state: String?,
        updatedAtMs: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (state != null && isInactiveState(state)) return false
        if (updatedAtMs <= 0L) return false
        val ageMs = (nowMs - updatedAtMs).coerceAtLeast(0L)
        return ageMs <= if (isPlaying) PLAYING_FRESHNESS_MS else PAUSED_FRESHNESS_MS
    }

    fun sanitizeDeviceName(rawName: String?, fallback: String): String =
        rawName?.trim()?.takeIf { it.isNotBlank() && !it.equals("Device", ignoreCase = true) } ?: fallback

    fun sanitizeAppLabel(rawAppLabel: String?, deviceName: String): String =
        rawAppLabel?.trim()?.takeUnless {
            it.isEmpty() || it.equals("Device", ignoreCase = true) || it.equals(deviceName.trim(), ignoreCase = true)
        }.orEmpty()
}
