// SPDX-License-Identifier: MIT
package de.faserf.integration.companion

/** Logical grouping for first-class companion app integrations. */
enum class CompanionCategory(val label: String) {
    AI_AGENT("AI & Agents"),
    MESSAGING("Messaging"),
    MEDIA("Media"),
    SECURITY("Security"),
    PRODUCTIVITY("Productivity"),
    NEWS_DEALS("News & Deals"),
    SMART_HOME("Smart Home"),
    NETWORK("Network & DNS"),
}

/**
 * App-specific quick action exposed across Universal Search, Smart Long-Press Menus,
 * Minus-One Quick Rail, and Settings -> Companion Integrations.
 */
data class CompanionAction(
    val id: String,
    val label: String,
    val subtitle: String = "",
    val iconKey: String,
    val intentAction: String? = null,
    val deepLinkUri: String? = null,
    val pwaPath: String? = null,
    val internalRoute: String? = null,
)

/**
 * Declarative specification for a supported native app or PWA companion.
 * [packageCandidates] is ordered highest-priority first (e.g., ReVanced/Morphe ahead of stock).
 */
data class CompanionAppSpec(
    val id: String,
    val displayName: String,
    val category: CompanionCategory,
    val packageCandidates: List<String>,
    val iconKey: String,
    val searchUriTemplate: String? = null,
    val quickActions: List<CompanionAction> = emptyList(),
    val installUrl: String? = null,
    val isPwa: Boolean = false,
    val pwaKeywords: List<String> = emptyList(),
)

/** Resolution result combining a [CompanionAppSpec] with live device installation state. */
data class ResolvedCompanionApp(
    val spec: CompanionAppSpec,
    val installedPackage: String? = null,
    val installedPwaId: String? = null,
    val installedPwaUrl: String? = null,
) {
    val isInstalled: Boolean get() = installedPackage != null || installedPwaId != null
}
