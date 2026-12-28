// SPDX-License-Identifier: MIT
package de.faserf.common.widgets

/** Shared cross-module identifiers for all 18 Smart Home Launcher native widgets. */
enum class WidgetSnapshotId {
    AT_A_GLANCE,
    WEATHER,
    CALENDAR,
    HOME_CONTROLS,
    MEDIA_NOW_PLAYING,
    QUICK_ACTIONS,
    PRIVATE_DNS,
    TAILSCALE,
    DBF_DEPARTURES,
    FINANCE_HUB,
    OPENWRT,
    SHIELD_DNS,
    AEGIS_BOT,
    PAPERLESS_NGX,
    HERMES_AI,
    JELLYFIN_PICKS,
    LIVE_UPDATES,
    FLEET_STATUS,
}

enum class WidgetHealth {
    OK,
    WARN,
    ERROR,
    OFFLINE,
    UNCONFIGURED,
    LOADING,
}

enum class WidgetSpanHint {
    HERO,
    WIDE,
    COMPACT,
}

enum class WidgetCategory {
    ESSENTIALS,
    HOME_AND_MEDIA,
    AI_AND_FLEET,
    COMMUTE_AND_NETWORK,
    INTEGRATIONS,
}

data class WidgetMetric(
    val label: String,
    val value: String,
    val isAlert: Boolean = false,
) {
    fun displayText(): String = when {
        label.isNotBlank() && value.isNotBlank() -> "$label: $value"
        value.isNotBlank() -> value
        else -> label
    }
}

data class WidgetActionSpec(
    val id: String,
    val label: String,
    val iconKey: String = "",
    val isPrimary: Boolean = false,
)

/**
 * Unified snapshot model feeding TV Bento cards, Phone SmartHome Widgets,
 * Phone Home Grid tiles, and Android OS Glance AppWidgets.
 */
data class WidgetSnapshot(
    val id: WidgetSnapshotId,
    val title: String,
    val headline: String = "",
    val subtitle: String = "",
    val badge: String = "",
    val heroValue: String = "",
    val metrics: List<WidgetMetric> = emptyList(),
    val actions: List<WidgetActionSpec> = emptyList(),
    val health: WidgetHealth = WidgetHealth.OK,
    val updatedAtEpochMs: Long = 0L,
    val isConfigured: Boolean = true,
    val isStale: Boolean = false,
    val progressPercent: Int? = null,
    val extraLines: List<String> = emptyList(),
    val category: WidgetCategory = WidgetCategory.INTEGRATIONS,
    val defaultSpan: WidgetSpanHint = WidgetSpanHint.COMPACT,
)

/** Shared pure-Kotlin design tokens for consistent Bento & Glance widget geometry. */
object WidgetDesignSpec {
    const val CORNER_HERO_DP = 28
    const val CORNER_CARD_DP = 22
    const val CORNER_GLANCE_DP = 22
    const val CORNER_PILL_DP = 999
    const val MIN_TOUCH_TARGET_DP = 48
    const val STALE_THRESHOLD_MS = 10L * 60L * 1_000L
    const val AUTO_REFRESH_INTERVAL_MS = 2L * 60L * 1_000L
}
