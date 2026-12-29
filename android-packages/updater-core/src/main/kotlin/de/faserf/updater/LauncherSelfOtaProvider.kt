// SPDX-License-Identifier: MIT
package de.faserf.updater

import de.faserf.plugin.PluginUpdateActionResult
import de.faserf.plugin.PluginUpdateSourceCapabilities

/**
 * Snapshot representing the launcher's own self-OTA update state.
 */
data class SelfOtaSnapshot(
    val installedVersion: String,
    val latestVersion: String = installedVersion,
    val channel: UpdateChannel = UpdateChannel.STABLE,
    val autoPolicy: UpdateAutoPolicy = UpdateAutoPolicy.CHECK_NOTIFY,
    val releaseNotes: String = "",
    val releaseUrl: String = "",
    val downloadUrl: String = "",
    val sha256: String = "",
    val assetSizeBytes: Long = 0L,
    val skippedVersion: String = "",
    val hasUpdate: Boolean = false,
    val phase: InstallPhase = InstallPhase.IDLE,
    val progressPct: Int? = null,
    val error: String = "",
    val sourceLabel: String = "GitHub Releases",
    val sourceRef: String = "FaserF/Cevlon",
    val metadata: Map<String, String> = emptyMap(),
)

/**
 * [NativeUpdateProvider] wrapping launcher self-OTA so it appears as the pinned hero entry
 * inside the unified [UpdateEngine] and `UnifiedUpdateCenter`.
 */
class LauncherSelfOtaProvider(
    private val title: String = "Smart Home Launcher",
    private val subtitle: String = "Self-update from GitHub Releases",
    private val checkSelfOta: suspend (UpdateCheckContext) -> SelfOtaSnapshot,
    private val onInstall: suspend (ManagedUpdateItem, Boolean?, String?) -> PluginUpdateActionResult = { item, _, _ ->
        PluginUpdateActionResult(ok = false, error = "Self-OTA install callback not configured for ${item.id}")
    },
    private val onSkip: suspend (ManagedUpdateItem) -> PluginUpdateActionResult = {
        PluginUpdateActionResult(ok = false, error = "Skip not configured")
    },
    private val onClearSkip: suspend (ManagedUpdateItem) -> PluginUpdateActionResult = {
        PluginUpdateActionResult(ok = false, error = "Clear skip not configured")
    },
    private val onCancel: suspend (ManagedUpdateItem) -> PluginUpdateActionResult = {
        PluginUpdateActionResult(ok = false, error = "Cancel not configured")
    },
    private val onFetchReleaseNotes: suspend (ManagedUpdateItem) -> String? = { it.changelogMarkdown.ifBlank { null } },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) : NativeUpdateProvider {

    override val providerId: String = PROVIDER_ID
    override val displayName: String = title
    override val categories: List<UpdateCategoryMeta> = listOf(
        UpdateCategoryMeta(
            id = CATEGORY_ID,
            label = "Launcher",
            iconKey = "launcher",
            sortOrder = 0,
        ),
    )

    override fun capabilities(): PluginUpdateSourceCapabilities = PluginUpdateSourceCapabilities(
        canInstall = true,
        canSkip = true,
        canCancel = true,
        supportsReleaseNotes = true,
        supportsSpecificVersion = false,
    )

    override suspend fun checkUpdates(context: UpdateCheckContext): List<ManagedUpdateItem> {
        val snap = checkSelfOta(context)
        val effectiveHasUpdate = snap.hasUpdate || (
            snap.latestVersion.isNotBlank() &&
                VersionPrecedence.isNewer(snap.latestVersion, snap.installedVersion)
            )
        val meta = buildMap {
            putAll(snap.metadata)
            put(METADATA_PINNED_HERO, "true")
            put(METADATA_CHANNEL, snap.channel.wire)
            put(METADATA_AUTO_POLICY, snap.autoPolicy.wire)
        }
        return listOf(
            ManagedUpdateItem(
                id = BuiltInUpdateCatalog.ID_LAUNCHER,
                deviceId = context.deviceId,
                deviceName = context.deviceName,
                devicePlatform = context.devicePlatform,
                title = title,
                subtitle = subtitle,
                kind = UpdateTargetKind.LAUNCHER,
                categoryId = CATEGORY_ID,
                categoryLabel = "Launcher",
                providerId = PROVIDER_ID,
                sourceLabel = snap.sourceLabel,
                sourceRef = snap.sourceRef,
                detectionState = DetectionState.DETECTED,
                installedVersion = snap.installedVersion,
                latestVersion = snap.latestVersion.ifBlank { snap.installedVersion },
                skippedVersion = snap.skippedVersion,
                hasUpdate = effectiveHasUpdate,
                phase = if (snap.phase == InstallPhase.IDLE && effectiveHasUpdate) {
                    InstallPhase.AVAILABLE
                } else {
                    snap.phase
                },
                progressPct = snap.progressPct,
                changelogMarkdown = snap.releaseNotes,
                releaseUrl = snap.releaseUrl,
                downloadUrl = snap.downloadUrl,
                sha256 = snap.sha256,
                assetSizeBytes = snap.assetSizeBytes,
                supportsSkip = true,
                supportsReleaseNotes = true,
                autoUpdate = snap.autoPolicy == UpdateAutoPolicy.AUTO_INSTALL,
                origin = origin,
                error = snap.error,
                updatedAtMs = clockMs(),
                metadata = meta,
            ),
        )
    }

    override suspend fun installUpdate(
        item: ManagedUpdateItem,
        backup: Boolean?,
        version: String?,
    ): PluginUpdateActionResult = onInstall(item, backup, version)

    override suspend fun skipUpdate(item: ManagedUpdateItem): PluginUpdateActionResult = onSkip(item)
    override suspend fun clearSkip(item: ManagedUpdateItem): PluginUpdateActionResult = onClearSkip(item)
    override suspend fun cancelUpdate(item: ManagedUpdateItem): PluginUpdateActionResult = onCancel(item)
    override suspend fun fetchReleaseNotes(item: ManagedUpdateItem): String? = onFetchReleaseNotes(item)

    companion object {
        const val PROVIDER_ID = "launcher_self_ota"
        const val CATEGORY_ID = "launcher"
        const val METADATA_PINNED_HERO = "pinned_hero"
        const val METADATA_CHANNEL = "channel"
        const val METADATA_AUTO_POLICY = "auto_policy"
    }
}
