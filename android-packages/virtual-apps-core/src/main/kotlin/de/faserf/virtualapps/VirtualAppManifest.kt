// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

import androidx.annotation.DrawableRes

/**
 * Logical grouping for virtual apps rendered inside Phone & TV hub grids.
 */
enum class VirtualAppCategory(val displayName: String) {
    CORE("Core"),
    HERMES_ASSISTANT("Assistant"),
    HERMES_FLEET("Fleet & Ops"),
    HERMES_KNOWLEDGE("Knowledge"),
    HERMES_LIFESTYLE("Lifestyle"),
    HERMES_WEB("Web & Tools"),
    PLUGIN("Plugins"),
}

/**
 * Runtime availability state produced by capability and connectivity gating.
 */
sealed interface VirtualAppAvailability {
    val isLaunchable: Boolean

    data object Available : VirtualAppAvailability {
        override val isLaunchable: Boolean = true
    }

    data class OfflineLimited(val reason: String) : VirtualAppAvailability {
        override val isLaunchable: Boolean = true
    }

    data class MissingCapability(
        val capability: String,
        val reason: String,
    ) : VirtualAppAvailability {
        override val isLaunchable: Boolean = false
    }
}

/**
 * Long-press quick action published as a dynamic/pinned Android shortcut for a Sub-App.
 */
data class VirtualAppQuickAction(
    val id: String,
    val label: String,
    val deepLinkUri: String,
)

/**
 * Declarative manifest for a FaserF virtual app hosted inside the unified shell.
 * Supports dynamic shortcuts, pinned home screen shortcuts, standalone activity-alias toggling,
 * deduplicated Android Recents tasks, per-app notification channels, and subdomain PWAs.
 */
data class VirtualAppManifest(
    val id: String,
    val virtualPackage: String,
    val title: String,
    val subtitle: String,
    val category: VirtualAppCategory,
    val iconKey: String,
    @DrawableRes val iconRes: Int = 0,
    @DrawableRes val bannerRes: Int = 0,
    val deepLinkUri: String = deepLinkUriFor(id),
    val aliasClassName: String,
    val requiredCapability: String? = null,
    val supportsTv: Boolean = true,
    val supportsPhone: Boolean = true,
    val supportsOffline: Boolean = false,
    val defaultAliasOnPhone: Boolean = false,
    val defaultAliasOnTv: Boolean = false,
    val defaultHiddenInLauncher: Boolean = false,
    val enabledByDefault: Boolean = true,
    val legacyIds: List<String> = emptyList(),
    val pluginSlug: String = id,
    val accentColorArgb: Int = 0xFF0F172A.toInt(),
    val pwaSubdomainSlug: String = id.replace('_', '-'),
    val notificationChannelId: String = "vapp_$id",
    val hasSystemAlias: Boolean = false,
    val supportsLiveUpdates: Boolean = false,
    val supportsBubbles: Boolean = false,
    val quickActions: List<VirtualAppQuickAction> = emptyList(),
    val shareMimeTypes: List<String> = emptyList(),
) {
    fun supportsFormFactor(isTv: Boolean): Boolean = if (isTv) supportsTv else supportsPhone

    fun defaultAliasEnabled(isTv: Boolean): Boolean = if (isTv) defaultAliasOnTv else defaultAliasOnPhone

    fun validate(): List<String> = buildList {
        if (!ID_REGEX.matches(id)) add("Invalid virtual app id: $id")
        if (virtualPackage.isBlank()) add("virtualPackage must not be blank for $id")
        if (title.isBlank()) add("title must not be blank for $id")
        if (!deepLinkUri.startsWith(DEEP_LINK_SCHEME_PREFIX)) {
            add("deepLinkUri must start with $DEEP_LINK_SCHEME_PREFIX for $id")
        }
        if (aliasClassName.isBlank()) add("aliasClassName must not be blank for $id")
    }

    companion object {
        const val DEEP_LINK_SCHEME = "faserf-app"
        const val DEEP_LINK_SCHEME_PREFIX = "$DEEP_LINK_SCHEME://"
        private val ID_REGEX = Regex("^[a-z][a-z0-9_]*$")

        fun deepLinkUriFor(id: String): String = "$DEEP_LINK_SCHEME_PREFIX$id"

        fun parseDeepLinkId(uri: String?): String? {
            if (uri.isNullOrBlank() || !uri.startsWith(DEEP_LINK_SCHEME_PREFIX)) return null
            return uri.removePrefix(DEEP_LINK_SCHEME_PREFIX)
                .substringBefore('?')
                .substringBefore('/')
                .trim()
                .takeIf { it.isNotEmpty() }
        }
    }
}
