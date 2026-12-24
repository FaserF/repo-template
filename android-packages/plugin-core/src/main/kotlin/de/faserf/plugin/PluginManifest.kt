// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.json.JSONArray
import org.json.JSONObject

/**
 * Standardized launcher capabilities exposed by a plugin manifest.
 */
enum class PluginCapability(val wireName: String) {
    HOME_SHELVES("home_shelves"),
    MEDIA_SOURCE("media_source"),
    CINEMA_SOURCE("cinema_source"),
    REQUEST_PROVIDER("request_provider"),
    SEARCH_PROVIDER("search_provider"),
    SETTINGS_PANEL("settings_panel"),
    AUTOMATION_ACTIONS("automation_actions"),
    THEME_TOKENS("theme_tokens"),
    ;

    companion object {
        fun fromWire(value: String?): PluginCapability? =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) }
    }
}

/**
 * Permissions requested by a plugin. High-risk permissions trigger escalation diffs on update.
 */
enum class PluginPermission(val wireName: String, val isHighRisk: Boolean = false) {
    NETWORK("network", true),
    STORAGE("storage", false),
    NOTIFICATIONS("notifications", false),
    MEDIA_PLAYBACK("media_playback", false),
    LIBRARY_READ("library_read", false),
    LIBRARY_WRITE("library_write", true),
    SECRETS("secrets", true),
    BACKGROUND_SYNC("background_sync", false),
    UI_OVERLAY("ui_overlay", false),
    ;

    companion object {
        fun fromWire(value: String?): PluginPermission? =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) }
    }
}

/**
 * Supported schema option value types matching HA-style `config.yaml` definitions.
 */
enum class PluginOptionType(val wireName: String) {
    BOOL("bool"),
    STR("str"),
    URL("url"),
    PASSWORD("password"),
    INT("int"),
    FLOAT("float"),
    LIST("list"),
    ;

    companion object {
        fun fromWire(value: String?): PluginOptionType? =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) }
    }
}

/**
 * Typed specification for a single plugin configuration option.
 */
data class PluginOptionSpec(
    val key: String,
    val type: PluginOptionType,
    val required: Boolean = true,
    val min: Double? = null,
    val max: Double? = null,
    val choices: List<String> = emptyList(),
    val defaultValue: Any? = null,
    val isSecret: Boolean = (type == PluginOptionType.PASSWORD),
)

/**
 * Structured validation failure returned by schema/DSL/config validators.
 */
data class PluginValidationError(
    val field: String,
    val message: String,
)

/**
 * Parsed HA-style `config.yaml` plugin manifest shared across Android & Desktop.
 */
data class PluginManifest(
    val slug: String,
    val name: String,
    val version: String,
    val schemaVersion: String = "1.0",
    val author: String = "",
    val description: String = "",
    val url: String = "",
    val builtin: Boolean = false,
    val removable: Boolean = !builtin,
    val engine: String = "sandboxed:js",
    val capabilities: List<PluginCapability> = emptyList(),
    val permissions: List<PluginPermission> = emptyList(),
    val allowedDomains: List<String> = emptyList(),
    val options: Map<String, Any?> = emptyMap(),
    val schema: Map<String, PluginOptionSpec> = emptyMap(),
    val secrets: List<String> = emptyList(),
    val requiresPlugins: List<String> = emptyList(),
) {
    /**
     * Returns true when this plugin is locked as an official built-in and cannot be uninstalled.
     */
    val isProtected: Boolean
        get() = builtin || !removable

    fun allSecretKeys(): Set<String> = buildSet {
        addAll(secrets)
        schema.values.filter { it.isSecret }.forEach { add(it.key) }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("slug", slug)
        put("name", name)
        put("version", version)
        put("schema_version", schemaVersion)
        put("author", author)
        put("description", description)
        put("url", url)
        put("builtin", builtin)
        put("removable", removable)
        put("engine", engine)
        put("capabilities", JSONArray(capabilities.map { it.wireName }))
        put("permissions", JSONArray(permissions.map { it.wireName }))
        put("allowed_domains", JSONArray(allowedDomains))
        put("options", JSONObject().apply { options.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } })
        put("secrets", JSONArray(secrets))
        put("requires_plugins", JSONArray(requiresPlugins))
    }
}

/**
 * Entry inside a `repository.json` plugin catalog index.
 */
data class PluginRepositoryEntry(
    val slug: String,
    val name: String,
    val version: String,
    val description: String = "",
    val path: String = slug,
    val engine: String = "sandboxed:js",
    val builtin: Boolean = false,
    val removable: Boolean = !builtin,
    val icon: String = "icon.svg",
    val capabilities: List<PluginCapability> = emptyList(),
    val sha256: String? = null,
    val releaseUrl: String? = null,
)

/**
 * Parsed `repository.json` index representing an official or third-party plugin repo.
 */
data class PluginRepositoryIndex(
    val name: String,
    val url: String,
    val maintainer: String = "",
    val schemaVersion: String = "1.0",
    val channels: List<String> = listOf("stable"),
    val audioExtensionsIndex: String? = null,
    val plugins: List<PluginRepositoryEntry> = emptyList(),
)

/**
 * Curated entry in `audio-extensions/index.json`.
 */
data class AudioExtensionCatalogEntry(
    val id: String,
    val name: String,
    val version: String,
    val description: String = "",
    val author: String = "",
    val repoUrl: String = "",
    val downloadUrl: String? = null,
    val sha256: String? = null,
    val capabilities: List<String> = emptyList(),
    val iconUrl: String? = null,
    val tags: List<String> = emptyList(),
    val verified: Boolean = false,
)

/**
 * Localized strings parsed from `translations/<locale>.yaml`.
 */
data class PluginTranslations(
    val locale: String,
    val strings: Map<String, String>,
) {
    operator fun get(key: String): String? = strings[key]
    fun resolve(key: String, fallback: String = key): String = strings[key] ?: fallback
}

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
