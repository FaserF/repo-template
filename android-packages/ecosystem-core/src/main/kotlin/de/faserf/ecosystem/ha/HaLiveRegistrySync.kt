// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.ha

import org.json.JSONArray
import org.json.JSONObject

/** Cached Home Assistant entity registry entry metadata (`hidden_by`, `disabled_by`, `area_id`). */
internal data class HaEntityRegistryMeta(
    val hiddenBy: String = "",
    val disabledBy: String = "",
    val areaId: String = "",
)

/** Parses Home Assistant WebSocket area & entity registry payloads for [HaLiveStateRepository]. */
internal object HaLiveRegistrySync {
    fun parseAreasArray(arr: JSONArray): Map<String, String> {
        val out = HashMap<String, String>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("area_id")
            val name = obj.optString("name")
            if (id.isNotBlank() && name.isNotBlank()) out[id] = name
        }
        return out
    }

    fun parseEntityRegistryArray(arr: JSONArray): Map<String, HaEntityRegistryMeta> {
        val out = HashMap<String, HaEntityRegistryMeta>(arr.length() / 2)
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val meta = parseRegistryEntry(obj) ?: continue
            out[obj.optString("entity_id")] = meta
        }
        return out
    }

    fun parseRegistryEntry(obj: JSONObject): HaEntityRegistryMeta? {
        val eid = obj.optString("entity_id")
        if (eid.isBlank() || eid.substringBefore('.') !in HaLiveServiceActions.SUPPORTED_DOMAINS) return null
        val hiddenBy = if (obj.isNull("hidden_by")) "" else obj.optString("hidden_by")
        val disabledBy = if (obj.isNull("disabled_by")) "" else obj.optString("disabled_by")
        val areaId = if (obj.isNull("area_id")) "" else obj.optString("area_id")
        return HaEntityRegistryMeta(hiddenBy = hiddenBy, disabledBy = disabledBy, areaId = areaId)
    }

    fun shouldExclude(
        entity: HaLiveEntity,
        excludedPatterns: Set<String>,
        includeHidden: Boolean,
    ): Boolean {
        if (entity.restored || entity.disabledBy.isNotBlank()) return true
        if (includeHidden) return false
        if (entity.hiddenBy.equals("user", ignoreCase = true)) return true
        return HaLiveServiceActions.matchesExclusionPattern(entity.entityId, excludedPatterns)
    }
}
