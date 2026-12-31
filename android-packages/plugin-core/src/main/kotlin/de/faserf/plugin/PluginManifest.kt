// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.json.JSONArray
import org.json.JSONObject

/**
 * High-level plugin archetype introduced by Plugin Standard v2.
 */
enum class PluginKind(val wireName: String) {
    VIRTUAL_APP("virtual_app"),
    INTERFACE("interface"),
    MEDIA_PROVIDER("media_provider"),
    AUDIO_PROVIDER("audio_provider"),
    SYSTEM_FEATURE("system_feature"),
    HYBRID("hybrid"),
    AUTONOMOUS_ASSISTANT("autonomous_assistant"),
    NOTIFICATION_SOURCE("notification_source"),
    UPDATE_SOURCE("update_source"),
    ;

    companion object {
        fun fromWire(value: String?): PluginKind? =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) }
    }
}

/**
 * Target runtime platforms supported by a plugin manifest.
 */
enum class PluginPlatform(val wireName: String) {
    ANDROID_TV("android_tv"),
    ANDROID_PHONE("android_phone"),
    WINDOWS("windows"),
    WEB("web"),
    ;

    companion object {
        fun fromWire(value: String?): PluginPlatform? =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) }
    }
}

/**
 * Default rollout availability introduced by Plugin Standard v2.
 */
enum class PluginAvailability(val wireName: String) {
    DEFAULT_ON("default_on"),
    OPT_IN("opt_in"),
    ;

    companion object {
        fun fromWire(value: String?): PluginAvailability? =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) }
    }
}

/**
 * Execution mode for a plugin on a given target platform.
 */
enum class PluginPlatformMode(val wireName: String) {
    NATIVE("native"),
    REMOTE_RELAY("remote_relay"),
    UNSUPPORTED("unsupported"),
    ;

    companion object {
        fun fromWire(value: String?): PluginPlatformMode? =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) }
    }
}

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
    VIRTUAL_APP("virtual_app"),
    AUDIO_SOURCE("audio_source"),
    SMART_HOME_INTERFACE("smart_home_interface"),
    CONNECTOR_INTERFACE("connector_interface"),
    WIDGET_PROVIDER("widget_provider"),
    SYSTEM_FEATURE("system_feature"),
    PWA_HOST("pwa_host"),
    NOTIFICATION_ASSISTANT("notification_assistant"),
    NOTIFICATION_SOURCE("notification_source"),
    UPDATE_SOURCE("update_source"),
    INLINE_PREVIEW("inline_preview"),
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
    ALLOW_PRIVATE_NETWORK("allow_private_network", true),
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
 * How a plugin's settings contribution mounts inside the launcher settings hierarchy.
 */
enum class PluginSettingsMountMode(val wireName: String) {
    INLINE("inline"),
    SUBPAGE("subpage"),
    SECTION("section"),
    ;

    companion object {
        fun fromWire(value: String?): PluginSettingsMountMode? =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) }
    }
}

/**
 * Declarative settings placement requested by a plugin manifest (`settings_placement`).
 */
data class PluginSettingsPlacement(
    val targetGroup: String = "connections",
    val mountMode: PluginSettingsMountMode = PluginSettingsMountMode.SUBPAGE,
    val order: Int = 100,
    val title: String? = null,
    val subtitle: String? = null,
    val iconKey: String? = null,
    val keywords: List<String> = emptyList(),
)

/**
 * Parsed HA-style `config.yaml` plugin manifest shared across Android & Desktop.
 */
data class PluginManifest(
    val slug: String,
    val name: String,
    val version: String,
    val schemaVersion: String = "2.1",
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
    val kind: PluginKind = PluginKind.HYBRID,
    val platforms: List<PluginPlatform> = PluginPlatform.entries,
    val defaultEnabled: Boolean = true,
    val coreProtected: Boolean = false,
    val facets: List<String> = emptyList(),
    val virtualAppId: String? = null,
    val category: String = "general",
    val availability: PluginAvailability = if (defaultEnabled) PluginAvailability.DEFAULT_ON else PluginAvailability.OPT_IN,
    val presetDefaults: Map<String, Boolean> = emptyMap(),
    val platformCapabilities: Map<PluginPlatform, PluginPlatformMode> = emptyMap(),
    val companionRequirements: List<String> = emptyList(),
    val allowPrivateNetwork: Boolean = false,
    val integrationType: String = "service",
    val iotClass: String = "local_polling",
    val qualityScale: String = "silver",
    val entities: List<String> = emptyList(),
    val actions: Map<String, String> = emptyMap(),
    val events: List<String> = emptyList(),
    val settingsPlacement: PluginSettingsPlacement? = null,
    val settingsUi: List<PluginUiNode> = emptyList(),
) {
    /**
     * Returns true when this plugin declares explicit LAN/overlay network permission.
     */
    val requestsPrivateNetwork: Boolean
        get() = allowPrivateNetwork || PluginPermission.ALLOW_PRIVATE_NETWORK in permissions

    /**
     * Returns true when outbound HTTP calls to RFC1918/CGNAT/ULA hosts are permitted for this plugin.
     * Cloud metadata, loopback, and link-local hosts remain unconditionally blocked by [PluginHttpSecurity].
     */
    fun allowsPrivateNetworkAccess(userApproved: Boolean): Boolean =
        requestsPrivateNetwork && (builtin || userApproved)

    /**
     * Effective facet names, inferring sensible defaults from [kind] when manifests omit `facets`.
     */
    fun resolvedFacets(): List<String> {
        if (facets.isNotEmpty()) return facets
        return when (kind) {
            PluginKind.NOTIFICATION_SOURCE -> listOf("notification_source")
            PluginKind.UPDATE_SOURCE -> listOf("update_source")
            PluginKind.AUTONOMOUS_ASSISTANT -> listOf("notification_assistant")
            PluginKind.VIRTUAL_APP -> listOf("virtual_app", "home_shelves", "search_provider")
            PluginKind.INTERFACE -> listOf("connector_interface", "home_shelves", "search_provider")
            PluginKind.MEDIA_PROVIDER -> listOf("media_provider", "home_shelves", "search_provider")
            PluginKind.AUDIO_PROVIDER -> listOf("audio_provider", "home_shelves", "search_provider")
            PluginKind.SYSTEM_FEATURE -> listOf("home_shelves")
            PluginKind.HYBRID -> listOf("virtual_app", "home_shelves", "search_provider")
        }
    }
    /**
     * Returns true when this plugin is locked by the OS kernel and cannot be uninstalled.
     * Official built-in plugins with `removable = true` and `coreProtected = false`
     * may be soft-uninstalled and reinstalled cleanly.
     */
    val isProtected: Boolean
        get() = coreProtected || !removable

    /**
     * Returns true when this plugin declares support for [platform].
     */
    fun supportsPlatform(platform: PluginPlatform): Boolean = platform in platforms

    /**
     * Returns the declared execution mode on [platform], falling back to NATIVE when supported
     * and UNSUPPORTED otherwise.
     */
    fun platformModeFor(platform: PluginPlatform): PluginPlatformMode =
        platformCapabilities[platform]
            ?: if (supportsPlatform(platform)) PluginPlatformMode.NATIVE else PluginPlatformMode.UNSUPPORTED

    /**
     * Returns whether this plugin defaults to enabled for [presetId] (e.g. `minimal_standalone`,
     * `default`, `faserf_default`), falling back to [defaultEnabled].
     */
    fun isEnabledForPreset(presetId: String): Boolean =
        presetDefaults[presetId] ?: defaultEnabled

    fun allSecretKeys(): Set<String> = buildSet {
        addAll(secrets)
        schema.values.filter { it.isSecret }.forEach { add(it.key) }
    }

    /** Creates a schema-aware [PluginOptionsReader] over [options] and [secrets]. */
    fun optionsReader(
        options: Map<String, Any?> = this.options,
        secrets: Map<String, String?> = emptyMap(),
    ): PluginOptionsReader = PluginOptionsReader.fromMap(options = options, secrets = secrets, manifest = this)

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
        put("kind", kind.wireName)
        put("platforms", JSONArray(platforms.map { it.wireName }))
        put("default_enabled", defaultEnabled)
        put("core_protected", coreProtected)
        put("facets", JSONArray(facets))
        put("virtual_app_id", virtualAppId ?: JSONObject.NULL)
        put("category", category)
        put("availability", availability.wireName)
        put("preset_defaults", JSONObject().apply { presetDefaults.forEach { (k, v) -> put(k, v) } })
        put("platform_capabilities", JSONObject().apply {
            platformCapabilities.forEach { (k, v) -> put(k.wireName, v.wireName) }
        })
        put("companion_requirements", JSONArray(companionRequirements))
        put("allow_private_network", requestsPrivateNetwork)
        put("integration_type", integrationType)
        put("iot_class", iotClass)
        put("quality_scale", qualityScale)
        put("entities", JSONArray(entities))
        put("actions", JSONObject().apply { actions.forEach { (k, v) -> put(k, v) } })
        put("events", JSONArray(events))
        settingsPlacement?.let { put("settings_placement", PluginSettingsCodec.placementToJson(it)) }
        if (settingsUi.isNotEmpty()) put("settings_ui", PluginSettingsCodec.settingsUiToJson(settingsUi))
    }

    companion object {
        val SUPPORTED_SCHEMA_VERSIONS: Set<String> = setOf("2.1")

        fun fromJson(obj: JSONObject): PluginManifest {
            val builtin = obj.optBoolean("builtin", false)
            val removable = if (obj.has("removable")) obj.optBoolean("removable") else !builtin
            val optionsMap = LinkedHashMap<String, Any?>()
            obj.optJSONObject("options")?.let { opts ->
                for (k in opts.keys()) {
                    val v = opts.opt(k)
                    optionsMap[k] = if (v == null || v === JSONObject.NULL) null else v
                }
            }
            val platforms = obj.optJSONArray("platforms").toStringList()
                .mapNotNull(PluginPlatform::fromWire)
                .ifEmpty { PluginPlatform.entries }
            val defaultEnabled = obj.optBoolean("default_enabled", true)
            val availability = PluginAvailability.fromWire(obj.optCleanString("availability"))
                ?: if (defaultEnabled) PluginAvailability.DEFAULT_ON else PluginAvailability.OPT_IN
            val presetDefaults = buildMap<String, Boolean> {
                obj.optJSONObject("preset_defaults")?.let { pd ->
                    for (k in pd.keys()) {
                        val v = pd.opt(k)
                        if (v is Boolean) put(k.trim(), v)
                    }
                }
            }
            val platformCapabilities = buildMap<PluginPlatform, PluginPlatformMode> {
                obj.optJSONObject("platform_capabilities")?.let { pc ->
                    for (k in pc.keys()) {
                        val platform = PluginPlatform.fromWire(k) ?: continue
                        val mode = PluginPlatformMode.fromWire(pc.optCleanString(k)) ?: continue
                        put(platform, mode)
                    }
                }
            }
            return PluginManifest(
                slug = obj.getString("slug"),
                name = obj.optCleanString("name") ?: obj.getString("slug"),
                version = obj.optCleanString("version") ?: "0.0.0",
                schemaVersion = obj.optCleanString("schema_version") ?: "2.1",
                author = obj.optCleanString("author").orEmpty(),
                description = obj.optCleanString("description").orEmpty(),
                url = obj.optCleanString("url").orEmpty(),
                builtin = builtin,
                removable = removable,
                engine = obj.optCleanString("engine") ?: "sandboxed:js",
                capabilities = obj.optJSONArray("capabilities").toStringList()
                    .mapNotNull(PluginCapability::fromWire),
                permissions = obj.optJSONArray("permissions").toStringList()
                    .mapNotNull(PluginPermission::fromWire),
                allowedDomains = obj.optJSONArray("allowed_domains").toStringList(),
                options = optionsMap,
                secrets = obj.optJSONArray("secrets").toStringList(),
                requiresPlugins = obj.optJSONArray("requires_plugins").toStringList(),
                kind = PluginKind.fromWire(obj.optCleanString("kind")) ?: PluginKind.HYBRID,
                platforms = platforms,
                defaultEnabled = defaultEnabled,
                coreProtected = obj.optBoolean("core_protected", false),
                facets = obj.optJSONArray("facets").toStringList(),
                virtualAppId = obj.optCleanString("virtual_app_id"),
                category = obj.optCleanString("category") ?: "general",
                availability = availability,
                presetDefaults = presetDefaults,
                platformCapabilities = platformCapabilities,
                companionRequirements = obj.optJSONArray("companion_requirements").toStringList(),
                allowPrivateNetwork = obj.optBoolean("allow_private_network", false),
                integrationType = obj.optCleanString("integration_type") ?: "service",
                iotClass = obj.optCleanString("iot_class") ?: "local_polling",
                qualityScale = obj.optCleanString("quality_scale") ?: "silver",
                entities = obj.optJSONArray("entities").toStringList(),
                actions = buildMap {
                    obj.optJSONObject("actions")?.let { act ->
                        for (k in act.keys()) act.optCleanString(k)?.let { put(k, it) }
                    }
                },
                events = obj.optJSONArray("events").toStringList(),
                settingsPlacement = obj.optJSONObject("settings_placement")?.let(PluginSettingsCodec::parsePlacementFromJson),
                settingsUi = obj.optJSONArray("settings_ui")?.let(PluginSettingsCodec::parseSettingsUi).orEmpty(),
            )
        }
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
    val schemaVersion: String = "2.1",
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
