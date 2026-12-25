// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

/**
 * Resolved unified route for the media & routines virtual app ecosystem.
 * Keeps the 2 primary media apps (`CORE_MEDIA` + `CORE_MUSIC`) and `CORE_ROUTINES`
 * canonical while mapping legacy standalone IDs (`cinema`, `video`, `streaming_hub`, `media_hub`)
 * to `CORE_MEDIA` with explicit sub-tab routing metadata.
 */
data class UnifiedMediaRoute(
    val targetAppId: String,
    val initialSubTab: String? = null,
    val isLegacyAlias: Boolean = false,
    val supersededId: String? = null,
    val deepLinkUri: String = VirtualAppManifest.deepLinkUriFor(targetAppId),
)

object VirtualAppMediaRouting {
    const val SUBTAB_HOME = "home"
    const val SUBTAB_CINEMA = "cinema"
    const val SUBTAB_VIDEO = "video"
    const val SUBTAB_LIVE_TV = "live_tv"
    const val SUBTAB_OFFLINE = "offline"

    /** Legacy standalone media identifiers aliased to `CORE_MEDIA` sub-tabs in unified mode. */
    val LEGACY_MEDIA_SUB_TABS: Map<String, String> = mapOf(
        VirtualAppRegistry.CORE_CINEMA to SUBTAB_CINEMA,
        VirtualAppRegistry.CORE_VIDEO to SUBTAB_VIDEO,
        VirtualAppRegistry.CORE_STREAMING_HUB to SUBTAB_LIVE_TV,
        "streaming-hub" to SUBTAB_LIVE_TV,
        "media_hub" to SUBTAB_HOME,
        "mediahub" to SUBTAB_HOME,
    )

    val SUPERSEDED_LEGACY_MEDIA_IDS: Set<String> = LEGACY_MEDIA_SUB_TABS.keys

    fun isSupersededLegacyMediaId(id: String, unifiedModeActive: Boolean = true): Boolean {
        if (!unifiedModeActive) return false
        return id.trim().lowercase() in SUPERSEDED_LEGACY_MEDIA_IDS
    }

    fun resolveUnifiedMediaRoute(
        idOrUri: String,
        unifiedModeActive: Boolean = true,
    ): UnifiedMediaRoute? {
        val trimmed = idOrUri.trim()
        if (trimmed.isEmpty()) return null

        val isUri = trimmed.startsWith(VirtualAppManifest.DEEP_LINK_SCHEME_PREFIX)
        val rawId = if (isUri) {
            VirtualAppManifest.parseDeepLinkId(trimmed)?.lowercase() ?: return null
        } else {
            trimmed.substringBefore('?').substringBefore('/').lowercase()
        }
        val queryTab = parseQueryParam(trimmed, "tab")

        val legacySubTab = LEGACY_MEDIA_SUB_TABS[rawId]
        if (legacySubTab != null) {
            val resolvedTab = queryTab ?: legacySubTab
            return if (unifiedModeActive) {
                UnifiedMediaRoute(
                    targetAppId = VirtualAppRegistry.CORE_MEDIA,
                    initialSubTab = resolvedTab,
                    isLegacyAlias = true,
                    supersededId = rawId,
                    deepLinkUri = "${VirtualAppManifest.deepLinkUriFor(VirtualAppRegistry.CORE_MEDIA)}?tab=$resolvedTab",
                )
            } else {
                UnifiedMediaRoute(
                    targetAppId = rawId,
                    initialSubTab = queryTab,
                    isLegacyAlias = false,
                    supersededId = null,
                    deepLinkUri = VirtualAppManifest.deepLinkUriFor(rawId),
                )
            }
        }

        return when (rawId) {
            VirtualAppRegistry.CORE_MEDIA -> UnifiedMediaRoute(
                targetAppId = VirtualAppRegistry.CORE_MEDIA,
                initialSubTab = queryTab,
                isLegacyAlias = false,
                deepLinkUri = buildUri(VirtualAppRegistry.CORE_MEDIA, queryTab),
            )
            VirtualAppRegistry.CORE_MUSIC -> UnifiedMediaRoute(
                targetAppId = VirtualAppRegistry.CORE_MUSIC,
                initialSubTab = queryTab,
                isLegacyAlias = false,
                deepLinkUri = buildUri(VirtualAppRegistry.CORE_MUSIC, queryTab),
            )
            VirtualAppRegistry.CORE_ROUTINES,
            VirtualAppRegistry.HERMES_AUTOMATIONS,
            "automation",
            -> UnifiedMediaRoute(
                targetAppId = VirtualAppRegistry.HERMES_AUTOMATIONS,
                initialSubTab = queryTab,
                isLegacyAlias = rawId != VirtualAppRegistry.HERMES_AUTOMATIONS,
                supersededId = null,
                deepLinkUri = buildUri(VirtualAppRegistry.CORE_ROUTINES, queryTab),
            )
            else -> null
        }
    }

    private fun buildUri(host: String, tab: String?): String =
        if (tab.isNullOrBlank()) VirtualAppManifest.deepLinkUriFor(host)
        else "${VirtualAppManifest.deepLinkUriFor(host)}?tab=$tab"

    private fun parseQueryParam(raw: String, key: String): String? {
        val query = raw.substringAfter('?', "")
        if (query.isEmpty()) return null
        return query.split('&')
            .mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null else pair.substring(0, idx) to pair.substring(idx + 1)
            }
            .firstOrNull { (k, _) -> k.equals(key, ignoreCase = true) }
            ?.second
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }
}
