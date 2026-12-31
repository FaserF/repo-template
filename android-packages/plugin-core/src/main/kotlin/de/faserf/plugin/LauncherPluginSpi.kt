// SPDX-License-Identifier: MIT
package de.faserf.plugin

import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap

/**
 * Runtime health state reported by a plugin.
 */
enum class PluginHealthStatus(val wireName: String) {
    HEALTHY("healthy"),
    DEGRADED("degraded"),
    UNAVAILABLE("unavailable"),
    DISABLED("disabled"),
}

/**
 * Health check outcome returned by [LauncherPlugin.checkHealth].
 */
data class PluginHealthReport(
    val slug: String,
    val status: PluginHealthStatus,
    val message: String = "",
    val latencyMs: Long = 0L,
    val details: Map<String, String> = emptyMap(),
)

/**
 * Single card/row item displayed on a plugin-contributed home shelf.
 */
data class PluginShelfItem(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val imageUrl: String? = null,
    val deepLink: String? = null,
    val badge: String? = null,
    val aspectRatio: Double = 16.0 / 9.0,
    val metadata: Map<String, String> = emptyMap(),
)

/**
 * Home screen shelf contributed by a plugin.
 */
data class PluginShelf(
    val id: String,
    val title: String,
    val items: List<PluginShelfItem>,
    val layout: String = "row",
)

/**
 * Search hit contributed by a plugin implementing [PluginCapability.SEARCH_PROVIDER].
 */
data class PluginSearchHit(
    val id: String,
    val pluginSlug: String,
    val title: String,
    val subtitle: String? = null,
    val imageUrl: String? = null,
    val deepLink: String? = null,
    val kind: String = "item",
    val score: Double = 0.0,
)

/**
 * Structured outcome of invoking [LauncherPlugin.executeAction].
 */
data class PluginActionResult(
    val success: Boolean,
    val message: String = "",
    val data: Map<String, Any?> = emptyMap(),
    val deepLink: String? = null,
)

/**
 * Service Provider Interface implemented by native and sandboxed SmartHome Launcher plugins.
 */
interface LauncherPlugin {
    val manifest: PluginManifest
    suspend fun checkHealth(): PluginHealthReport
    suspend fun homeShelves(): List<PluginShelf> = emptyList()
    suspend fun search(query: String): List<PluginSearchHit> = emptyList()
    suspend fun executeAction(actionId: String, params: Map<String, Any?> = emptyMap()): PluginActionResult =
        PluginActionResult(success = false, message = "Action '$actionId' is not supported by '${manifest.slug}'")

    fun virtualAppFacet(): VirtualAppContribution? = null
    fun mediaCatalogFacet(): MediaCatalogProvider? = null
    fun audioSourceFacet(): AudioSourceProvider? = null
    fun smartHomeFacet(): SmartHomeInterfaceProvider? = null
    fun connectorFacet(): ConnectorInterfaceProvider? = null
    fun automationFacet(): AutomationProvider? = null
    fun notificationAssistantFacet(): NotificationAssistantProvider? = null
    fun notificationSourceFacet(): NotificationSourceProvider? = null
    fun updateSourceFacet(): UpdateSourceProvider? = null
    fun settingsFacet(): PluginSettingsProvider? = null
    fun inlinePreviewFacet(): InlinePreviewProvider? = null
}

/**
 * Host environment facade exposed to plugins at runtime.
 */
interface LauncherPluginHost {
    fun getOption(slug: String, key: String): Any?
    fun getOptions(slug: String): Map<String, Any?>
    fun getSecret(slug: String, key: String): String?
    suspend fun httpGet(slug: String, url: String, headers: Map<String, String> = emptyMap()): Result<String>
    fun log(slug: String, level: String, message: String)
    fun openDeepLink(uri: String): Boolean = false
}

/**
 * Thread-safe plugin registry enforcing non-removable built-in plugin protection.
 */
class PluginRegistry {
    private val plugins = ConcurrentHashMap<String, LauncherPlugin>()

    fun register(plugin: LauncherPlugin) {
        val slug = plugin.manifest.slug.trim()
        require(slug.isNotEmpty()) { "Plugin slug must not be blank" }
        plugins[slug] = plugin
    }

    /**
     * Uninstalls a plugin by slug. Core-protected or non-removable plugins are strictly rejected.
     */
    fun uninstall(slug: String): Result<PluginManifest> {
        val existing = plugins[slug]
            ?: return Result.failure(NoSuchElementException("Plugin '$slug' is not installed"))
        if (existing.manifest.isProtected) {
            return Result.failure(
                IllegalStateException("Plugin '$slug' is a protected core plugin and cannot be uninstalled"),
            )
        }
        plugins.remove(slug)
        return Result.success(existing.manifest)
    }

    /**
     * Soft-uninstalls a removable plugin via [configStore], keeping its saved configuration and
     * secrets so it can be reinstalled instantaneously.
     */
    fun softUninstall(slug: String, configStore: PluginConfigStore): Result<StoredPluginConfig> {
        val existing = plugins[slug]
            ?: return Result.failure(NoSuchElementException("Plugin '$slug' is not registered"))
        if (existing.manifest.isProtected) {
            return Result.failure(
                IllegalStateException("Plugin '$slug' is a protected core plugin and cannot be soft-uninstalled"),
            )
        }
        return Result.success(configStore.softUninstall(existing.manifest))
    }

    /**
     * Reinstalls a previously soft-uninstalled plugin via [configStore].
     */
    fun reinstall(slug: String, configStore: PluginConfigStore): Result<StoredPluginConfig> {
        val existing = plugins[slug]
            ?: return Result.failure(NoSuchElementException("Plugin '$slug' is not registered"))
        return Result.success(configStore.reinstall(existing.manifest))
    }

    /**
     * Returns plugins that are currently installed, enabled (honoring platform overrides),
     * and support [platform] when specified.
     */
    fun activePlugins(
        configStore: PluginConfigStore,
        platform: PluginPlatform? = null,
    ): List<LauncherPlugin> = list().filter { configStore.isEffectivelyActive(it.manifest, platform) }

    /**
     * Resolves typed provider facets across all active plugins matching [platform].
     */
    inline fun <reified T : Any> providersOf(
        configStore: PluginConfigStore,
        platform: PluginPlatform? = null,
    ): List<T> = buildList {
        for (plugin in activePlugins(configStore, platform)) {
            val candidate: Any? = when (T::class) {
                VirtualAppContribution::class -> plugin.virtualAppFacet() ?: (plugin as? VirtualAppContribution)
                MediaCatalogProvider::class -> plugin.mediaCatalogFacet() ?: (plugin as? MediaCatalogProvider)
                AudioSourceProvider::class -> plugin.audioSourceFacet() ?: (plugin as? AudioSourceProvider)
                SmartHomeInterfaceProvider::class -> plugin.smartHomeFacet() ?: (plugin as? SmartHomeInterfaceProvider)
                ConnectorInterfaceProvider::class -> plugin.connectorFacet() ?: (plugin as? ConnectorInterfaceProvider)
                AutomationProvider::class -> plugin.automationFacet() ?: (plugin as? AutomationProvider)
                NotificationAssistantProvider::class -> plugin.notificationAssistantFacet() ?: (plugin as? NotificationAssistantProvider)
                NotificationSourceProvider::class -> plugin.notificationSourceFacet() ?: (plugin as? NotificationSourceProvider)
                UpdateSourceProvider::class -> plugin.updateSourceFacet() ?: (plugin as? UpdateSourceProvider)
                PluginSettingsProvider::class -> plugin.settingsFacet() ?: (plugin as? PluginSettingsProvider)
                InlinePreviewProvider::class -> plugin.inlinePreviewFacet() ?: (plugin as? InlinePreviewProvider)
                else -> plugin as? T
            }
            if (candidate is T) add(candidate)
        }
    }

    fun virtualAppProviders(configStore: PluginConfigStore, platform: PluginPlatform? = null): List<VirtualAppContribution> =
        providersOf(configStore, platform)

    fun mediaCatalogProviders(configStore: PluginConfigStore, platform: PluginPlatform? = null): List<MediaCatalogProvider> =
        providersOf(configStore, platform)

    fun audioSourceProviders(configStore: PluginConfigStore, platform: PluginPlatform? = null): List<AudioSourceProvider> =
        providersOf(configStore, platform)

    fun smartHomeProviders(configStore: PluginConfigStore, platform: PluginPlatform? = null): List<SmartHomeInterfaceProvider> =
        providersOf(configStore, platform)

    fun connectorProviders(configStore: PluginConfigStore, platform: PluginPlatform? = null): List<ConnectorInterfaceProvider> =
        providersOf(configStore, platform)

    fun automationProviders(configStore: PluginConfigStore, platform: PluginPlatform? = null): List<AutomationProvider> =
        providersOf(configStore, platform)

    fun notificationAssistantProviders(
        configStore: PluginConfigStore,
        platform: PluginPlatform? = null,
    ): List<NotificationAssistantProvider> = providersOf(configStore, platform)

    fun notificationSourceProviders(
        configStore: PluginConfigStore,
        platform: PluginPlatform? = null,
    ): List<NotificationSourceProvider> = providersOf(configStore, platform)

    fun updateSourceProviders(
        configStore: PluginConfigStore,
        platform: PluginPlatform? = null,
    ): List<UpdateSourceProvider> = providersOf(configStore, platform)

    fun settingsProviders(configStore: PluginConfigStore, platform: PluginPlatform? = null): List<PluginSettingsProvider> =
        providersOf(configStore, platform)

    fun inlinePreviewProviders(configStore: PluginConfigStore, platform: PluginPlatform? = null): List<InlinePreviewProvider> =
        providersOf(configStore, platform)

    fun get(slug: String): LauncherPlugin? = plugins[slug]
    fun contains(slug: String): Boolean = plugins.containsKey(slug)
    fun list(): List<LauncherPlugin> = plugins.values.sortedWith(
        compareByDescending<LauncherPlugin> { it.manifest.builtin }.thenBy { it.manifest.name.lowercase() },
    )
    fun listBuiltin(): List<LauncherPlugin> = list().filter { it.manifest.isProtected }
    fun listRemovable(): List<LauncherPlugin> = list().filter { !it.manifest.isProtected }
    fun listByCapability(capability: PluginCapability): List<LauncherPlugin> =
        list().filter { capability in it.manifest.capabilities }

    /**
     * Evaluates `requires_plugins` dependencies for [slug] against this registry, [configStore],
     * and an optional host [extraCheck] (e.g. verifying required URL/token fields are populated).
     * Returns human-readable unmet dependency messages; empty list means all dependencies are met.
     */
    fun evaluateDependencies(
        slug: String,
        configStore: PluginConfigStore,
        extraCheck: (String) -> String? = { null },
    ): List<String> {
        val plugin = plugins[slug] ?: return emptyList()
        return buildList {
            for (depSlug in plugin.manifest.requiresPlugins) {
                val dep = plugins[depSlug]
                if (dep == null) {
                    add("Requires plugin '$depSlug' to be installed")
                    continue
                }
                val depConfig = configStore.load(dep.manifest)
                if (!depConfig.installed) {
                    add("Requires plugin '${dep.manifest.name}' to be installed")
                    continue
                }
                if (!depConfig.enabled) {
                    add("Requires plugin '${dep.manifest.name}' to be enabled")
                    continue
                }
                val extraIssue = extraCheck(depSlug)?.trim().orEmpty()
                if (extraIssue.isNotEmpty()) add(extraIssue)
            }
        }
    }

    suspend fun healthCheckAll(): Map<String, PluginHealthReport> = buildMap {
        for (plugin in list()) {
            val report = try {
                plugin.checkHealth()
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                PluginHealthReport(
                    slug = plugin.manifest.slug,
                    status = PluginHealthStatus.UNAVAILABLE,
                    message = ex.message ?: ex::class.simpleName.orEmpty(),
                )
            }
            put(plugin.manifest.slug, report)
        }
    }

    suspend fun collectHomeShelves(): List<PluginShelf> = buildList {
        for (plugin in listByCapability(PluginCapability.HOME_SHELVES)) {
            try {
                addAll(plugin.homeShelves())
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                // Isolate failing shelf providers so healthy plugins continue rendering.
            }
        }
    }

    suspend fun searchAll(query: String): List<PluginSearchHit> {
        val term = query.trim()
        if (term.isEmpty()) return emptyList()
        return buildList {
            for (plugin in listByCapability(PluginCapability.SEARCH_PROVIDER)) {
                try {
                    addAll(plugin.search(term))
                } catch (ex: CancellationException) {
                    throw ex
                } catch (_: Exception) {
                    // Isolate failing search providers so healthy plugins still return hits.
                }
            }
        }.sortedByDescending { it.score }
    }
}
