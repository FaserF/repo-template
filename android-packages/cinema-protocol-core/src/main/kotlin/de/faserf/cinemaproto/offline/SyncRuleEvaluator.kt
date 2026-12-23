// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.offline

/**
 * Pure JVM rule evaluator for per-show offline downloads ("Include Specials", unwatched window)
 * and idempotent watched-state outbox queue merging shared by Android WorkManager & Desktop.
 */
object SyncRuleEvaluator {
    /**
     * Evaluates a single [ShowSyncRule] against available episodes and current local records.
     */
    fun evaluateShowRule(
        rule: ShowSyncRule,
        episodes: List<EpisodeSyncCandidate>,
        existingRecords: List<OfflineMediaRecord>,
    ): SyncPlanDecision {
        if (!rule.enabled || rule.targetUnwatchedCount <= 0) {
            return SyncPlanDecision(rule = rule, toDownload = emptyList(), toRemoveItemIds = emptyList())
        }
        val scopedEpisodes = episodes
            .filter { it.seriesId == rule.seriesId && it.serverId == rule.serverId }
            .filter { rule.includeSpecials || it.seasonNumber > 0 }
            .sortedWith(
                compareBy<EpisodeSyncCandidate> { if (it.seasonNumber == 0) Int.MAX_VALUE else it.seasonNumber }
                    .thenBy { it.episodeNumber }
                    .thenBy { it.airDateIso.orEmpty() },
            )

        val recordByItem = existingRecords
            .filter { it.serverId == rule.serverId && it.seriesId == rule.seriesId }
            .associateBy { it.itemId }

        val playedIds = scopedEpisodes.filter { it.played }.map { it.itemId }.toSet()
        val toRemove = if (rule.autoDeleteWatched) {
            recordByItem.values
                .filter { it.itemId in playedIds && it.state != OfflineDownloadState.REMOVED }
                .map { it.itemId }
        } else {
            emptyList()
        }

        val unwatchedWindow = scopedEpisodes
            .filterNot { it.played }
            .take(rule.targetUnwatchedCount)

        val toDownload = unwatchedWindow.filter { candidate ->
            val rec = recordByItem[candidate.itemId]
            rec == null || rec.state == OfflineDownloadState.FAILED || rec.state == OfflineDownloadState.REMOVED
        }

        return SyncPlanDecision(
            rule = rule,
            toDownload = toDownload,
            toRemoveItemIds = toRemove,
        )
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
