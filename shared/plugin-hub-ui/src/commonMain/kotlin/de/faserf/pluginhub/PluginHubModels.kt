// SPDX-License-Identifier: MIT
package de.faserf.pluginhub

import de.faserf.updater.UpdateCenterState
import de.faserf.updater.UpdateRowItem

/**
 * Top-level tabs rendered by [UnifiedPluginAndUpdateHub].
 */
enum class PluginHubTab(val wireId: String, val label: String) {
    UPDATES("updates", "Updates"),
    INSTALLED("installed", "Installed"),
    MARKETPLACE("marketplace", "Marketplace"),
    ;

    companion object {
        fun fromWire(value: String?): PluginHubTab? {
            val normalized = value?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.wireId == normalized }
        }
    }
}

/**
 * Platform-agnostic projection of a plugin entry shared across Android & Desktop.
 */
data class PluginHubPluginEntry(
    val slug: String,
    val name: String,
    val description: String,
    val version: String,
    val author: String = "",
    val category: String = "other",
    val installed: Boolean = false,
    val enabled: Boolean = false,
    val builtin: Boolean = false,
    val coreProtected: Boolean = false,
    val hasUpdate: Boolean = false,
    val latestVersion: String? = null,
    val healthStatus: String = "unknown",
    val settingsSectionId: String? = null,
    val isCommunity: Boolean = false,
    val iconUrl: String? = null,
)

/**
 * Complete UI state rendered by [UnifiedPluginAndUpdateHub].
 */
data class PluginHubUiState(
    val activeTab: PluginHubTab = PluginHubTab.UPDATES,
    val updateCenterState: UpdateCenterState = UpdateCenterState(),
    val installedPlugins: List<PluginHubPluginEntry> = emptyList(),
    val marketplacePlugins: List<PluginHubPluginEntry> = emptyList(),
    val isCheckingUpdates: Boolean = false,
    val isSyncing: Boolean = false,
    val searchQuery: String = "",
    val selectedCategory: String = "all",
    val errorMessage: String? = null,
    val lastSyncedLabel: String? = null,
) {
    /**
     * Live badge count combining launcher/fleet pending updates and plugin updates
     * while avoiding double-counting plugins already represented in [updateCenterState].
     */
    val pendingUpdateCount: Int
        get() {
            val representedIds = updateCenterState.pendingItems
                .flatMap { row ->
                    listOf(
                        row.id.lowercase(),
                        row.id.lowercase().removePrefix("plugin:"),
                    )
                }
                .toSet()
            val extraPluginUpdates = installedPlugins.count { plugin ->
                plugin.hasUpdate &&
                    plugin.slug.lowercase() !in representedIds &&
                    "plugin:${plugin.slug.lowercase()}" !in representedIds
            }
            return updateCenterState.totalPendingCount + extraPluginUpdates
        }
}

/**
 * Unified callback contract wired by Android, TV, and Desktop hosts into [UnifiedPluginAndUpdateHub].
 */
data class PluginHubCallbacks(
    val onTabSelected: (PluginHubTab) -> Unit = {},
    val onCheckUpdates: () -> Unit = {},
    val onUpdateItem: (UpdateRowItem) -> Unit = {},
    val onUpdateAll: (List<UpdateRowItem>) -> Unit = {},
    val onSkipItem: (UpdateRowItem) -> Unit = {},
    val onClearSkipItem: (UpdateRowItem) -> Unit = {},
    val onCancelItem: (UpdateRowItem) -> Unit = {},
    val onRefreshItem: (UpdateRowItem) -> Unit = {},
    val onLoadReleaseNotes: (suspend (UpdateRowItem) -> String?)? = null,
    val onOpenSelfOtaSettings: () -> Unit = {},
    val onInstallSelfOta: () -> Unit = {},
    val onCancelSelfOta: () -> Unit = {},
    val onTogglePlugin: (PluginHubPluginEntry, Boolean) -> Unit = { _, _ -> },
    val onInstallPlugin: (PluginHubPluginEntry) -> Unit = {},
    val onUninstallPlugin: (PluginHubPluginEntry) -> Unit = {},
    val onReinstallPlugin: (PluginHubPluginEntry) -> Unit = {},
    val onOpenPluginSettings: (PluginHubPluginEntry) -> Unit = {},
    val onAddCustomRepo: (String) -> Unit = {},
    val onOpenAiStudio: (() -> Unit)? = null,
    val onOpenAudioExtensions: (() -> Unit)? = null,
    val onSyncNow: () -> Unit = {},
    val onSearchChanged: (String) -> Unit = {},
    val onCategoryChanged: (String) -> Unit = {},
    val onOpenUrl: (String) -> Unit = {},
    val onRequestSelfOtaPermission: (() -> Unit)? = null,
    val onSkipSelfOta: (() -> Unit)? = null,
    val onSnoozeSelfOta: (() -> Unit)? = null,
    val onCopySha256: ((String) -> Unit)? = null,
)

/**
 * Pure filtering and categorization helpers shared by tabs and unit tests.
 */
object PluginHubFilters {
    const val CATEGORY_ALL = "all"

    fun categoriesOf(plugins: List<PluginHubPluginEntry>): List<String> =
        plugins.map { it.category.trim().lowercase().ifEmpty { "other" } }
            .distinct()
            .sorted()

    fun filterPlugins(
        plugins: List<PluginHubPluginEntry>,
        query: String,
        category: String,
    ): List<PluginHubPluginEntry> {
        val q = query.trim().lowercase()
        val cat = category.trim().lowercase().ifEmpty { CATEGORY_ALL }
        return plugins.filter { entry ->
            val catOk = cat == CATEGORY_ALL || entry.category.trim().lowercase() == cat
            val qOk = q.isEmpty() ||
                entry.name.lowercase().contains(q) ||
                entry.slug.lowercase().contains(q) ||
                entry.description.lowercase().contains(q) ||
                entry.author.lowercase().contains(q) ||
                entry.category.lowercase().contains(q)
            catOk && qOk
        }
    }

    fun filterUpdateRows(
        rows: List<UpdateRowItem>,
        query: String,
        category: String,
    ): List<UpdateRowItem> {
        val q = query.trim().lowercase()
        val cat = category.trim().lowercase().ifEmpty { CATEGORY_ALL }
        return rows.filter { row ->
            val catOk = cat == CATEGORY_ALL || row.categoryId.trim().lowercase() == cat
            val qOk = q.isEmpty() ||
                row.title.lowercase().contains(q) ||
                row.subtitle.lowercase().contains(q) ||
                row.categoryLabel.lowercase().contains(q) ||
                row.sourceLabel.lowercase().contains(q) ||
                row.deviceLabel.lowercase().contains(q)
            catOk && qOk
        }
    }

    private val CATEGORY_ACRONYMS = setOf("ai", "tv", "ha", "api", "ui", "ota", "mcp", "dns", "vpn", "iot", "adb")

    fun categoryLabel(category: String): String =
        category.replace('_', ' ')
            .replace('-', ' ')
            .split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { part ->
                val lower = part.lowercase()
                if (lower in CATEGORY_ACRONYMS) lower.uppercase()
                else part.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            }
            .ifEmpty { "Other" }
}
