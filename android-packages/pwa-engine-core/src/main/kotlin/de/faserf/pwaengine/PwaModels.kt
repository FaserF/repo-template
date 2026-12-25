// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import org.json.JSONObject

data class InstalledPwa(
    val id: String,
    val name: String,
    val shortName: String,
    val startUrl: String,
    val scopeUrl: String,
    val iconPath: String? = null,
    val themeColorHex: String? = null,
    val backgroundColorHex: String? = null,
    val displayMode: String = "standalone",
    val notificationsEnabled: Boolean = true,
    val mediaBridgeEnabled: Boolean = true,
    val pullToRefresh: Boolean = false,
    val installedAtMs: Long = System.currentTimeMillis(),
    val version: String = DEFAULT_VERSION,
    val lastUpdatedMs: Long = installedAtMs,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("shortName", shortName)
        put("startUrl", startUrl)
        put("scopeUrl", scopeUrl)
        put("iconPath", iconPath ?: JSONObject.NULL)
        put("themeColorHex", themeColorHex ?: JSONObject.NULL)
        put("backgroundColorHex", backgroundColorHex ?: JSONObject.NULL)
        put("displayMode", displayMode)
        put("notificationsEnabled", notificationsEnabled)
        put("mediaBridgeEnabled", mediaBridgeEnabled)
        put("pullToRefresh", pullToRefresh)
        put("installedAtMs", installedAtMs)
        put("version", version.ifBlank { DEFAULT_VERSION })
        put("lastUpdatedMs", lastUpdatedMs)
    }

    companion object {
        const val DEFAULT_VERSION = "1.0"

        fun fromJson(obj: JSONObject): InstalledPwa {
            val installedAt = obj.optLong("installedAtMs", 0L)
            return InstalledPwa(
                id = obj.getString("id"),
                name = obj.optString("name", "Web App").ifBlank { "Web App" },
                shortName = obj.optString("shortName", obj.optString("name", "Web App")).ifBlank { "Web App" },
                startUrl = obj.getString("startUrl"),
                scopeUrl = obj.optString("scopeUrl", obj.getString("startUrl")),
                iconPath = obj.optStringOrNull("iconPath"),
                themeColorHex = obj.optStringOrNull("themeColorHex"),
                backgroundColorHex = obj.optStringOrNull("backgroundColorHex"),
                displayMode = obj.optString("displayMode", "standalone").ifBlank { "standalone" },
                notificationsEnabled = obj.optBoolean("notificationsEnabled", true),
                mediaBridgeEnabled = obj.optBoolean("mediaBridgeEnabled", true),
                pullToRefresh = obj.optBoolean("pullToRefresh", false),
                installedAtMs = installedAt,
                version = obj.optStringOrNull("version")?.trim()?.ifBlank { DEFAULT_VERSION } ?: DEFAULT_VERSION,
                lastUpdatedMs = obj.optLong("lastUpdatedMs", installedAt),
            )
        }
    }
}

data class PwaIconCandidate(
    val url: String,
    val sizes: String = "",
    val type: String = "",
    val purpose: String = "any",
)

data class PwaManifestMetadata(
    val name: String,
    val shortName: String,
    val startUrl: String,
    val scopeUrl: String,
    val iconUrl: String? = null,
    val themeColorHex: String? = null,
    val backgroundColorHex: String? = null,
    val displayMode: String = "standalone",
    val description: String? = null,
    val manifestUrl: String? = null,
    val icons: List<PwaIconCandidate> = emptyList(),
    val version: String = InstalledPwa.DEFAULT_VERSION,
    val lastUpdatedMs: Long = System.currentTimeMillis(),
)

data class HtmlPageMetadata(
    val title: String? = null,
    val applicationName: String? = null,
    val description: String? = null,
    val themeColorHex: String? = null,
    val manifestUrl: String? = null,
    val appleTouchIconUrl: String? = null,
    val iconUrl: String? = null,
)

data class PwaMediaState(
    val pwaId: String,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val artworkUrl: String? = null,
    val isPlaying: Boolean = false,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

internal fun JSONObject.optStringOrNull(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key).takeIf { it.isNotBlank() }
}
