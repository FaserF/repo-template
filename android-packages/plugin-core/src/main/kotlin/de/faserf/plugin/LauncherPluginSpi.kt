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
     * Uninstalls a plugin by slug. Built-in or non-removable plugins are strictly rejected.
     */
    fun uninstall(slug: String): Result<PluginManifest> {
        val existing = plugins[slug]
            ?: return Result.failure(NoSuchElementException("Plugin '$slug' is not installed"))
        if (!existing.manifest.removable || existing.manifest.builtin) {
            return Result.failure(
                IllegalStateException("Plugin '$slug' is a protected built-in plugin and cannot be uninstalled"),
            )
        }
        plugins.remove(slug)
        return Result.success(existing.manifest)
    }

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
                if (!configStore.load(dep.manifest).enabled) {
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
