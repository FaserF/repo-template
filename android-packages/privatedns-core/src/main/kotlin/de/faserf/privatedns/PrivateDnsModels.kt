// SPDX-License-Identifier: MIT
package de.faserf.privatedns

/** Android Settings.Global `private_dns_mode` values (API 28+). */
enum class PrivateDnsMode(val settingValue: String) {
    OFF("off"),
    OPPORTUNISTIC("opportunistic"),
    HOSTNAME("hostname"),
    ;

    companion object {
        fun fromSetting(raw: String?): PrivateDnsMode = when (raw?.trim()?.lowercase()) {
            "off" -> OFF
            "hostname" -> HOSTNAME
            else -> OPPORTUNISTIC
        }
    }
}

enum class PrivateDnsElevationTier {
    WRITE_SECURE_SETTINGS,
    SHIZUKU,
    ROOT,
    UNPRIVILEGED,
}

data class DnsProviderProfile(
    val id: String,
    val name: String,
    val hostname: String,
    val isBuiltIn: Boolean = false,
    val includeInCycle: Boolean = true,
) {
    companion object {
        /** Universal public DNS-over-TLS presets — zero private domains or personal endpoints. */
        val builtInPresets: List<DnsProviderProfile> = listOf(
            DnsProviderProfile("adguard", "AdGuard DNS", "dns.adguard-dns.com", isBuiltIn = true, includeInCycle = true),
            DnsProviderProfile("quad9", "Quad9", "dns.quad9.net", isBuiltIn = true, includeInCycle = true),
            DnsProviderProfile("cloudflare", "Cloudflare 1.1.1.1", "one.one.one.one", isBuiltIn = true, includeInCycle = false),
            DnsProviderProfile("mullvad", "Mullvad Base", "base.dns.mullvad.net", isBuiltIn = true, includeInCycle = false),
        )

        private val HOSTNAME_REGEX = Regex(
            """^(?=.{1,253}$)(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\.)+[a-zA-Z]{2,63}$""",
        )

        fun isValidHostname(raw: String): Boolean {
            val clean = raw.trim().lowercase()
            return clean.isNotEmpty() && !clean.contains("://") && !clean.contains("/") && HOSTNAME_REGEX.matches(clean)
        }
    }
}

enum class DnsRuleCondition {
    WIFI_SSID,
    MOBILE_DATA,
    TAILSCALE_CONNECTED,
    TAILSCALE_DISCONNECTED,
}

data class DnsAutoRule(
    val id: String,
    val label: String,
    val condition: DnsRuleCondition,
    val ssidPattern: String = "",
    val targetMode: PrivateDnsMode,
    val targetHostname: String = "",
    val enabled: Boolean = true,
)

data class PrivateDnsState(
    val mode: PrivateDnsMode,
    val hostname: String = "",
    val elevationTier: PrivateDnsElevationTier = PrivateDnsElevationTier.UNPRIVILEGED,
) {
    fun displayLabel(): String = when (mode) {
        PrivateDnsMode.OFF -> "Off"
        PrivateDnsMode.OPPORTUNISTIC -> "Auto"
        PrivateDnsMode.HOSTNAME -> hostname.ifBlank { "Custom" }
    }
}

sealed interface PrivateDnsApplyResult {
    data class Success(val state: PrivateDnsState) : PrivateDnsApplyResult
    data class ElevationRequired(val adbGrantCommand: String, val reason: String) : PrivateDnsApplyResult
    data class Failure(val error: String) : PrivateDnsApplyResult
}
