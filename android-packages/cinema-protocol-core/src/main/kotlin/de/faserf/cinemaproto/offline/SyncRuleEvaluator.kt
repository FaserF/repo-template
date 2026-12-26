// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.offline

/**
 * Pure JVM rule evaluator for SHOW, SEASON, COLLECTION, and PLAYLIST offline downloads
 * and idempotent watched-state outbox queue merging shared by Android WorkManager & Desktop.
 */
object SyncRuleEvaluator {
    /**
     * Evaluates a legacy [ShowSyncRule] against available episodes and current local records.
     */
    fun evaluateShowRule(
        rule: ShowSyncRule,
        episodes: List<EpisodeSyncCandidate>,
        existingRecords: List<OfflineMediaRecord>,
    ): SyncPlanDecision = evaluateRule(rule.toScopedRule(), episodes, existingRecords)

    /**
     * Evaluates an [OfflineSyncRule] across SHOW, SEASON, COLLECTION, or PLAYLIST scopes.
     */
    fun evaluateRule(
        rule: OfflineSyncRule,
        candidates: List<EpisodeSyncCandidate>,
        existingRecords: List<OfflineMediaRecord>,
    ): SyncPlanDecision {
        val compatRule = ShowSyncRule(
            seriesId = rule.targetId,
            serverId = rule.serverId,
            targetUnwatchedCount = rule.targetUnwatchedCount,
            includeSpecials = rule.includeSpecials,
            qualityPreset = rule.qualityPreset,
            wifiOnly = rule.wifiOnly,
            autoDeleteWatched = rule.autoDeleteWatched,
            enabled = rule.enabled,
        )
        if (!rule.enabled || rule.targetUnwatchedCount <= 0) {
            return SyncPlanDecision(rule = compatRule, toDownload = emptyList(), toRemoveItemIds = emptyList(), scopedRule = rule)
        }
        val scopedItems = candidates
            .filter { it.serverId == rule.serverId && matchesScope(rule, it) }
            .sortedWith(comparatorFor(rule.scope))

        val scopedIds = scopedItems.map { it.itemId }.toSet()
        val recordByItem = existingRecords
            .filter { it.serverId == rule.serverId && (it.itemId in scopedIds || (rule.scope == SyncRuleScope.SHOW && it.seriesId == rule.targetId)) }
            .associateBy { it.itemId }

        val playedIds = scopedItems.filter { it.played }.map { it.itemId }.toSet()
        val toRemove = if (rule.autoDeleteWatched) {
            recordByItem.values
                .filter { it.itemId in playedIds && it.state != OfflineDownloadState.REMOVED }
                .map { it.itemId }
        } else {
            emptyList()
        }

        val unwatchedWindow = scopedItems
            .filterNot { it.played }
            .take(rule.targetUnwatchedCount)

        val toDownload = unwatchedWindow.filter { candidate ->
            val rec = recordByItem[candidate.itemId]
            rec == null || rec.state == OfflineDownloadState.FAILED || rec.state == OfflineDownloadState.REMOVED
        }

        return SyncPlanDecision(
            rule = compatRule,
            toDownload = toDownload,
            toRemoveItemIds = toRemove,
            scopedRule = rule,
        )
    }

    private fun matchesScope(rule: OfflineSyncRule, candidate: EpisodeSyncCandidate): Boolean = when (rule.scope) {
        SyncRuleScope.SHOW -> candidate.seriesId == rule.targetId && (rule.includeSpecials || candidate.seasonNumber > 0)
        SyncRuleScope.SEASON -> candidate.seriesId == rule.targetId &&
            (rule.seasonNumber == null || candidate.seasonNumber == rule.seasonNumber)
        SyncRuleScope.COLLECTION -> rule.targetId in candidate.collectionIds
        SyncRuleScope.PLAYLIST -> rule.targetId in candidate.playlistIds
    }

    private fun comparatorFor(scope: SyncRuleScope): Comparator<EpisodeSyncCandidate> = when (scope) {
        SyncRuleScope.SHOW, SyncRuleScope.SEASON ->
            compareBy<EpisodeSyncCandidate> { if (it.seasonNumber == 0) Int.MAX_VALUE else it.seasonNumber }
                .thenBy { it.episodeNumber }
                .thenBy { it.airDateIso.orEmpty() }
        SyncRuleScope.COLLECTION, SyncRuleScope.PLAYLIST ->
            compareBy<EpisodeSyncCandidate> { it.sortOrder ?: Int.MAX_VALUE }
                .thenBy { it.airDateIso.orEmpty() }
                .thenBy { it.itemId }
    }

    /**
     * Inserts or merges a [WatchedOutboxEntry] into an existing queue using last-write-wins
     * semantics keyed by `(serverId, itemId)`.
     */
    fun enqueueWatchedMutation(
        queue: List<WatchedOutboxEntry>,
        incoming: WatchedOutboxEntry,
    ): List<WatchedOutboxEntry> {
        val idx = queue.indexOfFirst { it.serverId == incoming.serverId && it.itemId == incoming.itemId }
        if (idx < 0) return queue + incoming
        val existing = queue[idx]
        if (incoming.updatedAtEpochMs < existing.updatedAtEpochMs) return queue
        val merged = existing.copy(
            id = incoming.id,
            played = incoming.played ?: existing.played,
            positionMs = if (incoming.played == true) 0L else (incoming.positionMs ?: existing.positionMs),
            updatedAtEpochMs = incoming.updatedAtEpochMs,
            attempts = 0,
        )
        return queue.toMutableList().also { it[idx] = merged }
    }

    /**
     * Filters entries eligible for retry under [maxAttempts], incrementing attempt counts on failure.
     */
    fun recordAttemptFailure(
        queue: List<WatchedOutboxEntry>,
        entryId: String,
        maxAttempts: Int = 5,
    ): List<WatchedOutboxEntry> = queue.mapNotNull { entry ->
        if (entry.id != entryId) {
            entry
        } else {
            val nextAttempts = entry.attempts + 1
            if (nextAttempts >= maxAttempts) null else entry.copy(attempts = nextAttempts)
        }
    }

    /**
     * Removes a successfully flushed mutation from the outbox.
     */
    fun markFlushed(queue: List<WatchedOutboxEntry>, entryId: String): List<WatchedOutboxEntry> =
        queue.filterNot { it.id == entryId }
}
