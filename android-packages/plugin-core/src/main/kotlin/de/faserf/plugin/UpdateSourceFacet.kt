// SPDX-License-Identifier: MIT
package de.faserf.plugin

/**
 * Capability flags advertised by an [UpdateSourceProvider] plugin facet.
 */
data class PluginUpdateSourceCapabilities(
    val canInstall: Boolean = true,
    val canSkip: Boolean = false,
    val canCancel: Boolean = false,
    val canRefreshItem: Boolean = false,
    val supportsBackup: Boolean = false,
    val supportsReleaseNotes: Boolean = false,
    val supportsSpecificVersion: Boolean = false,
    val supportsLiveStream: Boolean = false,
    val supportsCustomSources: Boolean = false,
)

/**
 * Normalized outcome returned by an [UpdateSourceProvider] action call.
 */
data class PluginUpdateActionResult(
    val ok: Boolean,
    val message: String = "",
    val error: String = "",
    val dataJson: String = "{}",
)

/**
 * Universal modular SPI for `kind: update_source` / `facets: [update_source]` plugins.
 * Uses JSON payloads so `plugin-core` stays decoupled from `updater-core`.
 */
interface UpdateSourceProvider {
    val providerId: String
    val displayName: String
    val defaultCategoryId: String
    val defaultCategoryLabel: String
    fun capabilities(): PluginUpdateSourceCapabilities = PluginUpdateSourceCapabilities()
    suspend fun checkUpdates(contextJson: String = "{}"): List<String> = emptyList()
    suspend fun installUpdate(itemId: String, optionsJson: String = "{}"): PluginUpdateActionResult
    suspend fun skipUpdate(itemId: String): PluginUpdateActionResult =
        PluginUpdateActionResult(ok = false, error = "unsupported")
    suspend fun clearSkip(itemId: String): PluginUpdateActionResult =
        PluginUpdateActionResult(ok = false, error = "unsupported")
    suspend fun cancelUpdate(itemId: String): PluginUpdateActionResult =
        PluginUpdateActionResult(ok = false, error = "unsupported")
    suspend fun refreshItem(itemId: String): String? = null
    suspend fun fetchReleaseNotes(itemId: String): String? = null
    suspend fun executeProviderAction(actionId: String, paramsJson: String = "{}"): PluginUpdateActionResult =
        PluginUpdateActionResult(ok = false, error = "unsupported")
}
