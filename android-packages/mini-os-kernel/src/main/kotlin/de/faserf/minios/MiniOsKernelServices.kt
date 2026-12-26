// SPDX-License-Identifier: MIT
package de.faserf.minios

import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.OsCapabilityRegistry
import de.faserf.plugin.PluginCapability
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginKind
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.PluginSearchHit
import de.faserf.plugin.VirtualAppContribution
import kotlinx.coroutines.CancellationException

/**
 * Guards core-protected system plugins from uninstallation or accidental disabling.
 * Official built-in plugins with `removable = true` and `coreProtected = false` are allowed
 * to be disabled or soft-uninstalled and later reinstalled cleanly.
 */
class MiniOsSystemFeatureGuard {
    fun canHardUninstall(manifest: PluginManifest): Result<Unit> =
        if (manifest.isProtected) {
            Result.failure(
                IllegalStateException("Plugin '${manifest.slug}' is core-protected and cannot be uninstalled"),
            )
        } else {
            Result.success(Unit)
        }

    fun canSoftUninstall(manifest: PluginManifest): Result<Unit> =
        if (manifest.isProtected) {
            Result.failure(
                IllegalStateException("Plugin '${manifest.slug}' is core-protected and cannot be soft-uninstalled"),
            )
        } else {
            Result.success(Unit)
        }

    fun canDisable(manifest: PluginManifest): Result<Unit> =
        if (manifest.coreProtected) {
            Result.failure(
                IllegalStateException("Plugin '${manifest.slug}' is core-protected and cannot be disabled"),
            )
        } else {
            Result.success(Unit)
        }
}

/**
 * Computes effective per-platform surfaces and virtual app contributions from the registry
 * and config store.
 */
class MiniOsPluginSurfaceResolver(
    private val registry: PluginRegistry,
    private val configStore: PluginConfigStore,
) {
    fun resolveAll(platform: MiniOsPlatform): List<MiniOsPluginSurface> =
        registry.list().map { plugin ->
            val manifest = plugin.manifest
            val cfg = configStore.load(manifest)
            val active = configStore.isEffectivelyActive(manifest, platform)
            val vApp = plugin.virtualAppFacet()
            MiniOsPluginSurface(
                slug = manifest.slug,
                name = manifest.name,
                kind = manifest.kind,
                category = manifest.category,
                installed = cfg.installed,
                enabled = cfg.enabled,
                effectiveActive = active,
                isProtected = manifest.isProtected,
                supportedPlatforms = manifest.platforms,
                virtualAppId = manifest.virtualAppId ?: vApp?.appId,
                declaredFacets = manifest.facets,
                deepLink = vApp?.deepLink ?: manifest.virtualAppId?.let { "faserf-app://$it" },
                platformMode = manifest.platformModeFor(platform),
                availability = manifest.availability,
                companionRequirements = manifest.companionRequirements,
            )
        }

    fun resolveActive(platform: MiniOsPlatform): List<MiniOsPluginSurface> =
        resolveAll(platform).filter { it.effectiveActive }

    fun resolveByKind(kind: PluginKind, platform: MiniOsPlatform): List<MiniOsPluginSurface> =
        resolveActive(platform).filter { it.kind == kind }

    fun resolveVirtualApps(platform: MiniOsPlatform): List<VirtualAppContribution> =
        registry.virtualAppProviders(configStore, platform)
}

/**
 * Universal cross-facet search bus fanning out queries across active search, connector,
 * media catalog, and audio source providers with strict per-plugin error isolation.
 */
class MiniOsUniversalSearchBus(
    private val capabilities: OsCapabilityRegistry,
    private val registry: PluginRegistry,
    private val configStore: PluginConfigStore,
) {
    suspend fun search(query: String, platform: MiniOsPlatform): MiniOsSearchResult {
        val term = query.trim()
        if (term.isEmpty()) return MiniOsSearchResult(query = "")

        val errors = LinkedHashMap<String, String>()
        val searchHits = buildList {
            for (plugin in registry.activePlugins(configStore, platform)) {
                if (PluginCapability.SEARCH_PROVIDER !in plugin.manifest.capabilities) continue
                try {
                    addAll(plugin.search(term))
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    errors[plugin.manifest.slug] = ex.message ?: ex::class.simpleName.orEmpty()
                }
            }
        }.sortedByDescending { it.score }

        val connectorHits = buildList<PluginSearchHit> {
            for ((slug, provider) in capabilities.connectorInterfaces(platform)) {
                try {
                    addAll(provider.connectorSearch(term))
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    errors["$slug:connector"] = ex.message ?: ex::class.simpleName.orEmpty()
                }
            }
        }.sortedByDescending { it.score }

        val mediaHits = capabilities.searchMedia(term, platform)
        val audioHits = capabilities.searchAudioTracks(term, platform)

        return MiniOsSearchResult(
            query = term,
            hits = searchHits,
            connectorHits = connectorHits,
            mediaHits = mediaHits,
            audioHits = audioHits,
            errors = errors,
        )
    }
}

/**
 * Deterministic boot coordinator that registers plugins, validates dependencies,
 * and computes the initial [MiniOsBootReport].
 */
class MiniOsBootCoordinator(
    private val registry: PluginRegistry,
    private val configStore: PluginConfigStore,
    private val surfaceResolver: MiniOsPluginSurfaceResolver,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    fun boot(
        platform: MiniOsPlatform,
        plugins: List<LauncherPlugin> = emptyList(),
    ): MiniOsBootReport {
        plugins.forEach { registry.register(it) }
        val surfaces = surfaceResolver.resolveAll(platform)
        val active = surfaces.filter { it.effectiveActive }
        val unmetDeps = LinkedHashMap<String, List<String>>()
        for (surface in active) {
            val issues = registry.evaluateDependencies(surface.slug, configStore)
            if (issues.isNotEmpty()) unmetDeps[surface.slug] = issues
        }
        return MiniOsBootReport(
            platform = platform,
            registeredCount = surfaces.size,
            activeCount = active.size,
            protectedCount = surfaces.count { it.isProtected },
            softUninstalledCount = surfaces.count { !it.installed },
            disabledCount = surfaces.count { it.installed && !it.enabled },
            platformFilteredCount = surfaces.count { it.installed && platform !in it.supportedPlatforms },
            unmetDependencies = unmetDeps,
            bootTimestampMs = clockMs(),
        )
    }
}
