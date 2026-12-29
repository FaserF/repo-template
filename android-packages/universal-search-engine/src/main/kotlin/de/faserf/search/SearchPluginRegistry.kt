// SPDX-License-Identifier: MIT
package de.faserf.search

import java.util.Locale

/**
 * HA-integration-style extension descriptor allowing any builtin or third-party plugin
 * to attach search providers, slash commands, deep-search chips, bilingual synonyms,
 * and passive context signals onto the central Universal Search system plugin.
 */
data class SearchPluginExtension(
    val pluginSlug: String,
    val displayName: String,
    val providers: List<UniversalSearchProvider> = emptyList(),
    val customCommands: List<SearchCommandHint> = emptyList(),
    val deepSearchTargets: List<InAppDeepSearchTarget> = emptyList(),
    val synonyms: Map<String, List<String>> = emptyMap(),
    val contextProvider: (() -> UserContextMode?)? = null,
    val enabledByDefault: Boolean = true,
    val priority: Int = 50,
    val supportsInstantAnswers: Boolean = false,
)

/** Runtime snapshot exposed for plugin settings UIs & diagnostics sensors. */
data class SearchPluginStatus(
    val pluginSlug: String,
    val displayName: String,
    val enabled: Boolean,
    val priority: Int,
    val providerCount: Int,
    val commandCount: Int,
    val deepSearchCount: Int,
    val supportsInstantAnswers: Boolean,
)

/**
 * Thread-safe registry for Universal Search plugin extensions.
 * Mirrors Home Assistant integration attachment: plugins register via `facets: [search_provider]`
 * and users can enable/disable individual providers without restarting the search engine.
 */
class SearchPluginRegistry(
    initialDisabledSlugs: Set<String> = emptySet(),
    private val onDisabledChanged: ((Set<String>) -> Unit)? = null,
) {
    private val lock = Any()
    private val extensions = LinkedHashMap<String, SearchPluginExtension>()
    private val enabledOverrides = HashMap<String, Boolean>().apply {
        initialDisabledSlugs.forEach { put(normalizeSlug(it), false) }
    }

    fun register(extension: SearchPluginExtension) {
        val slug = normalizeSlug(extension.pluginSlug)
        require(slug.isNotEmpty()) { "pluginSlug must not be blank" }
        synchronized(lock) {
            extensions[slug] = extension.copy(pluginSlug = slug)
            if (slug !in enabledOverrides) {
                enabledOverrides[slug] = extension.enabledByDefault
            }
            if (extension.synonyms.isNotEmpty()) {
                CusmSearchScorer.registerSynonyms(extension.synonyms)
            }
        }
    }

    fun unregister(pluginSlug: String): Boolean {
        val slug = normalizeSlug(pluginSlug)
        return synchronized(lock) {
            extensions.remove(slug) != null
        }
    }

    fun setEnabled(pluginSlug: String, enabled: Boolean) {
        val slug = normalizeSlug(pluginSlug)
        val disabledSnapshot = synchronized(lock) {
            enabledOverrides[slug] = enabled
            disabledSlugsLocked()
        }
        onDisabledChanged?.invoke(disabledSnapshot)
    }

    fun isEnabled(pluginSlug: String): Boolean {
        val slug = normalizeSlug(pluginSlug)
        return synchronized(lock) {
            enabledOverrides[slug] ?: extensions[slug]?.enabledByDefault ?: false
        }
    }

    fun disabledSlugs(): Set<String> = synchronized(lock) { disabledSlugsLocked() }

    fun listExtensions(): List<SearchPluginStatus> = synchronized(lock) {
        extensions.values
            .sortedByDescending { it.priority }
            .map { ext ->
                SearchPluginStatus(
                    pluginSlug = ext.pluginSlug,
                    displayName = ext.displayName,
                    enabled = enabledOverrides[ext.pluginSlug] ?: ext.enabledByDefault,
                    priority = ext.priority,
                    providerCount = ext.providers.size,
                    commandCount = ext.customCommands.size,
                    deepSearchCount = ext.deepSearchTargets.size,
                    supportsInstantAnswers = ext.supportsInstantAnswers,
                )
            }
    }

    fun activeProviders(): List<UniversalSearchProvider> = synchronized(lock) {
        extensions.values
            .filter { enabledOverrides[it.pluginSlug] ?: it.enabledByDefault }
            .sortedByDescending { it.priority }
            .flatMap { it.providers }
    }

    fun activeCommands(): List<SearchCommandHint> = synchronized(lock) {
        extensions.values
            .filter { enabledOverrides[it.pluginSlug] ?: it.enabledByDefault }
            .sortedByDescending { it.priority }
            .flatMap { it.customCommands }
            .distinctBy { it.command.lowercase(Locale.ROOT) }
    }

    fun activeDeepSearchTargets(): List<InAppDeepSearchTarget> = synchronized(lock) {
        extensions.values
            .filter { enabledOverrides[it.pluginSlug] ?: it.enabledByDefault }
            .sortedByDescending { it.priority }
            .flatMap { it.deepSearchTargets }
            .distinctBy { it.id.lowercase(Locale.ROOT) }
    }

    fun mergedSynonyms(): Map<String, List<String>> = synchronized(lock) {
        val merged = LinkedHashMap<String, MutableSet<String>>()
        extensions.values
            .filter { enabledOverrides[it.pluginSlug] ?: it.enabledByDefault }
            .forEach { ext ->
                ext.synonyms.forEach { (k, vals) ->
                    val key = k.trim().lowercase(Locale.ROOT)
                    if (key.isNotEmpty()) {
                        merged.getOrPut(key) { LinkedHashSet() }
                            .addAll(vals.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() })
                    }
                }
            }
        merged.mapValues { it.value.toList() }
    }

    fun resolvePluginContext(): UserContextMode? = synchronized(lock) {
        extensions.values
            .filter { enabledOverrides[it.pluginSlug] ?: it.enabledByDefault }
            .sortedByDescending { it.priority }
            .firstNotNullOfOrNull { ext -> runCatching { ext.contextProvider?.invoke() }.getOrNull() }
    }

    private fun disabledSlugsLocked(): Set<String> =
        enabledOverrides.filterValues { !it }.keys.toSet()

    private fun normalizeSlug(raw: String): String =
        raw.trim().lowercase(Locale.ROOT)
}
