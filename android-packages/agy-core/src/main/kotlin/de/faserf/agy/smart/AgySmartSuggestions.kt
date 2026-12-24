// SPDX-License-Identifier: MIT
package de.faserf.agy.smart

import de.faserf.agy.mascot.ZeroGGreetings
import de.faserf.agy.model.AgyAccountQuota
import de.faserf.agy.model.AgyAlertEvent
import de.faserf.agy.model.AgyNodeInstance
import de.faserf.agy.model.AgySnapshot
import de.faserf.agy.quota.AgyQuotaSmartRanker

/**
 * Context-aware action recommended directly inside the launcher so agent interaction stays
 * snappy, practical, and zero-gimmick on both TV remotes and phones.
 */
data class AgySmartAction(
    val id: String,
    val labelEn: String,
    val labelDe: String,
    val kind: Kind,
    val payload: String = "",
) {
    enum class Kind {
        APPROVE_PROMPT,
        DECLINE_PROMPT,
        ASK_SUMMARY,
        FAILOVER_AND_RESUME,
        WAKE_NODE,
        COMPACT_AND_RESUME,
        QUICK_PROMPT,
    }

    fun label(lang: String): String =
        if (ZeroGGreetings.normalizeLang(lang) == "de") labelDe else labelEn
}

object AgySmartSuggestions {
    const val LOW_QUOTA_THRESHOLD_PCT = 15.0

    /**
     * Picks the highest-priority node to auto-focus when opening the Agents control center:
     * 1. Pending approval alert or `waitingForUser`
     * 2. Actively running node
     * 3. Caller's current selection if still present
     * 4. First online / standby node
     */
    fun pickBestFocusNode(
        snapshot: AgySnapshot,
        pendingAlert: AgyAlertEvent?,
        currentEntryId: String?,
    ): AgyNodeInstance? {
        val list = snapshot.instances
        if (list.isEmpty()) return null
        if (pendingAlert != null && pendingAlert.entryId.isNotBlank()) {
            list.firstOrNull { it.entryId == pendingAlert.entryId }?.let { return it }
        }
        list.firstOrNull { it.waitingForUser }?.let { return it }
        list.firstOrNull { it.running }?.let { return it }
        if (!currentEntryId.isNullOrBlank()) {
            list.firstOrNull { it.entryId == currentEntryId }?.let { return it }
        }
        return list.firstOrNull { it.online || it.sleepingIdle } ?: list.first()
    }

    /**
     * Builds concise, high-value contextual actions for the currently selected node & fleet state.
     */
    fun buildSmartActions(
        node: AgyNodeInstance?,
        accounts: List<AgyAccountQuota>,
        pendingAlert: AgyAlertEvent?,
        activeSessionId: String?,
    ): List<AgySmartAction> {
        if (pendingAlert != null || node?.waitingForUser == true) {
            return listOf(
                AgySmartAction(
                    id = "approve",
                    labelEn = "Approve & Continue",
                    labelDe = "Freigeben & Weiter",
                    kind = AgySmartAction.Kind.APPROVE_PROMPT,
                    payload = "Approved. Please continue.",
                ),
                AgySmartAction(
                    id = "decline",
                    labelEn = "Stop & Explain",
                    labelDe = "Stoppen & Erklären",
                    kind = AgySmartAction.Kind.DECLINE_PROMPT,
                    payload = "Stop here and explain the options briefly before changing anything.",
                ),
                AgySmartAction(
                    id = "summarize",
                    labelEn = "Summarize Changes",
                    labelDe = "Änderungen zusammenfassen",
                    kind = AgySmartAction.Kind.ASK_SUMMARY,
                    payload = "Summarize the current status and next step in 3 bullet points.",
                ),
            )
        }

        val effPct = node?.effectiveGeminiPct
        val quotaLow = node?.quotaExhausted == true || (effPct != null && effPct < LOW_QUOTA_THRESHOLD_PCT)
        if (node != null && quotaLow) {
            val best = AgyQuotaSmartRanker.recommendBestSwitch(accounts, node.activeAccount)
            if (best != null) {
                val pct = best.effectivePct?.toInt() ?: 0
                return listOf(
                    AgySmartAction(
                        id = "failover_resume",
                        labelEn = "Switch to ${best.tierLabel} ($pct%) & Resume",
                        labelDe = "Zu ${best.tierLabel} ($pct%) wechseln & weiter",
                        kind = AgySmartAction.Kind.FAILOVER_AND_RESUME,
                        payload = best.email,
                    ),
                    AgySmartAction(
                        id = "summarize",
                        labelEn = "Quick Status",
                        labelDe = "Kurzstatus",
                        kind = AgySmartAction.Kind.ASK_SUMMARY,
                        payload = "Give a 3-bullet status summary.",
                    ),
                )
            }
        }

        if (node != null && (!node.online || node.sleepingIdle)) {
            return listOf(
                AgySmartAction(
                    id = "wake_node",
                    labelEn = "Wake ${node.remoteName}",
                    labelDe = "${node.remoteName} aufwecken",
                    kind = AgySmartAction.Kind.WAKE_NODE,
                    payload = node.entryId,
                ),
            )
        }

        if (node?.running == true) {
            return buildList {
                add(
                    AgySmartAction(
                        id = "status_check",
                        labelEn = "Status Check",
                        labelDe = "Status prüfen",
                        kind = AgySmartAction.Kind.QUICK_PROMPT,
                        payload = "Briefly report progress and any blockers.",
                    ),
                )
                if (!activeSessionId.isNullOrBlank()) {
                    add(
                        AgySmartAction(
                            id = "compact_resume",
                            labelEn = "Compact Context",
                            labelDe = "Kontext komprimieren",
                            kind = AgySmartAction.Kind.COMPACT_AND_RESUME,
                            payload = activeSessionId,
                        ),
                    )
                }
            }
        }

        return listOf(
            AgySmartAction(
                id = "run_tests",
                labelEn = "Run Tests & Fix",
                labelDe = "Tests & Fixes",
                kind = AgySmartAction.Kind.QUICK_PROMPT,
                payload = "Run the relevant test suite and fix any failures cleanly.",
            ),
            AgySmartAction(
                id = "git_summary",
                labelEn = "Git Status & Diff",
                labelDe = "Git-Status & Diff",
                kind = AgySmartAction.Kind.QUICK_PROMPT,
                payload = "Summarize git status and recent changes concisely.",
            ),
            AgySmartAction(
                id = "health_logs",
                labelEn = "Check Logs",
                labelDe = "Logs prüfen",
                kind = AgySmartAction.Kind.QUICK_PROMPT,
                payload = "Check recent errors in logs and report actionable findings.",
            ),
        )
    }
}
