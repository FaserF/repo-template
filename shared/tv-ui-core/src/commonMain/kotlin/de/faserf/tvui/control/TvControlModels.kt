// SPDX-License-Identifier: MIT
package de.faserf.tvui.control

/**
 * Pure KMP UI state models for the centralized 10-foot TV Control Center shared by
 * Android TV (Home Assistant & Google Home) and Desktop / Linux TV shells.
 */
data class TvControlCategory(
    val id: String,
    val label: String,
    val iconKey: String = "apps",
    val count: Int = 0,
    val isSpecial: Boolean = false,
)

data class TvControlTileModel(
    val id: String,
    val name: String,
    val domain: String,
    val stateLabel: String,
    val isOn: Boolean,
    val isUnavailable: Boolean = false,
    val roomName: String = "",
    val isPinned: Boolean = false,
    val isHidden: Boolean = false,
    val brightnessPct: Int? = null,
    val colorTempK: Int? = null,
    val supportsBrightness: Boolean = false,
    val supportsColorTemp: Boolean = false,
    val supportsColor: Boolean = false,
    val temperatureC: Float? = null,
    val targetTempC: Float? = null,
    val iconKey: String = domain,
) {
    val hasDetails: Boolean
        get() = domain == "light" || domain == "climate" || supportsBrightness || supportsColorTemp || supportsColor || temperatureC != null || targetTempC != null
}

data class TvControlToolItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val iconKey: String = "settings",
    val badge: String? = null,
    val active: Boolean = false,
    val visible: Boolean = true,
)

data class TvControlStatusBadge(
    val label: String,
    val connected: Boolean,
)

data class TvControlLightPreset(
    val id: String,
    val label: String,
    val brightnessPct: Int,
    val colorTempK: Int? = null,
    val rgbHex: Long? = null,
)

data class TvControlUiState(
    val title: String = "Control",
    val sourceLabel: String = "",
    val activeCount: Int = 0,
    val isLoading: Boolean = false,
    val statusBadges: List<TvControlStatusBadge> = emptyList(),
    val categories: List<TvControlCategory> = emptyList(),
    val selectedCategoryId: String = "pinned",
    val tiles: List<TvControlTileModel> = emptyList(),
    val tools: List<TvControlToolItem> = emptyList(),
    val emptyTitle: String = "No devices in this view",
    val emptySubtitle: String = "Choose another room or category on the left.",
)

val DEFAULT_TV_LIGHT_PRESETS: List<TvControlLightPreset> = listOf(
    TvControlLightPreset("warm", "Warm", 65, colorTempK = 2700),
    TvControlLightPreset("cozy", "Cozy", 35, colorTempK = 2200),
    TvControlLightPreset("daylight", "Daylight", 95, colorTempK = 5000),
    TvControlLightPreset("focus", "Focus", 100, colorTempK = 4300),
    TvControlLightPreset("night", "Night", 12, colorTempK = 2000),
    TvControlLightPreset("pct_25", "25%", 25),
    TvControlLightPreset("pct_50", "50%", 50),
    TvControlLightPreset("pct_100", "100%", 100),
)
