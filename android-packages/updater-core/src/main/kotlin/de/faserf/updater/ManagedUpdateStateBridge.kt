// SPDX-License-Identifier: MIT
package de.faserf.updater

/**
 * Adapter bridging Android's [ManagedUpdateItem] to the pure-Kotlin [UpdateEngineStateMapper].
 */
fun ManagedUpdateItem.toEngineSnapshot(): UpdateEngineItemSnapshot = UpdateEngineItemSnapshot(
    id = id,
    title = title,
    subtitle = subtitle,
    categoryId = categoryId,
    categoryLabel = categoryLabel,
    deviceName = deviceName,
    sourceLabel = sourceLabel,
    installedVersion = installedVersion,
    latestVersion = latestVersion,
    skippedVersion = skippedVersion,
    hasUpdate = hasUpdate,
    isDetected = isDetected(),
    phase = phase,
    progressPct = progressPct,
    error = error,
    supportsBackup = supportsBackup,
    supportsSkip = supportsSkip,
    releaseUrl = releaseUrl,
    changelogMarkdown = changelogMarkdown,
    downloadSizeBytes = assetSizeBytes,
    sha256 = sha256,
    isPinnedHero = metadata[LauncherSelfOtaProvider.METADATA_PINNED_HERO].equals("true", ignoreCase = true) ||
        id == BuiltInUpdateCatalog.ID_LAUNCHER,
    metadata = metadata,
    payload = this,
)

fun UpdateEngineStateMapper.fromManagedItems(
    items: List<ManagedUpdateItem>,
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
): UpdateCenterState = toCenterState(
    items = items.map(ManagedUpdateItem::toEngineSnapshot),
    appTitle = appTitle,
    installedVersion = installedVersion,
    buildLabel = buildLabel,
    settings = settings,
    isCheckingItems = isCheckingItems,
    stale = stale,
    statusMessage = statusMessage,
    warningMessage = warningMessage,
    isGerman = isGerman,
    includeHeroInRows = includeHeroInRows,
)
