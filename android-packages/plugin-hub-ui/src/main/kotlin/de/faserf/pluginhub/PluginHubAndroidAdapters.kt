// SPDX-License-Identifier: MIT
package de.faserf.pluginhub

import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginPlatform
import de.faserf.plugin.PluginRegistry
import de.faserf.updater.UpdateEngine
import de.faserf.updater.UpdateEngineStateMapper
import de.faserf.updater.UpdateSettingsState
import de.faserf.updater.fromManagedItems

/**
 * Android host adapters converting [UpdateEngine], [PluginRegistry], and [PluginConfigStore]
 * into the platform-agnostic [PluginHubUiState] consumed by [UnifiedPluginAndUpdateHub].
 */
object PluginHubAndroidAdapters {
    fun buildPluginEntries(
        registry: PluginRegistry,
        configStore: PluginConfigStore,
        platform: PluginPlatform? = null,
        healthReports: Map<String, PluginHealthReport> = emptyMap(),
        availableVersions: Map<String, String> = emptyMap(),
        communitySlugs: Set<String> = emptySet(),
    ): List<PluginHubPluginEntry> = registry.list().map { plugin ->
        plugin.toHubEntry(
            configStore = configStore,
            platform = platform,
            healthReport = healthReports[plugin.manifest.slug],
            latestVersion = availableVersions[plugin.manifest.slug],
            isCommunity = !plugin.manifest.builtin || plugin.manifest.slug in communitySlugs,
        )
    }

    fun LauncherPlugin.toHubEntry(
        configStore: PluginConfigStore,
        platform: PluginPlatform? = null,
        healthReport: PluginHealthReport? = null,
        latestVersion: String? = null,
        isCommunity: Boolean = !manifest.builtin,
    ): PluginHubPluginEntry {
        val stored = configStore.load(manifest)
        val effectiveEnabled = if (!stored.installed) {
            false
        } else if (platform != null) {
            stored.platformOverrides[platform.wireName] ?: stored.enabled
        } else {
            stored.enabled
        }
        val cleanLatest = latestVersion?.trim()?.takeIf { it.isNotEmpty() }
        val hasUpdate = cleanLatest != null &&
            !cleanLatest.removePrefix("v").equals(manifest.version.trim().removePrefix("v"), ignoreCase = true)
        val sectionId = manifest.settingsPlacement?.let { "plugin:${manifest.slug}" }
            ?: if (manifest.settingsUi.isNotEmpty()) "plugin:${manifest.slug}" else null

        return PluginHubPluginEntry(
            slug = manifest.slug,
            name = manifest.name,
            description = manifest.description,
            version = manifest.version,
            author = manifest.author,
            category = manifest.category,
            installed = stored.installed,
            enabled = effectiveEnabled,
            builtin = manifest.builtin,
            coreProtected = manifest.coreProtected,
            hasUpdate = hasUpdate,
            latestVersion = cleanLatest,
            healthStatus = healthReport?.status?.wireName ?: if (effectiveEnabled) "unknown" else "disabled",
            settingsSectionId = sectionId,
            isCommunity = isCommunity,
        )
    }

    fun buildUiState(
        updateEngine: UpdateEngine,
        registry: PluginRegistry,
        configStore: PluginConfigStore,
        activeTab: PluginHubTab = PluginHubTab.UPDATES,
        appTitle: String = "Updates",
        installedVersion: String = "",
        buildLabel: String = "",
        settings: UpdateSettingsState = UpdateSettingsState(),
        platform: PluginPlatform? = null,
        healthReports: Map<String, PluginHealthReport> = emptyMap(),
        availablePluginVersions: Map<String, String> = emptyMap(),
        marketplacePlugins: List<PluginHubPluginEntry> = emptyList(),
        isSyncing: Boolean = false,
        searchQuery: String = "",
        selectedCategory: String = PluginHubFilters.CATEGORY_ALL,
        errorMessage: String? = null,
        lastSyncedLabel: String? = null,
    ): PluginHubUiState {
        val centerState = UpdateEngineStateMapper.fromManagedItems(
            items = updateEngine.allItems.value,
            appTitle = appTitle,
            installedVersion = installedVersion,
            buildLabel = buildLabel,
            settings = settings,
            isCheckingItems = updateEngine.isChecking.value,
        )
        val installedEntries = buildPluginEntries(
            registry = registry,
            configStore = configStore,
            platform = platform,
            healthReports = healthReports,
            availableVersions = availablePluginVersions,
        )
        return PluginHubUiState(
            activeTab = activeTab,
            updateCenterState = centerState,
            installedPlugins = installedEntries,
            marketplacePlugins = marketplacePlugins,
            isCheckingUpdates = updateEngine.isChecking.value,
            isSyncing = isSyncing,
            searchQuery = searchQuery,
            selectedCategory = selectedCategory,
            errorMessage = errorMessage,
            lastSyncedLabel = lastSyncedLabel,
        )
    }
}
