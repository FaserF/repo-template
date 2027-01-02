// SPDX-License-Identifier: MIT
package de.faserf.updater

/**
 * Platform-neutral projection of an update engine item shared across Android & Desktop
 * so [UpdateEngineStateMapper] stays pure Kotlin inside `shared/updater-core`.
 */
data class UpdateEngineItemSnapshot(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val categoryId: String = "apps",
    val categoryLabel: String = "Apps",
    val deviceName: String = "",
    val sourceLabel: String = "",
    val installedVersion: String = "",
    val latestVersion: String = "",
    val skippedVersion: String = "",
    val hasUpdate: Boolean = false,
    val isDetected: Boolean = true,
    val phase: InstallPhase = InstallPhase.IDLE,
    val progressPct: Int? = null,
    val error: String = "",
    val supportsBackup: Boolean = false,
    val supportsSkip: Boolean = false,
    val releaseUrl: String = "",
    val changelogMarkdown: String = "",
    val downloadSizeBytes: Long = 0L,
    val sha256: String = "",
    val isPinnedHero: Boolean = false,
    val metadata: Map<String, String> = emptyMap(),
    val payload: Any? = null,
) {
    val isHero: Boolean
        get() = isPinnedHero || metadata["pinned_hero"].equals("true", ignoreCase = true)

    val isInProgress: Boolean
        get() = phase == InstallPhase.CHECKING ||
            phase == InstallPhase.DOWNLOADING ||
            phase == InstallPhase.VERIFYING ||
            phase == InstallPhase.INSTALLING

    val isSkipped: Boolean
        get() = skippedVersion.isNotBlank() &&
            latestVersion.isNotBlank() &&
            skippedVersion.trim().removePrefix("v").equals(
                latestVersion.trim().removePrefix("v"),
                ignoreCase = true,
            )
}

/**
 * Pure Kotlin mapper converting [UpdateEngineItemSnapshot] lists into canonical
 * [UpdateCenterState] and [UpdateRowItem] models for `UnifiedUpdateCenter`.
 */
object UpdateEngineStateMapper {
    fun toRowItem(snapshot: UpdateEngineItemSnapshot): UpdateRowItem = UpdateRowItem(
        id = snapshot.id,
        title = snapshot.title,
        subtitle = snapshot.subtitle,
        categoryId = snapshot.categoryId,
        categoryLabel = snapshot.categoryLabel,
        deviceLabel = snapshot.deviceName,
        sourceLabel = snapshot.sourceLabel,
        installedVersion = snapshot.installedVersion,
        latestVersion = snapshot.latestVersion,
        hasUpdate = snapshot.hasUpdate,
        isDetected = snapshot.isDetected,
        isBusy = snapshot.isInProgress,
        isSkipped = snapshot.isSkipped,
        progressPercent = snapshot.progressPct?.coerceIn(0, 100),
        error = snapshot.error.ifBlank { null },
        supportsBackup = snapshot.supportsBackup,
        supportsSkip = snapshot.supportsSkip,
        supportsOpenUrl = snapshot.releaseUrl.isNotBlank(),
        releaseUrl = snapshot.releaseUrl,
        changelogMarkdown = snapshot.changelogMarkdown,
        payload = snapshot.payload ?: snapshot,
    )

    fun mapPhase(
        hero: UpdateEngineItemSnapshot?,
        isCheckingItems: Boolean,
    ): UpdateCenterPhase = when {
        hero == null -> if (isCheckingItems) UpdateCenterPhase.CHECKING else UpdateCenterPhase.IDLE
        hero.phase == InstallPhase.CHECKING -> UpdateCenterPhase.CHECKING
        hero.phase == InstallPhase.DOWNLOADING -> UpdateCenterPhase.DOWNLOADING
        hero.phase == InstallPhase.VERIFYING -> UpdateCenterPhase.VERIFYING
        hero.phase == InstallPhase.INSTALLING -> UpdateCenterPhase.INSTALLING
        hero.phase == InstallPhase.RESTART_REQUIRED -> UpdateCenterPhase.READY
        hero.phase == InstallPhase.FAILED || hero.phase == InstallPhase.ROLLED_BACK -> UpdateCenterPhase.ERROR
        hero.phase == InstallPhase.AVAILABLE || (hero.hasUpdate && !hero.isSkipped) -> UpdateCenterPhase.AVAILABLE
        hero.phase == InstallPhase.DONE -> UpdateCenterPhase.UP_TO_DATE
        isCheckingItems -> UpdateCenterPhase.CHECKING
        else -> UpdateCenterPhase.UP_TO_DATE
    }

    fun toCenterState(
        items: List<UpdateEngineItemSnapshot>,
        appTitle: String = "Updates",
        installedVersion: String = "",
        buildLabel: String = "",
        settings: UpdateSettingsState = UpdateSettingsState(),
        isCheckingItems: Boolean = false,
        stale: Boolean = false,
        statusMessage: String? = null,
        warningMessage: String? = null,
        isGerman: Boolean = settings.isGerman,
        includeHeroInRows: Boolean = false,
    ): UpdateCenterState {
        val hero = items.firstOrNull { it.isHero }
        val rowSnapshots = if (hero != null && !includeHeroInRows) {
            items.filterNot { it.id == hero.id }
        } else {
            items
        }
        val rows = rowSnapshots.map(::toRowItem)
        val effectiveChannel = if (!settings.channelLockedReason.isNullOrBlank()) {
            settings.channel
        } else {
            hero?.metadata?.get("channel")
                ?.let { UpdatePolicyRules.normalizeChannel(it) }
                ?: settings.channel
        }
        val effectiveAutoPolicy = hero?.metadata?.get("auto_policy")
            ?.let { UpdateAutoPolicy.fromWire(it) }
            ?: settings.autoPolicy
        val effectiveSettings = settings.copy(
            channel = effectiveChannel,
            autoPolicy = effectiveAutoPolicy,
            isGerman = isGerman,
        )
        val shaShort = hero?.sha256?.takeIf { it.isNotBlank() }?.take(12)
        val sizeLabel = hero?.downloadSizeBytes?.takeIf { it > 0L }?.let(::formatBytes)
        val phase = mapPhase(hero, isCheckingItems)
        val availableVer = hero?.takeIf { it.hasUpdate && !it.isSkipped }?.latestVersion?.ifBlank { null }

        return UpdateCenterState(
            appTitle = appTitle,
            installedVersion = hero?.installedVersion?.ifBlank { installedVersion } ?: installedVersion,
            buildLabel = buildLabel,
            channel = effectiveChannel,
            phase = phase,
            availableVersion = availableVer,
            downloadSizeLabel = sizeLabel,
            sha256Short = shaShort,
            sha256Full = hero?.sha256?.ifBlank { null },
            sourceLabel = hero?.sourceLabel?.ifBlank { null },
            stale = stale,
            progressPercent = hero?.progressPct?.coerceIn(0, 100) ?: 0,
            totalBytes = hero?.downloadSizeBytes ?: 0L,
            statusMessage = statusMessage ?: hero?.error?.ifBlank { null },
            warningMessage = warningMessage,
            changelogMarkdown = hero?.changelogMarkdown?.ifBlank { null },
            items = rows,
            isCheckingItems = isCheckingItems,
            isGerman = isGerman,
            settings = effectiveSettings,
        )
    }

    private fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) "%.1f MB".format(mb) else "${(bytes / 1024L).coerceAtLeast(1L)} KB"
    }
}
