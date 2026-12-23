// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.offline

import de.faserf.cinemaproto.api.StreamQualityPreset

/**
 * Current download lifecycle state for an offline media item.
 */
enum class OfflineDownloadState(val wireName: String) {
    QUEUED("queued"),
    DOWNLOADING("downloading"),
    COMPLETED("completed"),
    FAILED("failed"),
    REMOVED("removed"),
}

/**
 * Per-series automated offline sync rule evaluated identically on Android & Desktop.
 */
data class ShowSyncRule(
    val seriesId: String,
    val serverId: String,
    val targetUnwatchedCount: Int = 3,
    val includeSpecials: Boolean = false,
    val qualityPreset: StreamQualityPreset = StreamQualityPreset.Q_1080P_10M,
    val wifiOnly: Boolean = true,
    val autoDeleteWatched: Boolean = true,
    val enabled: Boolean = true,
)

/**
 * Snapshot of an episode candidate supplied to [SyncRuleEvaluator].
 */
data class EpisodeSyncCandidate(
    val itemId: String,
    val seriesId: String,
    val serverId: String,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val played: Boolean,
    val airDateIso: String? = null,
)

/**
 * Local offline record representing an item tracked by the downloader.
 */
data class OfflineMediaRecord(
    val itemId: String,
    val seriesId: String?,
    val serverId: String,
    val state: OfflineDownloadState,
    val progressPercent: Int = 0,
    val localPath: String? = null,
    val sizeBytes: Long = 0L,
    val qualityPreset: StreamQualityPreset = StreamQualityPreset.Q_1080P_10M,
    val lastUpdatedEpochMs: Long = 0L,
)

/**
 * Pending offline watched/progress mutation waiting to replay when back online.
 */
data class WatchedOutboxEntry(
    val id: String,
    val serverId: String,
    val itemId: String,
    val played: Boolean?,
    val positionMs: Long? = null,
    val updatedAtEpochMs: Long,
    val attempts: Int = 0,
)

/**
 * Deterministic plan computed by [SyncRuleEvaluator].
 */
data class SyncPlanDecision(
    val rule: ShowSyncRule,
    val toDownload: List<EpisodeSyncCandidate>,
    val toRemoveItemIds: List<String>,
)
