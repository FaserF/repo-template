// SPDX-License-Identifier: MIT
package de.faserf.updater

/**
 * Platform-agnostic UI phase enum consumed by the unified single-column Update Center
 * on Android TV, Android Phone, Compose Desktop, and mirrored by Web.
 */
enum class UpdateCenterPhase {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    AVAILABLE,
    DOWNLOADING,
    VERIFYING,
    READY,
    INSTALLING,
    COUNTDOWN_INSTALL,
    ERROR,
}

/**
 * Single row representing an app, plugin, Morphe target, OS/Play shortcut, or HA fleet item.
 */
data class UpdateRowItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val categoryId: String = "apps",
    val categoryLabel: String = "Apps",
    val deviceLabel: String = "",
    val sourceLabel: String = "",
    val installedVersion: String = "",
    val latestVersion: String = "",
    val hasUpdate: Boolean = false,
    val isDetected: Boolean = true,
    val isBusy: Boolean = false,
    val isSkipped: Boolean = false,
    val progressPercent: Int? = null,
    val error: String? = null,
    val supportsBackup: Boolean = false,
    val supportsSkip: Boolean = false,
    val supportsOpenUrl: Boolean = false,
    val releaseUrl: String = "",
    val changelogMarkdown: String = "",
    val payload: Any? = null,
)

/**
 * Settings state displayed inside the responsive Update Settings sheet
 * (Side sheet on TV/Desktop/Web, Bottom sheet on Phone).
 */
data class UpdateSettingsState(
    val channel: UpdateChannel = UpdateChannel.STABLE,
    val channelLockedReason: String? = null,
    val checkIntervalHours: Int = UpdatePolicyRules.DEFAULT_INTERVAL_HOURS,
    val autoPolicy: UpdateAutoPolicy = UpdateAutoPolicy.CHECK_NOTIFY,
    val notifyMode: UpdateNotifyMode = UpdateNotifyMode.OS_AND_BADGE,
    val notificationPermissionGranted: Boolean = true,
    val deferDuringPlayback: Boolean = true,
    val silentInstallEnabled: Boolean = true,
    val silentInstallAvailable: Boolean = true,
    val silentInstallEngineLabel: String? = null,
    val wifiOnlyMeteredGuard: Boolean = true,
    val localNetworkPermissionNeeded: Boolean = false,
    val ignoredVersion: String? = null,
    val customRepo: String = "",
    val customFeedUrl: String = "",
    val showCustomRepoFields: Boolean = false,
    val showAddSourceAction: Boolean = false,
    val showMeteredGuard: Boolean = true,
    val isGerman: Boolean = false,
)

/**
 * Complete UI state rendered by `UnifiedUpdateCenter`.
 */
data class UpdateCenterState(
    val appTitle: String = "Updates",
    val installedVersion: String = "",
    val buildLabel: String = "",
    val channel: UpdateChannel = UpdateChannel.STABLE,
    val phase: UpdateCenterPhase = UpdateCenterPhase.IDLE,
    val availableVersion: String? = null,
    val availableReleaseDate: String? = null,
    val downloadSizeLabel: String? = null,
    val sha256Short: String? = null,
    val sha256Full: String? = null,
    val sourceLabel: String? = null,
    val stale: Boolean = false,
    val progressPercent: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val countdownSeconds: Int = 0,
    val waitingForNetwork: Boolean = false,
    val permissionNeeded: Boolean = false,
    val statusMessage: String? = null,
    val warningMessage: String? = null,
    val changelogMarkdown: String? = null,
    val changelogEntries: List<ChangelogEntry> = emptyList(),
    val items: List<UpdateRowItem> = emptyList(),
    val isCheckingItems: Boolean = false,
    val isGerman: Boolean = false,
    val settings: UpdateSettingsState = UpdateSettingsState(),
) {
    val pendingItems: List<UpdateRowItem> get() = items.filter { it.hasUpdate && it.isDetected && !it.isSkipped }
    val otherItems: List<UpdateRowItem> get() = items.filterNot { it.hasUpdate && it.isDetected && !it.isSkipped }
    val totalPendingCount: Int get() = pendingItems.size + if (phase == UpdateCenterPhase.AVAILABLE || phase == UpdateCenterPhase.READY || phase == UpdateCenterPhase.COUNTDOWN_INSTALL) 1 else 0
}
