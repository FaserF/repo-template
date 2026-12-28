// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.ha

import kotlinx.coroutines.CancellationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Cached Home Assistant entity registry entry metadata (`hidden_by`, `disabled_by`, `area_id`). */
data class HaEntityRegistryMeta(
    val hiddenBy: String = "",
    val disabledBy: String = "",
    val areaId: String = "",
    val entityCategory: String = "",
)

/** Parses Home Assistant WebSocket area & entity registry payloads for [HaLiveStateRepository]. */
object HaLiveRegistrySync {
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private const val HIDDEN_TEMPLATE =
        "{{ states | map(attribute='entity_id') | select('is_hidden_entity') | list | tojson }}"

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
        val entityCategory = if (obj.isNull("entity_category")) "" else obj.optString("entity_category")
        return HaEntityRegistryMeta(
            hiddenBy = hiddenBy,
            disabledBy = disabledBy,
            areaId = areaId,
            entityCategory = entityCategory,
        )
    }

    fun shouldExclude(
        entity: HaLiveEntity,
        excludedPatterns: Set<String>,
        includeHidden: Boolean,
    ): Boolean {
        if (entity.restored || entity.disabledBy.isNotBlank()) return true
        val cat = entity.entityCategory.lowercase(Locale.ROOT)
        if (cat == "config" || cat == "diagnostic") return true
        if (includeHidden) return false
        if (entity.hiddenBy.isNotBlank()) return true
        return HaLiveServiceActions.matchesExclusionPattern(entity.entityId, excludedPatterns)
    }

    /** Queries Home Assistant `/api/template` for all hidden entity IDs (user & integration). */
    fun fetchHiddenEntityIds(http: OkHttpClient, baseUrl: String, token: String): Set<String> {
        val url = baseUrl.trimEnd('/')
        if (url.isBlank() || token.isBlank()) return emptySet()
        return try {
            val body = JSONObject().put("template", HIDDEN_TEMPLATE).toString().toRequestBody(JSON_MEDIA)
            val req = Request.Builder()
                .url("$url/api/template")
                .header("Authorization", "Bearer $token")
                .post(body)
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptySet()
                val arr = JSONArray(resp.body?.string().orEmpty().trim())
                buildSet(arr.length()) {
                    for (i in 0 until arr.length()) {
                        arr.optString(i).trim().lowercase(Locale.ROOT).takeIf(String::isNotEmpty)?.let(::add)
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptySet()
        }
    }
}
