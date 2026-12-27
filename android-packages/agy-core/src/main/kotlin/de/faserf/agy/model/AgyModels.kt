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
 * Triaged state of an agent/chat session across the unified fleet.
 */
enum class AgyTriageState(val wireValue: String) {
    NEEDS_INPUT("needs_input"),
    WAITING_APPROVAL("waiting_approval"),
    BLOCKED_QUOTA("blocked_quota"),
    ERROR("error"),
    RUNNING("running"),
    DONE("done"),
    IDLE("idle"),
    ARCHIVED("archived"),
    ;

    val needsAttention: Boolean
        get() = this == NEEDS_INPUT || this == WAITING_APPROVAL || this == BLOCKED_QUOTA || this == ERROR

    companion object {
        fun fromWire(raw: String?): AgyTriageState {
            val norm = raw.orEmpty().trim().lowercase()
            return entries.firstOrNull { it.wireValue == norm } ?: when {
                norm.contains("wait") || norm.contains("input") -> NEEDS_INPUT
                norm.contains("approv") || norm.contains("permission") -> WAITING_APPROVAL
                norm.contains("quota") -> BLOCKED_QUOTA
                norm.contains("err") || norm.contains("fail") -> ERROR
                norm.contains("run") || norm.contains("busy") -> RUNNING
                norm.contains("done") || norm.contains("complete") -> DONE
                norm.contains("archiv") -> ARCHIVED
                else -> IDLE
            }
        }
    }
}

/**
 * Origin backend of a unified session item.
 */
enum class AgySessionSource(val wireValue: String) {
    AGY("agy"),
    SWARM("swarm"),
    PASEO("paseo"),
    HERMES("hermes"),
    ;

    companion object {
        fun fromWire(raw: String?): AgySessionSource {
            val norm = raw.orEmpty().trim().lowercase()
            return entries.firstOrNull { it.wireValue == norm } ?: when {
                norm.contains("swarm") || norm.contains("subagent") -> SWARM
                norm.contains("paseo") || norm.contains("opencode") -> PASEO
                norm.contains("hermes") -> HERMES
                else -> AGY
            }
        }
    }
}

/**
 * Selectable option inside a structured pending question.
 */
data class AgyQuestionOption(
    val index: Int,
    val label: String,
    val recommended: Boolean = false,
)

/**
 * Structured question / plan-approval / permission request awaiting user input.
 */
data class AgyPendingQuestion(
    val questionId: String = "",
    val kind: String = "free_text",
    val prompt: String = "",
    val multiSelect: Boolean = false,
    val options: List<AgyQuestionOption> = emptyList(),
)

/**
 * Single checklist item emitted by `update_steps`.
 */
data class AgyStepItem(
    val title: String,
    val status: String = "pending",
)

/**
 * Triage counters returned alongside `agy_headless/fleet_sessions`.
 */
data class AgyFleetCounts(
    val needsInput: Int = 0,
    val waitingApproval: Int = 0,
    val blockedQuota: Int = 0,
    val error: Int = 0,
    val running: Int = 0,
    val done: Int = 0,
    val idle: Int = 0,
    val archived: Int = 0,
    val total: Int = 0,
) {
    val attentionTotal: Int
        get() = needsInput + waitingApproval + blockedQuota + error
}

/**
 * Chat / agent session metadata from `agy_headless/sessions` or `agy_headless/fleet_sessions`.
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
    val source: AgySessionSource = AgySessionSource.AGY,
    val nodeEntryId: String = entryId,
    val nodeName: String = "",
    val triageState: AgyTriageState = AgyTriageState.IDLE,
    val summary1l: String = "",
    val summarySource: String = "local_heuristic",
    val summaryHash: String = "",
    val pendingQuestion: AgyPendingQuestion? = null,
    val steps: List<AgyStepItem> = emptyList(),
    val parentSessionId: String? = null,
    val childSessionIds: List<String> = emptyList(),
    val swarmRole: String? = null,
    val contextPct: Double? = null,
    val model: String = "",
    val mode: String = "",
    val archived: Boolean = false,
    val muted: Boolean = false,
)

/**
 * Unified multi-node fleet sessions payload returned by `agy_headless/fleet_sessions`.
 */
data class AgyFleetSessionsSnapshot(
    val sessions: List<AgyChatSession> = emptyList(),
    val counts: AgyFleetCounts = AgyFleetCounts(),
    val projects: List<String> = emptyList(),
    val nodes: List<String> = emptyList(),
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
