// SPDX-License-Identifier: MIT
package de.faserf.integration

/** Supported first-grade integrations in the FaserF ecosystem with canonical plugin & feature IDs. */
enum class IntegrationId(
    val slug: String,
    val supportsStandalone: Boolean,
    val supportsHaPanel: Boolean,
    val pluginSlug: String = slug,
    val featureId: String = slug,
) {
    TAILSCALE("tailscale", supportsStandalone = true, supportsHaPanel = false, pluginSlug = "tailscale", featureId = "tailscale"),
    FINANCE_HUB("finance_hub", supportsStandalone = false, supportsHaPanel = true, pluginSlug = "finance-hub", featureId = "finance"),
    OPENWRT("openwrt", supportsStandalone = false, supportsHaPanel = true, pluginSlug = "openwrt", featureId = "openwrt"),
    SHIELD_DNS("shielddns", supportsStandalone = true, supportsHaPanel = true, pluginSlug = "shielddns", featureId = "shielddns"),
    AEGIS_BOT("aegisbot", supportsStandalone = true, supportsHaPanel = true, pluginSlug = "aegisbot", featureId = "aegisbot"),
    PAPERLESS_NGX("paperless_ngx", supportsStandalone = true, supportsHaPanel = false, pluginSlug = "paperless", featureId = "paperless"),
    SEERR("seerr", supportsStandalone = true, supportsHaPanel = false, pluginSlug = "seerr", featureId = "seerr"),
    JELLYFIN("jellyfin", supportsStandalone = true, supportsHaPanel = false, pluginSlug = "jellyfin", featureId = "jellyfin"),
    DBF("dbf", supportsStandalone = true, supportsHaPanel = false, pluginSlug = "dbf-transit", featureId = "dbf"),
    PRIVATE_DNS("private_dns", supportsStandalone = true, supportsHaPanel = false, pluginSlug = "private-dns", featureId = "private_dns"),
    GEMINI("gemini", supportsStandalone = true, supportsHaPanel = false, pluginSlug = "google-home", featureId = "gemini"),
    VIRTUAL_ANDROID("virtual_android", supportsStandalone = true, supportsHaPanel = false, pluginSlug = "virtual-android", featureId = "virtual_android"),
    MAIL_HUB("mail_hub", supportsStandalone = false, supportsHaPanel = true, pluginSlug = "ha-mail-hub-notify", featureId = "mail_hub"),
    ;

    fun storeUrl(siteUrl: String = "https://faserf.github.io/smarthome-launcher"): String =
        "${siteUrl.trimEnd('/')}/store/$pluginSlug/"

    fun myUrl(siteUrl: String = "https://faserf.github.io/smarthome-launcher"): String =
        "${siteUrl.trimEnd('/')}/my/?redirect=plugin&slug=$pluginSlug"
}

enum class ConnectionMode {
    DIRECT,
    HA_BRIDGE,
    HYBRID,
    LOCAL_OS,
    UNCONFIGURED,
}

enum class HealthStatus {
    OK,
    DEGRADED,
    OFFLINE,
    UNCONFIGURED,
}

data class IntegrationHealth(
    val status: HealthStatus,
    val mode: ConnectionMode,
    val latencyMs: Long = -1L,
    val detail: String = "",
)

data class IntegrationQuickAction(
    val id: String,
    val label: String,
    val iconKey: String = "bolt",
    val isDestructive: Boolean = false,
)

data class IntegrationMetric(
    val label: String,
    val value: String,
    val isAlert: Boolean = false,
)

data class IntegrationWidgetSnapshot(
    val id: IntegrationId,
    val title: String,
    val subtitle: String,
    val badge: String = "",
    val isAlert: Boolean = false,
    val metrics: List<IntegrationMetric> = emptyList(),
    val quickActions: List<IntegrationQuickAction> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis(),
)

data class PwaLaunchSpec(
    val url: String,
    val title: String,
    val authHeaders: Map<String, String> = emptyMap(),
    val allowEmbedded: Boolean = true,
    val enableDarkModeHint: Boolean = true,
    val haPanelPath: String? = null,
)

/**
 * Dual-mode connector mode resolution: prefers DIRECT when a standalone endpoint is configured,
 * falls back to HA_BRIDGE when HA is available, and uses HYBRID when both are active.
 */
fun resolveConnectionMode(
    directUrl: String,
    haUrl: String,
    haDomainAvailable: Boolean,
): ConnectionMode {
    val hasDirect = directUrl.trim().startsWith("http://") || directUrl.trim().startsWith("https://")
    val hasHa = (haUrl.trim().startsWith("http://") || haUrl.trim().startsWith("https://")) && haDomainAvailable
    return when {
        hasDirect && hasHa -> ConnectionMode.HYBRID
        hasDirect -> ConnectionMode.DIRECT
        hasHa -> ConnectionMode.HA_BRIDGE
        else -> ConnectionMode.UNCONFIGURED
    }
}
