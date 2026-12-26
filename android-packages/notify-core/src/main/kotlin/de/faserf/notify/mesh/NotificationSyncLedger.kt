// SPDX-License-Identifier: MIT
package de.faserf.notify.mesh

import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.SyncState
import java.util.concurrent.ConcurrentHashMap

/** Result of dismissing a notification in the cross-device mesh. */
data class DismissOutcome(
    val envelope: NotificationEnvelope,
    val cancelOriginOsKeys: Map<String, String>,
    val recordNegativeWeight: Boolean,
)

/**
 * Pure-JVM cross-device notification sync ledger with:
 * - Semantic/key deduplication merging `originOsKeys` across Phone/TV/Windows/Redroid/PWA
 * - 7-day retention for `Dismissed` tab (`DISMISSED_AI` and `DISMISSED_USER`)
 * - Symmetric manual dismiss (cancels all origin OS keys) vs AI soft-dismiss (feedback enabled)
 */
class NotificationSyncLedger(
    private val dismissedRetentionMs: Long = SEVEN_DAYS_MS,
) {
    private val items = ConcurrentHashMap<String, NotificationEnvelope>()

    fun upsert(incoming: NotificationEnvelope, nowMs: Long = System.currentTimeMillis()): NotificationEnvelope {
        val key = incoming.meshDedupKey.ifBlank { "${incoming.source.wireName}:${incoming.effectiveId}" }
        val merged = items.compute(key) { _, existing ->
            if (existing == null) {
                incoming.copy(meshDedupKey = key, timestampMs = if (incoming.timestampMs > 0L) incoming.timestampMs else nowMs)
            } else {
                existing.copy(
                    title = incoming.title.ifBlank { existing.title },
                    message = incoming.message.ifBlank { existing.message },
                    occurrenceCount = (existing.occurrenceCount + 1).coerceAtLeast(incoming.occurrenceCount),
                    originOsKeys = existing.originOsKeys + incoming.originOsKeys,
                    timestampMs = maxOf(existing.timestampMs, incoming.timestampMs, nowMs),
                    aiDraftReply = incoming.aiDraftReply ?: existing.aiDraftReply,
                    aiReflexPrompt = incoming.aiReflexPrompt ?: existing.aiReflexPrompt,
                    liveCard = incoming.liveCard ?: existing.liveCard,
                    syncState = if (existing.syncState == SyncState.ACTIVE) incoming.syncState else existing.syncState,
                )
            }
        }!!
        return merged
    }

    fun dismissByUser(meshKey: String, nowMs: Long = System.currentTimeMillis()): DismissOutcome? {
        val current = items[meshKey] ?: return null
        val updated = current.copy(
            syncState = SyncState.DISMISSED_USER,
            dismissedAtMs = nowMs,
            dismissedExpiresAtMs = nowMs + dismissedRetentionMs,
        )
        items[meshKey] = updated
        return DismissOutcome(updated, current.originOsKeys, recordNegativeWeight = false)
    }

    fun dismissByAi(meshKey: String, nowMs: Long = System.currentTimeMillis()): DismissOutcome? {
        val current = items[meshKey] ?: return null
        val updated = current.copy(
            syncState = SyncState.DISMISSED_AI,
            dismissedAtMs = nowMs,
            dismissedExpiresAtMs = nowMs + dismissedRetentionMs,
        )
        items[meshKey] = updated
        return DismissOutcome(updated, current.originOsKeys, recordNegativeWeight = false)
    }

    fun restore(meshKey: String): DismissOutcome? {
        val current = items[meshKey] ?: return null
        val wasAiDismissed = current.syncState == SyncState.DISMISSED_AI
        val restored = current.copy(
            syncState = SyncState.ACTIVE,
            dismissedAtMs = 0L,
            dismissedExpiresAtMs = 0L,
        )
        items[meshKey] = restored
        return DismissOutcome(restored, emptyMap(), recordNegativeWeight = wasAiDismissed)
    }

    fun purgeExpired(nowMs: Long = System.currentTimeMillis()): Int {
        val toRemove = items.entries.filter { (_, env) ->
            env.syncState.isDismissed && env.dismissedExpiresAtMs in 1..nowMs
        }.map { it.key }
        toRemove.forEach { items.remove(it) }
        return toRemove.size
    }

    fun listByTab(tab: String, nowMs: Long = System.currentTimeMillis()): List<NotificationEnvelope> {
        purgeExpired(nowMs)
        return items.values.filter { env ->
            when (tab.lowercase()) {
                "active" -> env.syncState == SyncState.ACTIVE
                "digest", "ai_digest", "drafts" -> env.syncState == SyncState.AI_DIGEST || env.aiDraftReply != null || env.aiReflexPrompt != null
                "snoozed" -> env.syncState == SyncState.SNOOZED
                "dismissed" -> env.syncState.isDismissed
                else -> true
            }
        }.sortedByDescending { it.timestampMs }
    }

    companion object {
        const val SEVEN_DAYS_MS: Long = 7L * 24L * 60L * 60L * 1000L
    }
}
