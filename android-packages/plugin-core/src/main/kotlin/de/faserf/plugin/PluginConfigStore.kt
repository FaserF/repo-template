// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

/**
 * Secret storage backend delegated to platform secure storage (Android EncryptedSharedPreferences / Windows DPAPI).
 */
interface PluginSecretVault {
    fun getSecret(slug: String, key: String): String?
    fun putSecret(slug: String, key: String, value: String)
    fun removeSecret(slug: String, key: String)
    fun listSecretKeys(slug: String): Set<String> = emptySet()
}

/**
 * Pure JVM in-memory [PluginSecretVault] for unit tests and ephemeral sessions.
 */
class InMemoryPluginSecretVault : PluginSecretVault {
    private val store = ConcurrentHashMap<String, ConcurrentHashMap<String, String>>()

    override fun getSecret(slug: String, key: String): String? = store[slug]?.get(key)

    override fun putSecret(slug: String, key: String, value: String) {
        store.getOrPut(slug) { ConcurrentHashMap() }[key] = value
    }

    override fun removeSecret(slug: String, key: String) {
        store[slug]?.remove(key)
    }

    override fun listSecretKeys(slug: String): Set<String> = store[slug]?.keys?.toSet().orEmpty()
}

/**
 * Persisted non-secret plugin configuration record stored at `plugins_config/<slug>.json`.
 */
data class StoredPluginConfig(
    val slug: String,
    val enabled: Boolean = true,
    val installed: Boolean = true,
    val platformOverrides: Map<String, Boolean> = emptyMap(),
    val options: Map<String, Any?> = emptyMap(),
    val personalization: PluginPersonalizationOverride? = null,
    val schemaVersion: String = "2.0",
    val legacyMigrated: Boolean = false,
    val privateNetworkApproved: Boolean = false,
    val updatedAtEpochMs: Long = 0L,
)

/**
 * Manages atomic JSON persistence for `plugins_config/<slug>.json`, delegates secret fields
 * to [PluginSecretVault], and supports export/import, reset, and idempotent credential migration.
 */
class PluginConfigStore(
    baseDir: File,
    private val secretVault: PluginSecretVault = InMemoryPluginSecretVault(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    val configDir: File = if (baseDir.name == CONFIG_DIR_NAME) baseDir else File(baseDir, CONFIG_DIR_NAME)

    init {
        configDir.mkdirs()
    }

    fun configFile(slug: String): File {
        val safe = sanitizeSlug(slug)
        return File(configDir, "$safe.json")
    }

    fun load(manifest: PluginManifest): StoredPluginConfig {
        val file = configFile(manifest.slug)
        if (!file.isFile) {
            val defaultEnabled = (manifest.options["enabled"] as? Boolean) ?: manifest.defaultEnabled
            return StoredPluginConfig(
                slug = manifest.slug,
                enabled = defaultEnabled,
                installed = true,
                platformOverrides = emptyMap(),
                options = LinkedHashMap(manifest.options),
                schemaVersion = manifest.schemaVersion,
            )
        }
        return loadRaw(manifest.slug, manifest.schemaVersion, manifest.options)
    }

    fun loadRaw(
        slug: String,
        defaultSchemaVersion: String = "2.0",
        defaultOptions: Map<String, Any?> = emptyMap(),
    ): StoredPluginConfig {
        val file = configFile(slug)
        if (!file.isFile) {
            return StoredPluginConfig(
                slug = slug,
                enabled = defaultOptions["enabled"] as? Boolean ?: true,
                installed = true,
                platformOverrides = emptyMap(),
                options = LinkedHashMap(defaultOptions),
                schemaVersion = defaultSchemaVersion,
            )
        }
        val obj = JSONObject(file.readText(Charsets.UTF_8))
        val optionsMap = LinkedHashMap<String, Any?>(defaultOptions)
        obj.optJSONObject("options")?.let { opts ->
            for (k in opts.keys()) {
                optionsMap[k] = fromJsonValue(opts.opt(k))
            }
        }
        val platformOverrides = buildMap<String, Boolean> {
            obj.optJSONObject("platform_overrides")?.let { overrides ->
                for (k in overrides.keys()) {
                    put(k.trim().lowercase(), overrides.optBoolean(k))
                }
            }
        }
        val personalization = obj.optJSONObject("personalization")?.let {
            PluginPersonalizationOverride.fromJson(it, fallbackSlug = slug)
        }
        return StoredPluginConfig(
            slug = obj.optCleanString("slug") ?: slug,
            enabled = obj.optBoolean("enabled", true),
            installed = obj.optBoolean("installed", true),
            platformOverrides = platformOverrides,
            options = optionsMap,
            personalization = personalization,
            schemaVersion = obj.optCleanString("schema_version") ?: defaultSchemaVersion,
            legacyMigrated = obj.optBoolean("legacy_migrated", false),
            privateNetworkApproved = obj.optBoolean("private_network_approved", false),
            updatedAtEpochMs = obj.optLong("updated_at_epoch_ms", 0L),
        )
    }

    fun save(
        manifest: PluginManifest,
        enabled: Boolean,
        options: Map<String, Any?>,
        personalization: PluginPersonalizationOverride? = load(manifest).personalization,
        legacyMigrated: Boolean = load(manifest).legacyMigrated,
        installed: Boolean = load(manifest).installed,
        platformOverrides: Map<String, Boolean> = load(manifest).platformOverrides,
        privateNetworkApproved: Boolean = load(manifest).privateNetworkApproved,
    ): StoredPluginConfig {
        val secretKeys = manifest.allSecretKeys()
        val nonSecretOptions = LinkedHashMap<String, Any?>()
        for ((k, v) in options) {
            if (k in secretKeys) {
                if (v is String && v.isNotBlank()) secretVault.putSecret(manifest.slug, k, v)
                else if (v == null || (v is String && v.isEmpty())) secretVault.removeSecret(manifest.slug, k)
            } else {
                nonSecretOptions[k] = v
            }
        }
        val stored = StoredPluginConfig(
            slug = manifest.slug,
            enabled = enabled,
            installed = installed,
            platformOverrides = LinkedHashMap(platformOverrides),
            options = nonSecretOptions,
            personalization = personalization,
            schemaVersion = manifest.schemaVersion,
            legacyMigrated = legacyMigrated,
            privateNetworkApproved = privateNetworkApproved,
            updatedAtEpochMs = clockMs(),
        )
        writeAtomic(configFile(manifest.slug), storedToJson(stored, includeSecrets = false, secretKeys = secretKeys))
        return stored
    }

    /**
     * Soft-uninstalls a removable plugin while preserving saved options, secrets, and personalization
     * for instant reinstall. Core-protected plugins are rejected.
     */
    fun softUninstall(manifest: PluginManifest): StoredPluginConfig {
        check(!manifest.isProtected) {
            "Plugin '${manifest.slug}' is core-protected and cannot be soft-uninstalled"
        }
        val current = load(manifest)
        return save(
            manifest = manifest,
            enabled = false,
            options = current.options,
            personalization = current.personalization,
            legacyMigrated = current.legacyMigrated,
            installed = false,
            platformOverrides = current.platformOverrides,
        )
    }

    /**
     * Reinstalls a previously soft-uninstalled plugin and restores its manifest default enabled state,
     * keeping preserved options, secrets, and personalization intact.
     */
    fun reinstall(manifest: PluginManifest): StoredPluginConfig {
        val current = load(manifest)
        return save(
            manifest = manifest,
            enabled = manifest.defaultEnabled,
            options = current.options,
            personalization = current.personalization,
            legacyMigrated = current.legacyMigrated,
            installed = true,
            platformOverrides = current.platformOverrides,
        )
    }

    /**
     * Persists a per-platform enable/disable override without altering the global enabled flag.
     */
    fun setPlatformEnabled(
        manifest: PluginManifest,
        platform: PluginPlatform,
        enabled: Boolean,
    ): StoredPluginConfig {
        val current = load(manifest)
        val updatedOverrides = LinkedHashMap(current.platformOverrides).apply {
            put(platform.wireName, enabled)
        }
        return save(
            manifest = manifest,
            enabled = current.enabled,
            options = current.options,
            personalization = current.personalization,
            legacyMigrated = current.legacyMigrated,
            installed = current.installed,
            platformOverrides = updatedOverrides,
        )
    }

    /**
     * Evaluates whether [manifest] is effectively active (installed, supported on [platform],
     * and enabled globally or via platform override).
     */
    fun isEffectivelyActive(manifest: PluginManifest, platform: PluginPlatform? = null): Boolean {
        val current = load(manifest)
        if (!current.installed) return false
        if (platform != null) {
            if (!manifest.supportsPlatform(platform)) return false
            current.platformOverrides[platform.wireName]?.let { return it }
        }
        return current.enabled
    }

    fun setEnabled(manifest: PluginManifest, enabled: Boolean): StoredPluginConfig {
        val current = load(manifest)
        val mergedOptions = LinkedHashMap(current.options).apply {
            if (manifest.schema.containsKey("enabled") || manifest.options.containsKey("enabled")) {
                put("enabled", enabled)
            }
        }
        return save(
            manifest = manifest,
            enabled = enabled,
            options = mergedOptions,
            personalization = current.personalization,
            legacyMigrated = current.legacyMigrated,
            installed = current.installed,
            platformOverrides = current.platformOverrides,
        )
    }

    fun updateOptions(manifest: PluginManifest, patch: Map<String, Any?>): StoredPluginConfig {
        val current = load(manifest)
        val merged = LinkedHashMap(current.options).apply { putAll(patch) }
        val enabled = (merged["enabled"] as? Boolean) ?: current.enabled
        return save(manifest, enabled = enabled, options = merged, personalization = current.personalization)
    }

    fun savePersonalization(
        manifest: PluginManifest,
        override: PluginPersonalizationOverride?,
    ): StoredPluginConfig {
        val current = load(manifest)
        return save(manifest, enabled = current.enabled, options = current.options, personalization = override)
    }

    fun getResolvedOptions(manifest: PluginManifest): Map<String, Any?> {
        val current = load(manifest)
        val resolved = LinkedHashMap<String, Any?>(manifest.options)
        resolved.putAll(current.options)
        for (secretKey in manifest.allSecretKeys()) {
            secretVault.getSecret(manifest.slug, secretKey)?.let { resolved[secretKey] = it }
        }
        return resolved
    }

    fun getSecret(slug: String, key: String): String? = secretVault.getSecret(slug, key)
    fun putSecret(slug: String, key: String, value: String) = secretVault.putSecret(slug, key, value)
    fun removeSecret(slug: String, key: String) = secretVault.removeSecret(slug, key)

    fun exportConfigJson(
        slug: String,
        manifest: PluginManifest? = null,
        includeSecrets: Boolean = false,
        indent: Int = 2,
    ): String {
        val current = if (manifest != null) load(manifest) else loadRaw(slug)
        val secretKeys = manifest?.allSecretKeys() ?: secretVault.listSecretKeys(slug)
        return storedToJson(current, includeSecrets = includeSecrets, secretKeys = secretKeys).toString(indent)
    }

    fun importConfigJson(manifest: PluginManifest, rawJson: String): StoredPluginConfig {
        val obj = JSONObject(rawJson)
        val current = load(manifest)
        val secretKeys = manifest.allSecretKeys()
        val importedOptions = LinkedHashMap(current.options)
        obj.optJSONObject("options")?.let { opts ->
            for (k in opts.keys()) {
                val value = fromJsonValue(opts.opt(k))
                if (k !in secretKeys) importedOptions[k] = value
            }
        }
        obj.optJSONObject("secrets")?.let { secs ->
            for (k in secs.keys()) {
                val value = secs.optCleanString(k)
                if (value != null && (k in secretKeys || secretKeys.isEmpty())) {
                    secretVault.putSecret(manifest.slug, k, value)
                }
            }
        }
        val enabled = if (obj.has("enabled")) obj.optBoolean("enabled", current.enabled) else current.enabled
        val installed = if (obj.has("installed")) obj.optBoolean("installed", current.installed) else current.installed
        val platformOverrides = LinkedHashMap(current.platformOverrides)
        obj.optJSONObject("platform_overrides")?.let { overrides ->
            for (k in overrides.keys()) {
                platformOverrides[k.trim().lowercase()] = overrides.optBoolean(k)
            }
        }
        val personalization = obj.optJSONObject("personalization")?.let {
            PluginPersonalizationOverride.fromJson(it, fallbackSlug = manifest.slug)
        } ?: current.personalization
        return save(
            manifest = manifest,
            enabled = enabled,
            options = importedOptions,
            personalization = personalization,
            legacyMigrated = current.legacyMigrated,
            installed = installed,
            platformOverrides = platformOverrides,
        )
    }

    fun resetToDefaults(manifest: PluginManifest, clearSecrets: Boolean = false): StoredPluginConfig {
        if (clearSecrets) {
            manifest.allSecretKeys().forEach { secretVault.removeSecret(manifest.slug, it) }
        }
        val defaultEnabled = (manifest.options["enabled"] as? Boolean) ?: manifest.defaultEnabled
        return save(
            manifest = manifest,
            enabled = defaultEnabled,
            options = LinkedHashMap(manifest.options),
            personalization = null,
            legacyMigrated = load(manifest).legacyMigrated,
            installed = true,
            platformOverrides = emptyMap(),
        )
    }

    /**
     * Idempotent one-time migration from legacy preference/credential stores.
     * Returns true when migration ran, false if already completed previously.
     */
    fun migrateLegacyCredentials(
        manifest: PluginManifest,
        legacyOptions: Map<String, Any?>,
        legacySecrets: Map<String, String>,
    ): Boolean {
        val current = load(manifest)
        if (current.legacyMigrated) return false
        val mergedOptions = LinkedHashMap(manifest.options).apply {
            putAll(current.options)
            putAll(legacyOptions.filterKeys { it !in manifest.allSecretKeys() })
        }
        for ((k, v) in legacySecrets) {
            if (v.isNotBlank() && secretVault.getSecret(manifest.slug, k).isNullOrBlank()) {
                secretVault.putSecret(manifest.slug, k, v)
            }
        }
        val enabled = (mergedOptions["enabled"] as? Boolean) ?: current.enabled
        save(
            manifest = manifest,
            enabled = enabled,
            options = mergedOptions,
            personalization = current.personalization,
            legacyMigrated = true,
        )
        return true
    }

    fun isPrivateNetworkApproved(manifest: PluginManifest): Boolean =
        manifest.builtin || load(manifest).privateNetworkApproved

    fun setPrivateNetworkApproved(manifest: PluginManifest, approved: Boolean): StoredPluginConfig {
        val current = load(manifest)
        return save(manifest, current.enabled, current.options, privateNetworkApproved = approved)
    }

    private fun storedToJson(
        stored: StoredPluginConfig,
        includeSecrets: Boolean,
        secretKeys: Set<String>,
    ): JSONObject = JSONObject().apply {
        put("slug", stored.slug)
        put("schema_version", stored.schemaVersion)
        put("enabled", stored.enabled)
        put("installed", stored.installed)
        put("platform_overrides", JSONObject().apply {
            stored.platformOverrides.forEach { (k, v) -> put(k, v) }
        })
        put("legacy_migrated", stored.legacyMigrated)
        put("private_network_approved", stored.privateNetworkApproved)
        put("updated_at_epoch_ms", stored.updatedAtEpochMs)
        put(
            "options",
            JSONObject().apply {
                stored.options.forEach { (k, v) ->
                    if (k !in secretKeys) put(k, toJsonValue(v))
                }
            },
        )
        if (includeSecrets && secretKeys.isNotEmpty()) {
            val secObj = JSONObject()
            for (k in secretKeys) {
                secretVault.getSecret(stored.slug, k)?.let { secObj.put(k, it) }
            }
            put("secrets", secObj)
        }
        stored.personalization?.let { put("personalization", it.toJson()) }
    }

    private fun writeAtomic(target: File, json: JSONObject) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, ".${target.name}.tmp")
        tmp.writeText(json.toString(2), Charsets.UTF_8)
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun toJsonValue(value: Any?): Any = when (value) {
        null -> JSONObject.NULL
        is List<*> -> JSONArray(value.map(::toJsonValue))
        is Map<*, *> -> JSONObject().apply { value.forEach { (k, v) -> put(k.toString(), toJsonValue(v)) } }
        else -> value
    }

    private fun fromJsonValue(value: Any?): Any? = when (value) {
        null, JSONObject.NULL -> null
        is JSONArray -> buildList { for (i in 0 until value.length()) add(fromJsonValue(value.opt(i))) }
        is JSONObject -> buildMap<String, Any?> { for (k in value.keys()) put(k, fromJsonValue(value.opt(k))) }
        else -> value
    }

    private fun sanitizeSlug(slug: String): String {
        val cleaned = slug.trim().lowercase().replace(Regex("""[^a-z0-9_-]"""), "_")
        require(cleaned.isNotEmpty()) { "Plugin slug must not be empty" }
        return cleaned
    }

    companion object {
        const val CONFIG_DIR_NAME = "plugins_config"
    }
}
