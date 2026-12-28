// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.json.JSONArray
import org.json.JSONObject

/**
 * Non-destructive AI personalization layer stored alongside a plugin's configuration.
 */
data class PluginPersonalizationOverride(
    val slug: String,
    val titleOverride: String? = null,
    val accentColorHex: String? = null,
    val hiddenShelves: List<String> = emptyList(),
    val shelfOrder: List<String> = emptyList(),
    val customBadges: Map<String, String> = emptyMap(),
    val customTokens: Map<String, String> = emptyMap(),
    val notes: String? = null,
    val updatedAtEpochMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("slug", slug)
        put("title_override", titleOverride)
        put("accent_color_hex", accentColorHex)
        put("hidden_shelves", JSONArray(hiddenShelves))
        put("shelf_order", JSONArray(shelfOrder))
        put("custom_badges", JSONObject(customBadges))
        put("custom_tokens", JSONObject(customTokens))
        put("notes", notes)
        put("updated_at_epoch_ms", updatedAtEpochMs)
    }

    companion object {
        fun fromJson(obj: JSONObject, fallbackSlug: String = ""): PluginPersonalizationOverride {
            val hidden = obj.optJSONArray("hidden_shelves").toStringList()
            val order = obj.optJSONArray("shelf_order").toStringList()
            val badges = obj.optJSONObject("custom_badges").toStringMap()
            val tokens = obj.optJSONObject("custom_tokens").toStringMap()
            return PluginPersonalizationOverride(
                slug = obj.optString("slug", "").trim().ifEmpty { fallbackSlug },
                titleOverride = obj.optCleanString("title_override"),
                accentColorHex = obj.optCleanString("accent_color_hex"),
                hiddenShelves = hidden,
                shelfOrder = order,
                customBadges = badges,
                customTokens = tokens,
                notes = obj.optCleanString("notes"),
                updatedAtEpochMs = obj.optLong("updated_at_epoch_ms", 0L),
            )
        }
    }
}

internal fun JSONObject.optCleanString(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key, "").trim().ifEmpty { null }
}

internal fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return buildList(length()) {
        for (i in 0 until length()) {
            if (!isNull(i)) {
                val value = optString(i, "").trim()
                if (value.isNotEmpty()) add(value)
            }
        }
    }
}

internal fun JSONObject?.toStringMap(): Map<String, String> {
    if (this == null) return emptyMap()
    val out = LinkedHashMap<String, String>()
    for (k in keys()) {
        val v = optCleanString(k)
        if (v != null) out[k] = v
    }
    return out
}
