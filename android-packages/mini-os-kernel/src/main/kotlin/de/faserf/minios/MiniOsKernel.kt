// SPDX-License-Identifier: MIT
package de.faserf.minios

import de.faserf.plugin.AudioSourceProvider
import de.faserf.plugin.AutomationProvider
import de.faserf.plugin.ConnectorInterfaceProvider
import de.faserf.plugin.InlinePreviewProvider
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.MediaCatalogProvider
import de.faserf.plugin.NotificationAssistantProvider
import de.faserf.plugin.NotificationSourceProvider
import de.faserf.plugin.OsCapabilityRegistry
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.PluginSettingsProvider
import de.faserf.plugin.SmartHomeInterfaceProvider
import de.faserf.plugin.StoredPluginConfig
import de.faserf.plugin.UpdateSourceProvider
import de.faserf.plugin.VirtualAppContribution
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Unified pure-JVM Mini-OS kernel coordinating Plugin Standard v2 lifecycle,
 * platform filtering, soft-uninstall/reinstall, core-feature protection, composable facets,
 * and universal cross-facet search.
 */
class MiniOsKernel(
    val platform: MiniOsPlatform,
    val registry: PluginRegistry = PluginRegistry(),
    val configStore: PluginConfigStore,
    val guard: MiniOsSystemFeatureGuard = MiniOsSystemFeatureGuard(),
    clockMs: () -> Long = { System.currentTimeMillis() },
) {
    val capabilities: OsCapabilityRegistry = OsCapabilityRegistry(registry, configStore)
    val surfaceResolver: MiniOsPluginSurfaceResolver = MiniOsPluginSurfaceResolver(registry, configStore)
    val searchBus: MiniOsUniversalSearchBus = MiniOsUniversalSearchBus(capabilities, registry, configStore)
    val bootCoordinator: MiniOsBootCoordinator = MiniOsBootCoordinator(registry, configStore, surfaceResolver, clockMs)

    private val _state = MutableStateFlow(MiniOsKernelState(platform = platform))
    val state: StateFlow<MiniOsKernelState> = _state.asStateFlow()

    fun boot(plugins: List<LauncherPlugin> = emptyList()): MiniOsBootReport {
        val report = bootCoordinator.boot(platform, plugins)
        refreshState(booted = true, lastReport = report)
        return report
    }

    fun register(plugin: LauncherPlugin) {
        registry.register(plugin)
        refreshState()
    }

    fun softUninstall(slug: String): Result<StoredPluginConfig> {
        val plugin = registry.get(slug)
            ?: return Result.failure(NoSuchElementException("Plugin '$slug' is not registered"))
        guard.canSoftUninstall(plugin.manifest).getOrElse { return Result.failure(it) }
        val result = registry.softUninstall(slug, configStore)
        if (result.isSuccess) refreshState()
        return result
    }

    fun reinstall(slug: String): Result<StoredPluginConfig> {
        val result = registry.reinstall(slug, configStore)
        if (result.isSuccess) refreshState()
        return result
    }

    fun setEnabled(slug: String, enabled: Boolean): Result<StoredPluginConfig> {
        val plugin = registry.get(slug)
            ?: return Result.failure(NoSuchElementException("Plugin '$slug' is not registered"))
        if (!enabled) {
            guard.canDisable(plugin.manifest).getOrElse { return Result.failure(it) }
        }
        val stored = configStore.setEnabled(plugin.manifest, enabled)
        refreshState()
        return Result.success(stored)
    }

    fun setPlatformEnabled(
        slug: String,
        targetPlatform: MiniOsPlatform,
        enabled: Boolean,
    ): Result<StoredPluginConfig> {
        val plugin = registry.get(slug)
            ?: return Result.failure(NoSuchElementException("Plugin '$slug' is not registered"))
        if (!enabled) {
            guard.canDisable(plugin.manifest).getOrElse { return Result.failure(it) }
        }
        val stored = configStore.setPlatformEnabled(plugin.manifest, targetPlatform, enabled)
        refreshState()
        return Result.success(stored)
    }

    /**
     * Applies [presetId] default enablement across registered plugins.
     * Skips plugins with an existing persisted config file unless [overwriteExisting] is true,
     * and never disables `coreProtected` plugins.
     *
     * @return number of plugins whose configuration was updated.
     */
    fun applyPresetDefaults(presetId: String, overwriteExisting: Boolean = false): Int {
        var updated = 0
        for (plugin in registry.list()) {
            val manifest = plugin.manifest
            if (!overwriteExisting && configStore.configFile(manifest.slug).isFile) continue
            val targetEnabled = manifest.isEnabledForPreset(presetId)
            if (!targetEnabled && manifest.coreProtected) continue
            configStore.setEnabled(manifest, targetEnabled)
            updated++
        }
        if (updated > 0) refreshState()
        return updated
    }

    fun refreshState(
        booted: Boolean = _state.value.booted,
        lastReport: MiniOsBootReport? = _state.value.lastBootReport,
    ): MiniOsKernelState {
        val surfaces = surfaceResolver.resolveAll(platform)
        val updated = MiniOsKernelState(
            platform = platform,
            booted = booted,
            activePluginSlugs = surfaces.filter { it.effectiveActive }.map { it.slug }.toSet(),
            installedPluginSlugs = surfaces.filter { it.installed }.map { it.slug }.toSet(),
            surfaces = surfaces,
            virtualApps = surfaceResolver.resolveVirtualApps(platform),
            lastBootReport = lastReport,
        )
        _state.value = updated
        return updated
    }

    suspend fun universalSearch(query: String): MiniOsSearchResult = searchBus.search(query, platform)

    fun virtualApps(): List<Pair<String, VirtualAppContribution>> = capabilities.virtualApps(platform)
    fun mediaCatalogs(): List<Pair<String, MediaCatalogProvider>> = capabilities.mediaCatalogs(platform)
    fun audioSources(): List<Pair<String, AudioSourceProvider>> = capabilities.audioSources(platform)
    fun smartHomeInterfaces(): List<Pair<String, SmartHomeInterfaceProvider>> = capabilities.smartHomeInterfaces(platform)
    fun connectorInterfaces(): List<Pair<String, ConnectorInterfaceProvider>> = capabilities.connectorInterfaces(platform)
    fun automationProviders(): List<Pair<String, AutomationProvider>> = capabilities.automationProviders(platform)
    fun notificationAssistants(): List<Pair<String, NotificationAssistantProvider>> = capabilities.notificationAssistants(platform)
    fun notificationSources(): List<Pair<String, NotificationSourceProvider>> = capabilities.notificationSources(platform)
    fun updateSources(): List<Pair<String, UpdateSourceProvider>> = capabilities.updateSources(platform)
    fun settingsProviders(): List<Pair<String, PluginSettingsProvider>> = capabilities.settingsProviders(platform)
    fun inlinePreviewProviders(): List<Pair<String, InlinePreviewProvider>> = capabilities.inlinePreviewProviders(platform)
}
