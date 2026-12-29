// SPDX-License-Identifier: MIT
package de.faserf.updater

import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.PluginUpdateActionResult
import de.faserf.plugin.PluginUpdateSourceCapabilities

/**
 * Lightweight version snapshot for a single installed launcher plugin evaluated by [PluginCatalogUpdateProvider].
 */
data class InstalledPluginSnapshot(
    val slug: String,
    val name: String,
    val installedVersion: String,
    val latestVersion: String? = null,
    val subtitle: String = "",
    val releaseUrl: String = "",
    val downloadUrl: String = "",
    val sha256: String = "",
    val changelogMarkdown: String = "",
    val iconUrl: String = "",
    val isBuiltin: Boolean = false,
    val metadata: Map<String, String> = emptyMap(),
)

/**
 * [NativeUpdateProvider] checking installed launcher plugins against a repository client or catalog JSON
 * and delegating installation to an injected callback.
 */
class PluginCatalogUpdateProvider(
    private val checkCatalog: suspend (UpdateCheckContext) -> List<InstalledPluginSnapshot>,
    private val onInstall: suspend (ManagedUpdateItem, Boolean?, String?) -> PluginUpdateActionResult = { item, _, _ ->
        PluginUpdateActionResult(ok = false, error = "Install callback not configured for ${item.id}")
    },
    private val onFetchReleaseNotes: suspend (ManagedUpdateItem) -> String? = { it.changelogMarkdown.ifBlank { null } },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) : NativeUpdateProvider {

    override val providerId: String = PROVIDER_ID
    override val displayName: String = "Launcher Plugins"
    override val categories: List<UpdateCategoryMeta> = listOf(
        UpdateCategoryMeta(
            id = CATEGORY_ID,
            label = UpdateCategoryIds.defaultLabel(CATEGORY_ID),
            iconKey = "plugins",
            sortOrder = 35,
        ),
    )

    override fun capabilities(): PluginUpdateSourceCapabilities = PluginUpdateSourceCapabilities(
        canInstall = true,
        canSkip = false,
        canCancel = false,
        supportsReleaseNotes = true,
        supportsSpecificVersion = false,
    )

    override suspend fun checkUpdates(context: UpdateCheckContext): List<ManagedUpdateItem> {
        val now = clockMs()
        return checkCatalog(context).map { snap ->
            val latest = snap.latestVersion?.trim().orEmpty()
            val hasUpdate = latest.isNotBlank() && VersionPrecedence.isNewer(latest, snap.installedVersion)
            ManagedUpdateItem(
                id = "plugin:${snap.slug}",
                deviceId = context.deviceId,
                deviceName = context.deviceName,
                devicePlatform = context.devicePlatform,
                title = snap.name.ifBlank { snap.slug },
                subtitle = snap.subtitle.ifBlank { if (snap.isBuiltin) "Built-in plugin" else "Community plugin" },
                packageName = snap.slug,
                kind = UpdateTargetKind.LAUNCHER_PLUGINS,
                categoryId = CATEGORY_ID,
                categoryLabel = UpdateCategoryIds.defaultLabel(CATEGORY_ID),
                providerId = PROVIDER_ID,
                sourceLabel = if (snap.isBuiltin) "Built-in" else "Plugin Catalog",
                sourceRef = snap.slug,
                detectionState = DetectionState.DETECTED,
                installedVersion = snap.installedVersion,
                latestVersion = latest.ifBlank { snap.installedVersion },
                hasUpdate = hasUpdate,
                phase = if (hasUpdate) InstallPhase.AVAILABLE else InstallPhase.IDLE,
                changelogMarkdown = snap.changelogMarkdown,
                releaseUrl = snap.releaseUrl,
                downloadUrl = snap.downloadUrl,
                iconUrl = snap.iconUrl,
                sha256 = snap.sha256,
                supportsReleaseNotes = snap.changelogMarkdown.isNotBlank(),
                origin = origin,
                updatedAtMs = now,
                metadata = snap.metadata + mapOf(
                    METADATA_PLUGIN_SLUG to snap.slug,
                    METADATA_IS_BUILTIN to snap.isBuiltin.toString(),
                ),
            )
        }
    }

    override suspend fun installUpdate(
        item: ManagedUpdateItem,
        backup: Boolean?,
        version: String?,
    ): PluginUpdateActionResult = onInstall(item, backup, version)

    override suspend fun fetchReleaseNotes(item: ManagedUpdateItem): String? =
        onFetchReleaseNotes(item)

    companion object {
        const val PROVIDER_ID = "plugins_catalog"
        const val CATEGORY_ID = UpdateCategoryIds.PLUGINS
        const val METADATA_PLUGIN_SLUG = "plugin_slug"
        const val METADATA_IS_BUILTIN = "is_builtin"

        /**
         * Builds a [PluginCatalogUpdateProvider] directly from [PluginRegistry] and [PluginConfigStore].
         */
        fun fromRegistry(
            registry: PluginRegistry,
            configStore: PluginConfigStore,
            latestLookup: suspend (slug: String, context: UpdateCheckContext) -> InstalledPluginSnapshot? = { _, _ -> null },
            onInstall: suspend (ManagedUpdateItem, Boolean?, String?) -> PluginUpdateActionResult = { item, _, _ ->
                PluginUpdateActionResult(ok = false, error = "Install callback not configured for ${item.id}")
            },
            clockMs: () -> Long = { System.currentTimeMillis() },
        ): PluginCatalogUpdateProvider = PluginCatalogUpdateProvider(
            checkCatalog = { ctx ->
                registry.list()
                    .filter { configStore.load(it.manifest).installed }
                    .map { plugin ->
                        val m = plugin.manifest
                        val remote = latestLookup(m.slug, ctx)
                        InstalledPluginSnapshot(
                            slug = m.slug,
                            name = m.name,
                            installedVersion = m.version,
                            latestVersion = remote?.latestVersion,
                            subtitle = remote?.subtitle?.ifBlank { m.description } ?: m.description,
                            releaseUrl = remote?.releaseUrl?.ifBlank { m.url } ?: m.url,
                            downloadUrl = remote?.downloadUrl.orEmpty(),
                            sha256 = remote?.sha256.orEmpty(),
                            changelogMarkdown = remote?.changelogMarkdown.orEmpty(),
                            iconUrl = remote?.iconUrl.orEmpty(),
                            isBuiltin = m.builtin,
                            metadata = remote?.metadata.orEmpty(),
                        )
                    }
            },
            onInstall = onInstall,
            clockMs = clockMs,
        )
    }
}
