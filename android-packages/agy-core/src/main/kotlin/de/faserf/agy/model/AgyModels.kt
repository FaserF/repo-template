// SPDX-License-Identifier: MIT
package de.faserf.agy.model

/**
 * Snapshot of a single Antigravity Headless node reported by `ha-agy-headless`.
 */
data class AgyNodeInstance(
    val entryId: String,
    val name: String,
    val node: String = "",
    val remoteName: String = name,
    val instanceType: String = "remote",
    val runtime: String = "docker",
    val online: Boolean = false,
    val running: Boolean = false,
    val state: String = "offline",
    val sleepingIdle: Boolean = false,
    val version: String = "",
    val cliVersion: String = "",
    val activeAccount: String = "",
    val gemini5hPct: Double? = null,
    val geminiWeeklyPct: Double? = null,
    val claude5hPct: Double? = null,
    val claudeWeeklyPct: Double? = null,
    val geminiResetIso: String? = null,
    val weeklyResetIso: String? = null,
    val quotaExhausted: Boolean = false,
    val tosHealthy: Boolean = true,
    val activeSessionId: String? = null,
    val waitingForUser: Boolean = false,
    val waitingPrompt: String = "",
    val unfinishedTasksCount: Int = 0,
    val batteryPct: Int? = null,
    val charging: Boolean? = null,
    val tempC: Double? = null,
    val powerProfile: String = "",
    val clusterEnabled: Boolean = false,
    val webUrl: String = "",
) {
    val isAndroidNode: Boolean
        get() = runtime.contains("android", ignoreCase = true) ||
            node.contains("pixel", ignoreCase = true) ||
            remoteName.contains("android", ignoreCase = true)

    val effectiveGeminiPct: Double?
        get() = when {
            gemini5hPct != null && geminiWeeklyPct != null -> minOf(gemini5hPct, geminiWeeklyPct)
            gemini5hPct != null -> gemini5hPct
            else -> geminiWeeklyPct
        }

    val needsAttention: Boolean
        get() = waitingForUser || quotaExhausted || !tosHealthy || (!online && !sleepingIdle)
}

/**
 * Account entry inside the global Antigravity quota pool.
 */
data class AgyAccountQuota(
    val email: String,
    val planTier: String = "unknown",
    val tierLabel: String = "Unknown",
    val rankTier: Int = 0,
    val gemini5hPct: Double? = null,
    val geminiWeeklyPct: Double? = null,
    val claude5hPct: Double? = null,
    val claudeWeeklyPct: Double? = null,
    val effectivePct: Double? = null,
    val status: String = "unknown",
    val cooldownUntilIso: String? = null,
    val weeklyResetIso: String? = null,
    val availableAtIso: String? = null,
    val isActive: Boolean = false,
) {
    val isHealthy: Boolean
        get() = status == "ok" && (effectivePct == null || effectivePct > 0.01)

    val isTosViolation: Boolean
        get() = status == "tos_violation"
}

/**
 * Aggregated fleet snapshot returned by `agy_headless/snapshot`.
 */
data class AgySnapshot(
    val instances: List<AgyNodeInstance> = emptyList(),
    val accounts: List<AgyAccountQuota> = emptyList(),
    val runningCount: Int = 0,
    val attentionCount: Int = 0,
    val fetchedAtMs: Long = 0L,
) {
    val hasAnyActivityOrIssue: Boolean
        get() = runningCount > 0 || attentionCount > 0 || instances.any { it.needsAttention }

    val allAccountsExhausted: Boolean
        get() = accounts.isNotEmpty() && accounts.none { it.isHealthy }
}

/**
 * Chat / agent session metadata from `agy_headless/sessions`.
 */
data class AgyChatSession(
    val id: String,
    val title: String,
    val project: String = "",
    val updatedAt: String = "",
    val pinned: Boolean = false,
    val status: String = "idle",
    val messageCount: Int = 0,
    val entryId: String = "",
)

/**
 * Bundled sessions + discovered projects returned by `agy_headless/sessions`.
 */
data class AgySessionsPayload(
    val sessions: List<AgyChatSession> = emptyList(),
    val projects: List<String> = emptyList(),
)

/**
 * Individual turn inside an agent session transcript (`agy_headless/session_history`).
 */
data class AgyChatMessage(
    val id: String,
    val role: String,
    val content: String,
    val timestamp: String = "",
)

/**
 * Real-time notification or approval request emitted by Home Assistant.
 */
data class AgyAlertEvent(
    val entryId: String = "",
    val nodeName: String = "",
    val sessionId: String? = null,
    val kind: String = "approval_required",
    val title: String = "",
    val prompt: String = "",
    val isDestructive: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis(),
)

/**
 * Local status of an Android 17+ AVF Debian node reachable on `http://127.0.0.1:7681`.
 */
data class AgyLocalAndroidStatus(
    val reachable: Boolean = false,
    val installed: Boolean = false,
    val running: Boolean = false,
    val node: String = "pixel",
    val remoteName: String = "Pixel Android",
    val version: String = "",
    val cliVersion: String = "",
    val batteryPct: Int? = null,
    val charging: Boolean? = null,
    val tempC: Double? = null,
    val powerProfile: String = "",
    val clusterEnabled: Boolean = false,
    val reposCount: Int = 0,
    val bootstrapStaged: Boolean = false,
)
