// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.json.JSONArray
import org.json.JSONObject

/**
 * Single settings contribution mounted by a plugin into the launcher settings tree.
 */
data class PluginSettingsContribution(
    val id: String,
    val pluginSlug: String,
    val placement: PluginSettingsPlacement,
    val title: String,
    val subtitle: String? = null,
    val iconKey: String = "extension",
    val keywords: List<String> = emptyList(),
    val isCommunityPlugin: Boolean = false,
    val uiNodes: List<PluginUiNode> = emptyList(),
    val customSlotId: String? = null,
)

/**
 * Facet allowing native or sandboxed plugins to contribute declarative settings panels or actions.
 */
interface PluginSettingsProvider {
    fun placement(): PluginSettingsPlacement
    fun buildSettingsContributions(host: LauncherPluginHost): List<PluginSettingsContribution>
    suspend fun onAction(actionId: String, params: Map<String, Any?> = emptyMap()): PluginActionResult =
        PluginActionResult(false, "Unsupported")
}

/**
 * Trust-boundary enforcement preventing community plugins from hijacking core OS settings
 * or colliding with built-in setting IDs/ordering.
 */
object PluginSettingsTrustPolicy {
    val ALLOWED_COMMUNITY_GROUPS: Set<String> = setOf("general", "appearance", "connections", "advanced")
    const val FORBIDDEN_COMMUNITY_GROUP: String = "os_settings"
    const val COMMUNITY_MIN_ORDER: Int = 100

    fun namespaceId(slug: String, entryId: String): String {
        val cleanSlug = slug.trim()
        val cleanId = entryId.trim()
        val prefix = "plugin:$cleanSlug:"
        return if (cleanId.startsWith(prefix)) cleanId else "$prefix$cleanId"
    }

    fun isCommunity(manifest: PluginManifest): Boolean = !manifest.builtin && !manifest.isProtected

    fun enforcePlacement(manifest: PluginManifest, raw: PluginSettingsPlacement): PluginSettingsPlacement {
        val normalizedGroup = raw.targetGroup.trim().lowercase().ifEmpty { "connections" }
        if (!isCommunity(manifest)) {
            return raw.copy(targetGroup = normalizedGroup)
        }
        val safeGroup = if (normalizedGroup == FORBIDDEN_COMMUNITY_GROUP || normalizedGroup !in ALLOWED_COMMUNITY_GROUPS) {
            "connections"
        } else {
            normalizedGroup
        }
        val safeOrder = maxOf(raw.order, COMMUNITY_MIN_ORDER)
        val safeMountMode = if (raw.mountMode == PluginSettingsMountMode.SECTION) {
            PluginSettingsMountMode.SUBPAGE
        } else {
            raw.mountMode
        }
        return raw.copy(
            targetGroup = safeGroup,
            mountMode = safeMountMode,
            order = safeOrder,
        )
    }

    fun enforceContribution(manifest: PluginManifest, c: PluginSettingsContribution): PluginSettingsContribution =
        c.copy(
            id = namespaceId(manifest.slug, c.id),
            pluginSlug = manifest.slug,
            placement = enforcePlacement(manifest, c.placement),
            isCommunityPlugin = isCommunity(manifest),
        )
}

/**
 * Shared serialization and YAML/JSON parsing helpers for declarative plugin settings placements
 * and `settings_ui` node lists.
 */
internal object PluginSettingsCodec {
    fun parsePlacement(raw: Any?): PluginSettingsPlacement? = when (raw) {
        is Map<*, *> -> {
            val map = raw.entries.associate { (k, v) -> k.toString() to v }
            if (map.isEmpty()) null else parsePlacementFromMap(map)
        }
        is JSONObject -> parsePlacementFromJson(raw)
        else -> null
    }

    fun parsePlacementFromMap(map: Map<String, Any?>): PluginSettingsPlacement {
        val keywords = (map["keywords"] as? List<*>)
            ?.mapNotNull { it?.toString()?.trim()?.ifEmpty { null } }
            ?: emptyList()
        val order = when (val o = map["order"]) {
            is Number -> o.toInt()
            is String -> o.trim().toIntOrNull() ?: 100
            else -> 100
        }
        return PluginSettingsPlacement(
            targetGroup = map["target_group"]?.toString()?.trim()?.ifEmpty { null }
                ?: map["targetGroup"]?.toString()?.trim()?.ifEmpty { null }
                ?: "connections",
            mountMode = PluginSettingsMountMode.fromWire(
                map["mount_mode"]?.toString() ?: map["mountMode"]?.toString(),
            ) ?: PluginSettingsMountMode.SUBPAGE,
            order = order,
            title = map["title"]?.toString()?.trim()?.ifEmpty { null },
            subtitle = map["subtitle"]?.toString()?.trim()?.ifEmpty { null },
            iconKey = map["icon_key"]?.toString()?.trim()?.ifEmpty { null }
                ?: map["iconKey"]?.toString()?.trim()?.ifEmpty { null },
            keywords = keywords,
        )
    }

    fun parsePlacementFromJson(obj: JSONObject): PluginSettingsPlacement = PluginSettingsPlacement(
        targetGroup = obj.optCleanString("target_group") ?: obj.optCleanString("targetGroup") ?: "connections",
        mountMode = PluginSettingsMountMode.fromWire(
            obj.optCleanString("mount_mode") ?: obj.optCleanString("mountMode"),
        ) ?: PluginSettingsMountMode.SUBPAGE,
        order = obj.optInt("order", 100),
        title = obj.optCleanString("title"),
        subtitle = obj.optCleanString("subtitle"),
        iconKey = obj.optCleanString("icon_key") ?: obj.optCleanString("iconKey"),
        keywords = obj.optJSONArray("keywords").toStringList(),
    )

    fun placementToJson(p: PluginSettingsPlacement): JSONObject = JSONObject().apply {
        put("target_group", p.targetGroup)
        put("mount_mode", p.mountMode.wireName)
        put("order", p.order)
        put("title", p.title ?: JSONObject.NULL)
        put("subtitle", p.subtitle ?: JSONObject.NULL)
        put("icon_key", p.iconKey ?: JSONObject.NULL)
        put("keywords", JSONArray(p.keywords))
    }

    fun parseSettingsUi(raw: Any?): List<PluginUiNode> {
        val nodesArray = when (raw) {
            is List<*> -> toJsonArray(raw)
            is JSONArray -> raw
            else -> return emptyList()
        }
        val wrapped = JSONObject().put("nodes", nodesArray).toString()
        return PluginUiDslCodec.parse(wrapped).nodes
    }

    fun settingsUiToJson(nodes: List<PluginUiNode>): JSONArray {
        if (nodes.isEmpty()) return JSONArray()
        val encoded = PluginUiDslCodec.toJson(PluginUiDocument(nodes = nodes), indent = 0)
        return JSONObject(encoded).optJSONArray("nodes") ?: JSONArray()
    }

    private fun toJsonArray(list: List<*>): JSONArray = JSONArray().apply {
        for (item in list) {
            put(toJsonValue(item))
        }
    }

    private fun toJsonValue(value: Any?): Any = when (value) {
        null -> JSONObject.NULL
        is Map<*, *> -> JSONObject().apply {
            for ((k, v) in value) {
                if (k != null) put(k.toString(), toJsonValue(v))
            }
        }
        is List<*> -> toJsonArray(value)
        is Boolean, is Int, is Long, is Double, is Float, is String -> value
        else -> value.toString()
    }
}
