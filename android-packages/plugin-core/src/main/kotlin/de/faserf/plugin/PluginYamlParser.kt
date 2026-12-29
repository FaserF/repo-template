// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/**
 * Strict, zero-reflection parser for HA-style `config.yaml`, `translations/<locale>.yaml`,
 * `repository.json`, and `audio-extensions/index.json` files.
 */
object PluginYamlParser {
    private val RANGE_REGEX = Regex("""^([a-z]+)\(\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*\)(\??)$""")
    private val LIST_REGEX = Regex("""^list\(\s*([^)]+)\s*\)(\??)$""")
    private val SIMPLE_TYPE_REGEX = Regex("""^([a-z]+)(\??)$""")

    fun parseManifest(yaml: String, defaultSlug: String? = null): PluginManifest {
        val root = SimpleYamlReader.parseToMap(yaml)
        val slug = root.string("slug") ?: defaultSlug?.trim()?.ifEmpty { null }
            ?: throw IllegalArgumentException("Plugin config.yaml is missing required 'slug'")
        val name = root.string("name") ?: slug
        val version = root.string("version")
            ?: throw IllegalArgumentException("Plugin '$slug' config.yaml is missing required 'version'")
        val builtin = root.bool("builtin") ?: false
        val removable = root.bool("removable") ?: !builtin
        val options = root.map("options")
        val rawSchema = root.map("schema")
        val secrets = root.stringList("secrets")

        val schema = LinkedHashMap<String, PluginOptionSpec>()
        for ((key, value) in rawSchema) {
            val specStr = value?.toString()?.trim()
                ?: throw IllegalArgumentException("Schema entry '$key' in plugin '$slug' must be a string")
            val parsed = parseSchemaSpec(key, specStr)
            schema[key] = parsed.copy(
                defaultValue = options[key],
                isSecret = parsed.isSecret || key in secrets,
            )
        }

        val capabilities = root.stringList("capabilities").mapNotNull { cap ->
            PluginCapability.fromWire(cap)
        }
        val permissions = root.stringList("permissions").mapNotNull { perm ->
            PluginPermission.fromWire(perm)
        }
        val requiresPlugins = (root.stringList("requires_plugins") + root.stringList("dependencies"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        val schemaVersion = root.string("schema_version") ?: "2.1"
        require(schemaVersion in PluginManifest.SUPPORTED_SCHEMA_VERSIONS) {
            "Plugin '$slug' uses unsupported schema_version '$schemaVersion' (expected one of ${PluginManifest.SUPPORTED_SCHEMA_VERSIONS.joinToString()})"
        }
        val kind = PluginKind.fromWire(root.string("kind")) ?: PluginKind.HYBRID
        val parsedPlatforms = root.stringList("platforms").mapNotNull(PluginPlatform::fromWire)
        val platforms = parsedPlatforms.ifEmpty { PluginPlatform.entries }
        val defaultEnabled = root.bool("default_enabled") ?: true
        val coreProtected = root.bool("core_protected") ?: false
        val facets = root.stringList("facets")
        val virtualAppId = root.string("virtual_app_id")
        val category = root.string("category") ?: "general"
        val availability = PluginAvailability.fromWire(root.string("availability"))
            ?: if (defaultEnabled) PluginAvailability.DEFAULT_ON else PluginAvailability.OPT_IN
        val presetDefaults = buildMap<String, Boolean> {
            for ((k, v) in root.map("preset_defaults")) {
                val boolVal = when (v) {
                    is Boolean -> v
                    is String -> v.trim().toBooleanStrictOrNull()
                    else -> null
                } ?: continue
                put(k.trim(), boolVal)
            }
        }
        val platformCapabilities = buildMap<PluginPlatform, PluginPlatformMode> {
            for ((k, v) in root.map("platform_capabilities")) {
                val platform = PluginPlatform.fromWire(k) ?: continue
                val mode = PluginPlatformMode.fromWire(v?.toString()) ?: continue
                put(platform, mode)
            }
        }
        val companionRequirements = root.stringList("companion_requirements")
        val allowPrivateNetwork = root.bool("allow_private_network")
            ?: root.map("permissions").let { it["allow_private_network"] as? Boolean }
            ?: (PluginPermission.ALLOW_PRIVATE_NETWORK in permissions)

        return PluginManifest(
            slug = slug,
            name = name,
            version = version,
            schemaVersion = schemaVersion,
            author = root.string("author").orEmpty(),
            description = root.string("description").orEmpty(),
            url = root.string("url").orEmpty(),
            builtin = builtin,
            removable = removable,
            engine = root.string("engine") ?: "sandboxed:js",
            capabilities = capabilities,
            permissions = permissions,
            allowedDomains = root.stringList("allowed_domains"),
            options = options,
            schema = schema,
            secrets = secrets,
            requiresPlugins = requiresPlugins,
            kind = kind,
            platforms = platforms,
            defaultEnabled = defaultEnabled,
            coreProtected = coreProtected,
            facets = facets,
            virtualAppId = virtualAppId,
            category = category,
            availability = availability,
            presetDefaults = presetDefaults,
            platformCapabilities = platformCapabilities,
            companionRequirements = companionRequirements,
            allowPrivateNetwork = allowPrivateNetwork,
            integrationType = root.string("integration_type") ?: "service",
            iotClass = root.string("iot_class") ?: "local_polling",
            qualityScale = root.string("quality_scale") ?: "silver",
            entities = root.stringList("entities"),
            actions = root.map("actions").mapValues { (_, v) -> v?.toString().orEmpty() },
            events = root.stringList("events"),
            settingsPlacement = PluginSettingsCodec.parsePlacement(root["settings_placement"]),
            settingsUi = PluginSettingsCodec.parseSettingsUi(root["settings_ui"]),
        )
    }

    fun parseTranslations(yaml: String, locale: String = "en"): PluginTranslations {
        val root = SimpleYamlReader.parseToMap(yaml)
        val flattened = LinkedHashMap<String, String>()
        flattenMap("", root, flattened)
        return PluginTranslations(locale = locale, strings = flattened)
    }

    fun parseRepositoryIndex(json: String): PluginRepositoryIndex {
        val obj = JSONObject(json)
        val pluginsArr = obj.optJSONArray("plugins") ?: JSONArray()
        val entries = buildList {
            for (i in 0 until pluginsArr.length()) {
                val e = pluginsArr.optJSONObject(i) ?: continue
                val slug = e.optCleanString("slug") ?: continue
                val builtin = e.optBoolean("builtin", false)
                add(
                    PluginRepositoryEntry(
                        slug = slug,
                        name = e.optCleanString("name") ?: slug,
                        version = e.optCleanString("version") ?: "0.0.0",
                        description = e.optCleanString("description").orEmpty(),
                        path = e.optCleanString("path") ?: slug,
                        engine = e.optCleanString("engine") ?: "sandboxed:js",
                        builtin = builtin,
                        removable = if (e.has("removable")) e.optBoolean("removable") else !builtin,
                        icon = e.optCleanString("icon") ?: "icon.svg",
                        capabilities = e.optJSONArray("capabilities").toStringList()
                            .mapNotNull(PluginCapability::fromWire),
                        sha256 = e.optCleanString("sha256"),
                        releaseUrl = e.optCleanString("release_url"),
                    ),
                )
            }
        }
        return PluginRepositoryIndex(
            name = obj.optCleanString("name") ?: "Plugin Repository",
            url = obj.optCleanString("url").orEmpty(),
            maintainer = obj.optCleanString("maintainer").orEmpty(),
            schemaVersion = obj.optCleanString("schema_version") ?: "2.1",
            channels = obj.optJSONArray("channels").toStringList().ifEmpty { listOf("stable") },
            audioExtensionsIndex = obj.optCleanString("audio_extensions_index"),
            plugins = entries,
        )
    }

    fun parseAudioExtensionCatalog(json: String): List<AudioExtensionCatalogEntry> {
        val trimmed = json.trim()
        val arr = if (trimmed.startsWith("[")) {
            JSONArray(trimmed)
        } else {
            val root = JSONObject(trimmed)
            root.optJSONArray("extensions") ?: root.optJSONArray("items") ?: JSONArray()
        }
        return buildList {
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val id = e.optCleanString("id") ?: e.optCleanString("slug") ?: continue
                add(
                    AudioExtensionCatalogEntry(
                        id = id,
                        name = e.optCleanString("name") ?: id,
                        version = e.optCleanString("version") ?: "0.0.0",
                        description = e.optCleanString("description").orEmpty(),
                        author = e.optCleanString("author").orEmpty(),
                        repoUrl = e.optCleanString("repo_url") ?: e.optCleanString("url").orEmpty(),
                        downloadUrl = e.optCleanString("download_url"),
                        sha256 = e.optCleanString("sha256"),
                        capabilities = e.optJSONArray("capabilities").toStringList(),
                        iconUrl = e.optCleanString("icon_url") ?: e.optCleanString("icon"),
                        tags = e.optJSONArray("tags").toStringList(),
                        verified = e.optBoolean("verified", false),
                    ),
                )
            }
        }
    }

    fun parseSchemaSpec(key: String, rawSpec: String): PluginOptionSpec {
        val spec = rawSpec.trim().lowercase()
        LIST_REGEX.matchEntire(spec)?.let { m ->
            val choices = m.groupValues[1].split('|').map { it.trim() }.filter { it.isNotEmpty() }
            require(choices.isNotEmpty()) { "list() schema for '$key' must define at least one choice" }
            return PluginOptionSpec(
                key = key,
                type = PluginOptionType.LIST,
                required = m.groupValues[2].isEmpty(),
                choices = choices,
            )
        }
        RANGE_REGEX.matchEntire(spec)?.let { m ->
            val type = PluginOptionType.fromWire(m.groupValues[1])
                ?: throw IllegalArgumentException("Unsupported range schema type '${m.groupValues[1]}' for '$key'")
            val min = m.groupValues[2].toDouble()
            val max = m.groupValues[3].toDouble()
            require(min <= max) { "Schema range min > max for '$key': $rawSpec" }
            return PluginOptionSpec(
                key = key,
                type = type,
                required = m.groupValues[4].isEmpty(),
                min = min,
                max = max,
            )
        }
        SIMPLE_TYPE_REGEX.matchEntire(spec)?.let { m ->
            val type = PluginOptionType.fromWire(m.groupValues[1])
                ?: throw IllegalArgumentException("Unsupported schema type '${m.groupValues[1]}' for '$key'")
            return PluginOptionSpec(
                key = key,
                type = type,
                required = m.groupValues[2].isEmpty(),
                isSecret = type == PluginOptionType.PASSWORD,
            )
        }
        throw IllegalArgumentException("Invalid schema specification for '$key': '$rawSpec'")
    }

    fun validateOptions(manifest: PluginManifest, values: Map<String, Any?>): List<PluginValidationError> {
        val errors = mutableListOf<PluginValidationError>()
        for ((key, spec) in manifest.schema) {
            val value = values[key]
            val isBlank = value == null || (value is String && value.isBlank())
            if (isBlank) {
                if (spec.required && !spec.isSecret) {
                    errors.add(PluginValidationError(key, "Required option '$key' is missing"))
                }
                continue
            }
            when (spec.type) {
                PluginOptionType.BOOL -> {
                    if (value !is Boolean) errors.add(PluginValidationError(key, "Expected boolean for '$key'"))
                }
                PluginOptionType.STR, PluginOptionType.PASSWORD -> {
                    if (value !is String) errors.add(PluginValidationError(key, "Expected string for '$key'"))
                }
                PluginOptionType.URL -> {
                    val urlStr = value as? String
                    if (urlStr == null || !isValidHttpUrl(urlStr)) {
                        errors.add(PluginValidationError(key, "Expected valid http(s) URL for '$key'"))
                    }
                }
                PluginOptionType.INT -> {
                    val num = toLongStrict(value)
                    if (num == null) {
                        errors.add(PluginValidationError(key, "Expected integer for '$key'"))
                    } else {
                        if (spec.min != null && num < spec.min) {
                            errors.add(PluginValidationError(key, "Value $num is below minimum ${spec.min.toLong()}"))
                        }
                        if (spec.max != null && num > spec.max) {
                            errors.add(PluginValidationError(key, "Value $num exceeds maximum ${spec.max.toLong()}"))
                        }
                    }
                }
                PluginOptionType.FLOAT -> {
                    val num = toDoubleStrict(value)
                    if (num == null || num.isNaN() || num.isInfinite()) {
                        errors.add(PluginValidationError(key, "Expected number for '$key'"))
                    } else {
                        if (spec.min != null && num < spec.min) {
                            errors.add(PluginValidationError(key, "Value $num is below minimum ${spec.min}"))
                        }
                        if (spec.max != null && num > spec.max) {
                            errors.add(PluginValidationError(key, "Value $num exceeds maximum ${spec.max}"))
                        }
                    }
                }
                PluginOptionType.LIST -> {
                    val str = value as? String
                    if (str == null || spec.choices.none { it.equals(str, ignoreCase = true) }) {
                        errors.add(
                            PluginValidationError(key, "Value '$value' must be one of ${spec.choices.joinToString("|")}"),
                        )
                    }
                }
            }
        }
        return errors
    }

    private fun flattenMap(prefix: String, map: Map<String, Any?>, out: MutableMap<String, String>) {
        for ((k, v) in map) {
            val fullKey = if (prefix.isEmpty()) k else "$prefix.$k"
            when (v) {
                is Map<*, *> -> {
                    @Suppress("UNCHECKED_CAST")
                    flattenMap(fullKey, v as Map<String, Any?>, out)
                }
                null -> Unit
                else -> out[fullKey] = v.toString()
            }
        }
    }

    private fun isValidHttpUrl(value: String): Boolean = try {
        val uri = URI(value.trim())
        (uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) && !uri.host.isNullOrBlank()
    } catch (_: IllegalArgumentException) {
        false
    }

    private fun toLongStrict(value: Any): Long? = when (value) {
        is Int -> value.toLong()
        is Long -> value
        is Double -> if (value % 1.0 == 0.0) value.toLong() else null
        is Float -> if (value % 1.0f == 0.0f) value.toLong() else null
        else -> null
    }

    private fun toDoubleStrict(value: Any): Double? = when (value) {
        is Number -> value.toDouble()
        else -> null
    }

    private fun Map<String, Any?>.string(key: String): String? = get(key)?.toString()?.trim()?.ifEmpty { null }
    private fun Map<String, Any?>.bool(key: String): Boolean? = get(key) as? Boolean
    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.map(key: String): Map<String, Any?> = get(key) as? Map<String, Any?> ?: emptyMap()
    private fun Map<String, Any?>.stringList(key: String): List<String> =
        (get(key) as? List<*>)?.mapNotNull { it?.toString()?.trim()?.ifEmpty { null } } ?: emptyList()
}
