// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.json.JSONArray
import org.json.JSONObject

/**
 * Schema-aware, typed reader over plugin runtime options (`options` + resolved `secrets`).
 *
 * Enforces `config.yaml` schema defaults, numeric bounds (`min`/`max`), choice allowlists,
 * and safe coercion across Android, Desktop, and Rhino JS hook contexts.
 */
class PluginOptionsReader(
    private val manifest: PluginManifest? = null,
    options: Map<String, Any?> = emptyMap(),
    private val secrets: Map<String, String?> = emptyMap(),
) {
    private val rawOptions: Map<String, Any?> = buildMap {
        manifest?.options?.let(::putAll)
        putAll(options)
    }

    /** Returns the resolved raw value for [key], checking runtime options then schema defaults. */
    fun raw(key: String): Any? =
        rawOptions[key] ?: manifest?.schema?.get(key)?.defaultValue

    /** Reads a boolean option with safe coercion from Boolean/Number/String. */
    fun bool(key: String, default: Boolean = false): Boolean = when (val v = raw(key)) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        is String -> when (v.trim().lowercase()) {
            "true", "1", "yes", "on" -> true
            "false", "0", "no", "off" -> false
            else -> default
        }
        else -> default
    }

    /** Reads a trimmed string option, returning [default] when absent or blank. */
    fun string(key: String, default: String = ""): String =
        raw(key)?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: default

    /** Reads a trimmed string option or null when absent/blank. */
    fun stringOrNull(key: String): String? =
        raw(key)?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    /** Reads a URL option, accepting only http/https schemes and stripping trailing slashes. */
    fun url(key: String, default: String = ""): String =
        urlOrNull(key) ?: default

    /** Reads a URL option or null when absent, blank, or non-http(s). */
    fun urlOrNull(key: String): String? {
        val cleaned = stringOrNull(key)?.trimEnd('/') ?: return null
        return cleaned.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }
    }

    /** Reads an integer option, honoring schema `min`/`max` bounds unless overridden. */
    fun int(
        key: String,
        default: Int = 0,
        min: Int? = null,
        max: Int? = null,
    ): Int {
        val parsed = when (val v = raw(key)) {
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull() ?: v.trim().toDoubleOrNull()?.toInt()
            else -> null
        } ?: default
        val spec = manifest?.schema?.get(key)
        val lo = min ?: spec?.min?.toInt()
        val hi = max ?: spec?.max?.toInt()
        return clampInt(parsed, lo, hi)
    }

    /** Reads a floating-point option, honoring schema `min`/`max` bounds unless overridden. */
    fun float(
        key: String,
        default: Double = 0.0,
        min: Double? = null,
        max: Double? = null,
    ): Double {
        val parsed = when (val v = raw(key)) {
            is Number -> v.toDouble()
            is String -> v.trim().toDoubleOrNull()
            else -> null
        } ?: default
        val spec = manifest?.schema?.get(key)
        val lo = min ?: spec?.min
        val hi = max ?: spec?.max
        var result = parsed
        if (lo != null && result < lo) result = lo
        if (hi != null && result > hi) result = hi
        return result
    }

    /** Reads a choice option constrained by [allowed] or the manifest schema's `choices`. */
    fun choice(
        key: String,
        default: String,
        allowed: Collection<String>? = null,
    ): String {
        val value = stringOrNull(key) ?: return default
        val valid = allowed?.takeIf { it.isNotEmpty() }
            ?: manifest?.schema?.get(key)?.choices?.takeIf { it.isNotEmpty() }
            ?: return value
        return valid.firstOrNull { it.equals(value, ignoreCase = true) } ?: default
    }

    /** Reads a comma- or list-encoded string list option. */
    fun stringList(key: String, default: List<String> = emptyList()): List<String> =
        when (val v = raw(key)) {
            is List<*> -> v.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
            is String -> v.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            else -> default
        }

    /** Reads a secret from the resolved secret map, returning null when absent or blank. */
    fun secretOrNull(key: String): String? =
        secrets[key]?.trim()?.takeIf { it.isNotEmpty() }

    /** Reads a secret with a fallback default. */
    fun secret(key: String, default: String = ""): String =
        secretOrNull(key) ?: default

    /** Returns a normalized, schema-typed JSON snapshot suitable for JS hook `ctx.options`. */
    fun toTypedJson(includeSecrets: Boolean = false): JSONObject = JSONObject().apply {
        val allKeys = buildSet {
            addAll(rawOptions.keys)
            manifest?.schema?.keys?.let(::addAll)
        }
        val secretKeys = manifest?.allSecretKeys().orEmpty()
        for (k in allKeys) {
            if (!includeSecrets && k in secretKeys) continue
            val spec = manifest?.schema?.get(k)
            val typed: Any? = when (spec?.type) {
                PluginOptionType.BOOL -> bool(k)
                PluginOptionType.INT -> int(k)
                PluginOptionType.FLOAT -> float(k)
                PluginOptionType.URL -> urlOrNull(k) ?: string(k)
                PluginOptionType.LIST -> {
                    if (spec.choices.isNotEmpty()) choice(k, spec.defaultValue?.toString().orEmpty(), spec.choices)
                    else raw(k)
                }
                PluginOptionType.PASSWORD -> if (includeSecrets) secretOrNull(k) ?: stringOrNull(k) else null
                PluginOptionType.STR, null -> raw(k)
            }
            when (typed) {
                null -> put(k, JSONObject.NULL)
                is List<*> -> put(k, JSONArray(typed))
                else -> put(k, typed)
            }
        }
    }

    private fun clampInt(value: Int, min: Int?, max: Int?): Int {
        var result = value
        if (min != null && result < min) result = min
        if (max != null && result > max) result = max
        return result
    }

    companion object {
        /** Builds a typed reader from a [PluginConfigStore] and [PluginManifest]. */
        fun fromStore(store: PluginConfigStore, manifest: PluginManifest): PluginOptionsReader {
            val resolved = store.getResolvedOptions(manifest)
            val secretKeys = manifest.allSecretKeys()
            val secretMap = buildMap<String, String?> {
                for (key in secretKeys) {
                    put(key, (resolved[key] as? String) ?: store.getSecret(manifest.slug, key))
                }
            }
            return PluginOptionsReader(
                manifest = manifest,
                options = resolved,
                secrets = secretMap,
            )
        }

        /** Builds a typed reader from raw maps without requiring a manifest. */
        fun fromMap(
            options: Map<String, Any?>,
            secrets: Map<String, String?> = emptyMap(),
            manifest: PluginManifest? = null,
        ): PluginOptionsReader = PluginOptionsReader(manifest = manifest, options = options, secrets = secrets)
    }
}

/** Convenience extension to obtain a [PluginOptionsReader] directly from [PluginConfigStore]. */
fun PluginConfigStore.optionsReader(manifest: PluginManifest): PluginOptionsReader =
    PluginOptionsReader.fromStore(this, manifest)
