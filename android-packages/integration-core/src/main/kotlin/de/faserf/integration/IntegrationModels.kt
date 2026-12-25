// SPDX-License-Identifier: MIT
package de.faserf.integration

/** Supported first-grade integrations in the FaserF ecosystem. */
enum class IntegrationId(val slug: String, val supportsStandalone: Boolean, val supportsHaPanel: Boolean) {
    TAILSCALE("tailscale", supportsStandalone = true, supportsHaPanel = false),
    FINANCE_HUB("finance_hub", supportsStandalone = false, supportsHaPanel = true),
    OPENWRT("openwrt", supportsStandalone = false, supportsHaPanel = true),
    SHIELD_DNS("shielddns", supportsStandalone = true, supportsHaPanel = true),
    AEGIS_BOT("aegisbot", supportsStandalone = true, supportsHaPanel = true),
    PAPERLESS_NGX("paperless_ngx", supportsStandalone = true, supportsHaPanel = false),
    SEERR("seerr", supportsStandalone = true, supportsHaPanel = false),
    JELLYFIN("jellyfin", supportsStandalone = true, supportsHaPanel = false),
    DBF("dbf", supportsStandalone = true, supportsHaPanel = false),
    PRIVATE_DNS("private_dns", supportsStandalone = true, supportsHaPanel = false),
    GEMINI("gemini", supportsStandalone = true, supportsHaPanel = false),
    VIRTUAL_ANDROID("virtual_android", supportsStandalone = true, supportsHaPanel = false),
    MAIL_HUB("mail_hub", supportsStandalone = false, supportsHaPanel = true),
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
