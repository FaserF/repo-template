// SPDX-License-Identifier: MIT
package de.faserf.integration.haapps

import de.faserf.integration.companion.CompanionCategory
import org.json.JSONArray
import org.json.JSONObject

/**
 * Built-in blueprints for the 7 core HA Ingress / Integration / PWA apps, plus JSON
 * serialization and merge logic for server-discovered and user-defined blueprints.
 * Zero hardcoded private domains or personal URLs.
 */
object HaAppBlueprintCatalog {
    val builtIn: List<HaAppBlueprint> = listOf(
        HaAppBlueprint(
            id = "finance_hub",
            title = "Finance Hub",
            subtitle = "Balances, monthly spend & accounts",
            category = CompanionCategory.PRODUCTIVITY,
            source = HaAppSource.HA_PANEL,
            iconKey = "tag",
            haPanelPath = "finance-hub",
            entityMapping = HaEntityMapping(entityPrefix = "finance_hub", maxKpis = 6),
        ),
        HaAppBlueprint(
            id = "antigravity",
            title = "Antigravity",
            subtitle = "Agents, fleet quota & Ingress panel",
            category = CompanionCategory.AI_AGENT,
            source = HaAppSource.HA_INGRESS,
            iconKey = "bolt",
            haPanelPath = "antigravity",
            ingressSlug = "antigravity",
            entityMapping = HaEntityMapping(entityPrefix = "antigravity", maxKpis = 6),
        ),
        HaAppBlueprint(
            id = "drillisch",
            title = "Drillisch",
            subtitle = "Mobile data, billing cycle & tariff",
            category = CompanionCategory.NETWORK,
            source = HaAppSource.HA_NATIVE_ONLY,
            iconKey = "dns",
            entityMapping = HaEntityMapping(entityPrefix = "drillisch", maxKpis = 6),
        ),
        HaAppBlueprint(
            id = "wikijs_pwa",
            title = "Wiki.js",
            subtitle = "Knowledge base PWA & optional HA metrics",
            category = CompanionCategory.PRODUCTIVITY,
            source = HaAppSource.PWA_WITH_HA_SENSORS,
            iconKey = "news",
            entityMapping = HaEntityMapping(entityPrefix = "wikijs", maxKpis = 4),
            pwaKeywords = listOf("wikijs", "wiki.js", "wiki"),
        ),
        HaAppBlueprint(
            id = "paperless_pwa",
            title = "Paperless",
            subtitle = "Documents inbox PWA & HA counters",
            category = CompanionCategory.PRODUCTIVITY,
            source = HaAppSource.PWA_WITH_HA_SENSORS,
            iconKey = "folder",
            entityMapping = HaEntityMapping(entityPrefix = "paperless", maxKpis = 6),
            pwaKeywords = listOf("paperless", "paperless-ngx"),
        ),
        HaAppBlueprint(
            id = "komodo_pwa",
            title = "Komodo",
            subtitle = "Stacks, servers & alerts PWA",
            category = CompanionCategory.SECURITY,
            source = HaAppSource.PWA_WITH_HA_SENSORS,
            iconKey = "shield",
            entityMapping = HaEntityMapping(entityPrefix = "komodo", maxKpis = 6),
            pwaKeywords = listOf("komodo"),
        ),
        HaAppBlueprint(
            id = "omniroute_pwa",
            title = "OmniRoute",
            subtitle = "LLM routes, quota & latency PWA",
            category = CompanionCategory.AI_AGENT,
            source = HaAppSource.PWA_WITH_HA_SENSORS,
            iconKey = "ai",
            entityMapping = HaEntityMapping(entityPrefix = "omniroute", maxKpis = 6),
            pwaKeywords = listOf("omniroute", "omni-route"),
        ),
    )

    fun findBuiltIn(id: String): HaAppBlueprint? = builtIn.firstOrNull { it.id == id }

    fun mergeBlueprints(
        builtInList: List<HaAppBlueprint> = builtIn,
        discovered: List<HaAppBlueprint> = emptyList(),
        userDefined: List<HaAppBlueprint> = emptyList(),
        disabledIds: Set<String> = emptySet(),
    ): List<HaAppBlueprint> {
        val map = LinkedHashMap<String, HaAppBlueprint>()
        builtInList.forEach { map[it.id] = it }
        discovered.forEach { d ->
            val existing = map[d.id]
            map[d.id] = if (existing == null) {
                d
            } else {
                existing.copy(
                    haPanelPath = d.haPanelPath ?: existing.haPanelPath,
                    ingressSlug = d.ingressSlug ?: existing.ingressSlug,
                    serviceActions = d.serviceActions.ifEmpty { existing.serviceActions },
                    entityMapping = if (d.entityMapping.entityPrefix.isNotBlank() && existing.entityMapping.entityPrefix.isBlank()) d.entityMapping else existing.entityMapping,
                )
            }
        }
        userDefined.forEach { map[it.id] = it.copy(isUserDefined = true) }
        return map.values.filterNot { it.id in disabledIds }
    }

    fun parseDiscoveredAppsJson(rawJson: String): List<HaAppBlueprint> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONObject(rawJson).optJSONArray("apps") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    if (id.isEmpty()) continue
                    val controls = obj.optJSONArray("controls")?.let { cArr ->
                        buildList {
                            for (j in 0 until cArr.length()) {
                                val c = cArr.optJSONObject(j) ?: continue
                                add(
                                    HaAppServiceAction(
                                        id = c.optString("id"),
                                        label = c.optString("label"),
                                        domain = c.optString("domain"),
                                        service = c.optString("service"),
                                        entityId = c.optString("entity_id"),
                                        iconKey = c.optString("icon_key", "bolt"),
                                    ),
                                )
                            }
                        }
                    }.orEmpty()
                    add(
                        HaAppBlueprint(
                            id = id,
                            title = obj.optString("title", id).ifBlank { id },
                            subtitle = obj.optString("subtitle", ""),
                            category = parseCategory(obj.optString("category")),
                            source = HaAppSource.fromWire(obj.optString("source")),
                            iconKey = obj.optString("icon_key", "apps"),
                            haPanelPath = obj.optString("ha_panel_path").takeIf { it.isNotBlank() && it != "null" },
                            ingressSlug = obj.optString("ingress_slug").takeIf { it.isNotBlank() && it != "null" },
                            entityMapping = HaEntityMapping(entityPrefix = obj.optString("entity_prefix")),
                            serviceActions = controls,
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun toJsonArray(list: List<HaAppBlueprint>): String {
        val arr = JSONArray()
        list.forEach { bp ->
            arr.put(
                JSONObject().apply {
                    put("id", bp.id)
                    put("title", bp.title)
                    put("subtitle", bp.subtitle)
                    put("category", bp.category.name)
                    put("source", bp.source.wireName)
                    put("icon_key", bp.iconKey)
                    bp.haPanelPath?.let { put("ha_panel_path", it) }
                    bp.ingressSlug?.let { put("ingress_slug", it) }
                    put("entity_prefix", bp.entityMapping.entityPrefix)
                    put("pwa_keywords", JSONArray(bp.pwaKeywords))
                    put("user_defined", bp.isUserDefined)
                },
            )
        }
        return arr.toString()
    }

    fun fromJsonArray(rawJson: String): List<HaAppBlueprint> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(rawJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    if (id.isEmpty()) continue
                    val keywords = obj.optJSONArray("pwa_keywords")?.let { kArr ->
                        (0 until kArr.length()).mapNotNull { idx -> kArr.optString(idx).takeIf { it.isNotBlank() } }
                    }.orEmpty()
                    add(
                        HaAppBlueprint(
                            id = id,
                            title = obj.optString("title", id),
                            subtitle = obj.optString("subtitle", ""),
                            category = parseCategory(obj.optString("category")),
                            source = HaAppSource.fromWire(obj.optString("source")),
                            iconKey = obj.optString("icon_key", "apps"),
                            haPanelPath = obj.optString("ha_panel_path").takeIf { it.isNotBlank() && it != "null" },
                            ingressSlug = obj.optString("ingress_slug").takeIf { it.isNotBlank() && it != "null" },
                            entityMapping = HaEntityMapping(entityPrefix = obj.optString("entity_prefix")),
                            pwaKeywords = keywords,
                            isUserDefined = obj.optBoolean("user_defined", true),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parseCategory(raw: String?): CompanionCategory =
        CompanionCategory.entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
            ?: CompanionCategory.PRODUCTIVITY
}
