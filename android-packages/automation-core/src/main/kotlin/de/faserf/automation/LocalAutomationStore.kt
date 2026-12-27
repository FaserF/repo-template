// SPDX-License-Identifier: MIT
package de.faserf.automation

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Disk-persisted store for local device automation rules, preset enablement, home SSID,
 * and execution history shared across Android and Desktop hosts.
 */
class LocalAutomationStore(
    private val backingFile: File? = null,
    private val maxHistory: Int = 60,
) {
    private val lock = Any()
    private val rules = mutableListOf<AutomationRule>()
    private val presetStates = LinkedHashMap<String, Boolean>()
    private val history = ArrayDeque<String>()
    @Volatile var homeSsid: String = ""
        private set

    init {
        load()
    }

    fun getRules(): List<AutomationRule> = synchronized(lock) { rules.toList() }

    fun saveRule(rule: AutomationRule) {
        synchronized(lock) {
            rules.removeAll { it.id == rule.id }
            rules.add(0, rule)
            persistLocked()
        }
    }

    fun deleteRule(ruleId: String) {
        synchronized(lock) {
            rules.removeAll { it.id == ruleId }
            persistLocked()
        }
    }

    fun getPresetStates(): Map<String, Boolean> = synchronized(lock) { LinkedHashMap(presetStates) }

    fun setPresetEnabled(presetId: String, enabled: Boolean) {
        synchronized(lock) {
            presetStates[presetId] = enabled
            persistLocked()
        }
    }

    fun updateHomeSsid(ssid: String) {
        synchronized(lock) {
            homeSsid = ssid.trim()
            persistLocked()
        }
    }

    fun getHistory(): List<String> = synchronized(lock) { history.toList() }

    fun recordHistory(entry: String) {
        synchronized(lock) {
            history.addFirst(entry)
            while (history.size > maxHistory) history.removeLast()
            persistLocked()
        }
    }

    private fun load() {
        val file = backingFile ?: return
        if (!file.isFile) return
        runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            homeSsid = root.optString("home_ssid", "")
            root.optJSONObject("presets")?.let { p ->
                for (k in p.keys()) presetStates[k] = p.optBoolean(k, true)
            }
            root.optJSONArray("history")?.let { h ->
                for (i in 0 until h.length()) history.addLast(h.optString(i))
            }
            root.optJSONArray("rules")?.let { r ->
                val rawJson = r.toString()
                val decoded = runCatching { AutomationRuleCodec.decodeRules(rawJson) }.getOrDefault(emptyList())
                if (decoded.isNotEmpty()) {
                    rules.addAll(decoded)
                } else {
                    for (i in 0 until r.length()) {
                        val raw = r.optString(i)
                        if (raw.isNotBlank()) {
                            runCatching { AutomationRuleCodec.decodeRules("[$raw]") }.getOrNull()?.let(rules::addAll)
                        }
                    }
                }
            }
        }
    }

    private fun persistLocked() {
        val file = backingFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("home_ssid", homeSsid)
                put("presets", JSONObject().apply { presetStates.forEach { (k, v) -> put(k, v) } })
                put("history", JSONArray(history.toList()))
                put("rules", JSONArray(AutomationRuleCodec.encodeRules(rules.toList())))
            }
            val tmp = File(file.parentFile, ".${file.name}.tmp")
            tmp.writeText(root.toString(2), Charsets.UTF_8)
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }
}
