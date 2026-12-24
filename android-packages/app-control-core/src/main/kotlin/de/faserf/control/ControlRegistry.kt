// SPDX-License-Identifier: MIT
package de.faserf.control

import org.json.JSONArray
import org.json.JSONObject

/** Declarative metadata for a navigable application route. */
data class RouteSpec(
    val id: String,
    val label: String = id,
    val subRoutes: List<String> = emptyList(),
    val description: String = "",
    val platform: String = "common",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("label", label)
        .put("subRoutes", JSONArray(subRoutes))
        .put("description", description)
        .put("platform", platform)
}

/** Declarative metadata for a controllable application setting. */
data class SettingSpec(
    val key: String,
    val type: String = "string",
    val defaultValue: Any? = null,
    val description: String = "",
    val options: List<String> = emptyList(),
    val readOnly: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("key", key)
        .put("type", type)
        .put("defaultValue", toJsonValue(defaultValue))
        .put("description", description)
        .put("options", JSONArray(options))
        .put("readOnly", readOnly)
}

/** Declarative metadata for an invocable application action. */
data class ActionSpec(
    val id: String,
    val description: String = "",
    val argsSchema: Map<String, String> = emptyMap(),
    val platform: String = "common",
) {
    fun toJson(): JSONObject {
        val schemaObj = JSONObject()
        for ((k, v) in argsSchema) {
            schemaObj.put(k, v)
        }
        return JSONObject()
            .put("id", id)
            .put("description", description)
            .put("argsSchema", schemaObj)
            .put("platform", platform)
    }
}

/**
 * Thread-safe registry of routes, settings, and actions exposed by an app target.
 * Produces the canonical JSON manifest consumed by `faserf-ctl coverage`.
 */
class ControlRegistry(
    val appName: String = "",
    val appVersion: String = "",
    val platform: String = "common",
    val protocolVersion: String = "1.0",
) {
    private val routeMap = LinkedHashMap<String, RouteSpec>()
    private val settingMap = LinkedHashMap<String, SettingSpec>()
    private val actionMap = LinkedHashMap<String, ActionSpec>()

    @Synchronized
    fun registerRoute(spec: RouteSpec): ControlRegistry {
        routeMap[spec.id] = spec
        return this
    }

    @Synchronized
    fun registerRoutes(specs: Collection<RouteSpec>): ControlRegistry {
        for (spec in specs) {
            routeMap[spec.id] = spec
        }
        return this
    }

    @Synchronized
    fun registerSetting(spec: SettingSpec): ControlRegistry {
        settingMap[spec.key] = spec
        return this
    }

    @Synchronized
    fun registerSettings(specs: Collection<SettingSpec>): ControlRegistry {
        for (spec in specs) {
            settingMap[spec.key] = spec
        }
        return this
    }

    @Synchronized
    fun registerAction(spec: ActionSpec): ControlRegistry {
        actionMap[spec.id] = spec
        return this
    }

    @Synchronized
    fun registerActions(specs: Collection<ActionSpec>): ControlRegistry {
        for (spec in specs) {
            actionMap[spec.id] = spec
        }
        return this
    }

    @Synchronized
    fun routes(): List<RouteSpec> = routeMap.values.toList()

    @Synchronized
    fun settings(): List<SettingSpec> = settingMap.values.toList()

    @Synchronized
    fun actions(): List<ActionSpec> = actionMap.values.toList()

    @Synchronized
    fun hasRoute(id: String): Boolean = routeMap.containsKey(id)

    @Synchronized
    fun hasSetting(key: String): Boolean = settingMap.containsKey(key)

    @Synchronized
    fun hasAction(id: String): Boolean = actionMap.containsKey(id)

    fun routesJson(): JSONArray = JSONArray().apply {
        for (route in routes()) put(route.toJson())
    }

    fun settingsJson(): JSONArray = JSONArray().apply {
        for (setting in settings()) put(setting.toJson())
    }

    fun actionsJson(): JSONArray = JSONArray().apply {
        for (action in actions()) put(action.toJson())
    }

    fun manifestJson(): JSONObject = JSONObject()
        .put("protocolVersion", protocolVersion)
        .put("appName", appName)
        .put("appVersion", appVersion)
        .put("platform", platform)
        .put("routes", routesJson())
        .put("settings", settingsJson())
        .put("actions", actionsJson())
}
