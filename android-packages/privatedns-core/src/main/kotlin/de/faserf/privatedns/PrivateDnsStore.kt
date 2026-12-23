// SPDX-License-Identifier: MIT
package de.faserf.privatedns

import android.content.Context
import android.content.SharedPreferences
import de.faserf.ecosystem.config.EncryptedPrefsFactory
import de.faserf.ecosystem.logging.FaserfLogger
import org.json.JSONArray
import org.json.JSONObject

/** Persistent store for custom DoT providers, QS cycle order, and SSID/VPN auto-switch rules. */
interface PrivateDnsPreferences {
    fun getString(key: String, default: String = ""): String
    fun putString(key: String, value: String)
    fun getBoolean(key: String, default: Boolean = false): Boolean
    fun putBoolean(key: String, value: Boolean)
}

class AndroidPrivateDnsPrefs(private val prefs: SharedPreferences) : PrivateDnsPreferences {
    override fun getString(key: String, default: String): String = prefs.getString(key, default) ?: default
    override fun putString(key: String, value: String) { prefs.edit().putString(key, value).apply() }
    override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)
    override fun putBoolean(key: String, value: Boolean) { prefs.edit().putBoolean(key, value).apply() }

    companion object {
        fun create(context: Context): AndroidPrivateDnsPrefs =
            AndroidPrivateDnsPrefs(EncryptedPrefsFactory.create(context, "faserf_privatedns_prefs"))
    }
}

class InMemoryPrivateDnsPrefs : PrivateDnsPreferences {
    private val map = linkedMapOf<String, Any>()
    override fun getString(key: String, default: String): String = map[key] as? String ?: default
    override fun putString(key: String, value: String) { map[key] = value }
    override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
    override fun putBoolean(key: String, value: Boolean) { map[key] = value }
}

class PrivateDnsStore(private val prefs: PrivateDnsPreferences) {
    fun loadProviders(): List<DnsProviderProfile> {
        val raw = prefs.getString(KEY_PROVIDERS)
        if (raw.isBlank()) return DnsProviderProfile.builtInPresets
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    val hostname = o.optString("hostname").trim()
                    if (id.isEmpty() || hostname.isEmpty()) continue
                    add(
                        DnsProviderProfile(
                            id = id,
                            name = o.optString("name", hostname),
                            hostname = hostname,
                            isBuiltIn = o.optBoolean("built_in", false),
                            includeInCycle = o.optBoolean("cycle", true),
                        ),
                    )
                }
            }.ifEmpty { DnsProviderProfile.builtInPresets }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed to parse DNS providers: ${err.message}", err)
        }.getOrDefault(DnsProviderProfile.builtInPresets)
    }

    fun saveProviders(providers: List<DnsProviderProfile>) {
        val arr = JSONArray()
        providers.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("hostname", p.hostname)
                    .put("built_in", p.isBuiltIn)
                    .put("cycle", p.includeInCycle),
            )
        }
        prefs.putString(KEY_PROVIDERS, arr.toString())
    }

    fun upsertProvider(profile: DnsProviderProfile) {
        val list = loadProviders().toMutableList()
        val idx = list.indexOfFirst { it.id == profile.id }
        if (idx >= 0) list[idx] = profile else list.add(0, profile)
        saveProviders(list)
    }

    fun removeProvider(id: String) {
        saveProviders(loadProviders().filterNot { it.id == id && !it.isBuiltIn })
    }

    fun loadRules(): List<DnsAutoRule> {
        val raw = prefs.getString(KEY_RULES)
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    if (id.isEmpty()) continue
                    add(
                        DnsAutoRule(
                            id = id,
                            label = o.optString("label", id),
                            condition = runCatching { DnsRuleCondition.valueOf(o.optString("condition")) }
                                .getOrDefault(DnsRuleCondition.WIFI_SSID),
                            ssidPattern = o.optString("ssid"),
                            targetMode = PrivateDnsMode.fromSetting(o.optString("mode")),
                            targetHostname = o.optString("hostname"),
                            enabled = o.optBoolean("enabled", true),
                        ),
                    )
                }
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed to parse DNS auto-rules: ${err.message}", err)
        }.getOrDefault(emptyList())
    }

    fun saveRules(rules: List<DnsAutoRule>) {
        val arr = JSONArray()
        rules.forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("label", r.label)
                    .put("condition", r.condition.name)
                    .put("ssid", r.ssidPattern)
                    .put("mode", r.targetMode.settingValue)
                    .put("hostname", r.targetHostname)
                    .put("enabled", r.enabled),
            )
        }
        prefs.putString(KEY_RULES, arr.toString())
    }

    fun isIncludeOffInCycle(): Boolean = prefs.getBoolean(KEY_CYCLE_OFF, true)
    fun setIncludeOffInCycle(value: Boolean) = prefs.putBoolean(KEY_CYCLE_OFF, value)

    fun isIncludeAutoInCycle(): Boolean = prefs.getBoolean(KEY_CYCLE_AUTO, true)
    fun setIncludeAutoInCycle(value: Boolean) = prefs.putBoolean(KEY_CYCLE_AUTO, value)

    companion object {
        private const val TAG = "PrivateDnsStore"
        private const val KEY_PROVIDERS = "providers_json"
        private const val KEY_RULES = "rules_json"
        private const val KEY_CYCLE_OFF = "cycle_include_off"
        private const val KEY_CYCLE_AUTO = "cycle_include_auto"
    }
}
