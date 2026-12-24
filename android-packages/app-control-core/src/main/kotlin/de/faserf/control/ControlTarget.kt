// SPDX-License-Identifier: MIT
package de.faserf.control

import org.json.JSONObject

/**
 * Platform-agnostic application target implemented by Desktop, Android, or test harnesses.
 * All operations are invoked synchronously by [ControlDispatcher].
 */
interface ControlTarget {
    val registry: ControlRegistry

    /** Returns app & protocol version metadata. */
    fun versionInfo(): JSONObject = JSONObject()
        .put("appName", registry.appName)
        .put("appVersion", registry.appVersion)
        .put("platform", registry.platform)
        .put("protocolVersion", registry.protocolVersion)

    /** Navigates to [route] and optional [sub]-route / tab. */
    fun navigate(route: String, sub: String? = null): JSONObject

    /** Navigates back one step in the app's navigation stack. */
    fun back(): JSONObject

    /** Reads the current value of setting [key]. */
    fun getSetting(key: String): Any?

    /** Updates setting [key] to [value] and returns the stored value. */
    fun setSetting(key: String, value: Any?): Any?

    /** Resets a single setting [key], or all settings when [key] is null. */
    fun resetSetting(key: String? = null): JSONObject

    /** Invokes registered action [id] with [args]. */
    fun invokeAction(id: String, args: JSONObject): JSONObject

    /** Returns a JSON snapshot of application state for [scope]. */
    fun state(scope: String): JSONObject

    /** Captures a visual or structural snapshot, optionally writing to [path]. */
    fun snapshot(path: String?): JSONObject

    /** Returns recent log entries filtered by [tail] count and optional [level]. */
    fun logs(tail: Int, level: String?): JSONObject
}
