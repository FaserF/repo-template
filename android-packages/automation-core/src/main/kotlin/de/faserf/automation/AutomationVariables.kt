// SPDX-License-Identifier: MIT
package de.faserf.automation

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe Pro Automation variable store supporting built-in dynamic variables
 * (`%BATT`, `%WIFI_SSID`, `%FG_APP`, `%NTITLE`, `%NTEXT`, `%CLIP`, `%TIME`, `%DATE`, `%DAYW`,
 * `%LAST_HTTP_CODE`, `%LAST_HTTP_BODY`), persistent custom variables, template interpolation,
 * regex extraction, and lightweight JSONPath (`$.a.b[0]`) extraction.
 */
class AutomationVariableStore(
    private val store: AutomationKeyValueStore? = null,
) {
    private val vars = ConcurrentHashMap<String, String>()

    init {
        load()
    }

    fun set(name: String, value: String) {
        val key = normalizeName(name)
        if (key.isEmpty()) return
        vars[key] = value
        save()
    }

    fun get(name: String): String = vars[normalizeName(name)].orEmpty()

    fun clear(name: String) {
        vars.remove(normalizeName(name))
        save()
    }

    fun snapshot(): Map<String, String> = vars.toSortedMap()

    fun updateFromEvent(ev: AutomationEvent, timeFormatted: String = "", dateFormatted: String = "", dayOfWeek: String = "") {
        vars["BATT"] = ev.batteryPercent.toString()
        vars["CHARGING"] = if (ev.isCharging) "true" else "false"
        if (ev.wifiSsid.isNotBlank()) vars["WIFI_SSID"] = ev.wifiSsid
        if (ev.networkTransport.isNotBlank()) vars["NET_TYPE"] = ev.networkTransport
        if (ev.foregroundPackage.isNotBlank()) vars["FG_APP"] = ev.foregroundPackage
        if (ev.notificationPackage.isNotBlank()) vars["NPKG"] = ev.notificationPackage
        if (ev.notificationText.isNotBlank()) vars["NTEXT"] = ev.notificationText
        if (ev.bluetoothDevice.isNotBlank()) vars["BT_DEV"] = ev.bluetoothDevice
        ev.screenOn?.let { vars["SCREEN"] = if (it) "on" else "off" }
        if (ev.smsText.isNotBlank()) vars["SMS_BODY"] = ev.smsText
        if (timeFormatted.isNotBlank()) vars["TIME"] = timeFormatted
        if (dateFormatted.isNotBlank()) vars["DATE"] = dateFormatted
        if (dayOfWeek.isNotBlank()) vars["DAYW"] = dayOfWeek
        vars["AT_HOME"] = if (ev.isAtHomeWifi) "true" else "false"
        ev.alarmEvent?.let { vars["ALARM_EVENT"] = it.name }
        if (ev.alarmLabel.isNotBlank()) vars["ALARM_LABEL"] = ev.alarmLabel
        ev.mediaLifecycle?.let { vars["MEDIA_STATE"] = it.name }
        if (ev.mediaSource.isNotBlank()) vars["MEDIA_SOURCE"] = ev.mediaSource
        if (ev.sponsorBlockCategory.isNotBlank()) vars["SPONSORBLOCK_CATEGORY"] = ev.sponsorBlockCategory
        if (ev.castTargetName.isNotBlank()) vars["CAST_TARGET"] = ev.castTargetName
    }

    /** Interpolates `%VAR_NAME` placeholders inside expressions. */
    fun interpolate(template: String, extras: Map<String, String> = emptyMap()): String {
        if (!template.contains('%')) return template
        return VAR_REGEX.replace(template) { match ->
            val key = normalizeName(match.groupValues[1])
            extras[key] ?: vars[key] ?: match.value
        }
    }

    /** Evaluates simple numeric expressions (`+`, `-`, `*`, `/`) when `isMath = true`. */
    fun evalMath(expr: String): String {
        val clean = interpolate(expr).replace(" ", "")
        val opMatch = MATH_REGEX.matchEntire(clean) ?: return clean
        val a = opMatch.groupValues[1].toDoubleOrNull() ?: return clean
        val op = opMatch.groupValues[2]
        val b = opMatch.groupValues[3].toDoubleOrNull() ?: return clean
        val res = when (op) {
            "+" -> a + b
            "-" -> a - b
            "*" -> a * b
            "/" -> if (b == 0.0) return "NaN" else a / b
            else -> return clean
        }
        return if (res == res.toLong().toDouble()) res.toLong().toString() else res.toString()
    }

    fun save() {
        val kv = store ?: return
        val obj = JSONObject()
        vars.forEach { (k, v) -> obj.put(k, v) }
        kv.putString(KEY_VARS, obj.toString())
    }

    fun load() {
        val kv = store ?: return
        val raw = kv.getString(KEY_VARS, "")
        if (raw.isBlank()) return
        runCatching {
            val obj = JSONObject(raw)
            obj.keys().forEach { k -> vars[normalizeName(k)] = obj.optString(k) }
        }
    }

    companion object {
        private const val KEY_VARS = "automation_vars_v1"
        private val VAR_REGEX = Regex("%([A-Za-z_][A-Za-z0-9_]*)")
        private val MATH_REGEX = Regex("^(-?\\d+(?:\\.\\d+)?)([+\\-*/])(-?\\d+(?:\\.\\d+)?)$")

        fun normalizeName(raw: String): String = raw.trim().removePrefix("%").uppercase()

        fun extractRegex(input: String, pattern: String, group: Int = 0): String? = runCatching {
            val m = Regex(pattern).find(input) ?: return null
            m.groupValues.getOrNull(group) ?: m.value
        }.getOrNull()

        fun extractJsonPath(jsonText: String, path: String): String? = runCatching {
            val cleaned = path.trim().removePrefix("$").removePrefix(".")
            if (cleaned.isEmpty()) return null
            var cur: Any? = if (jsonText.trimStart().startsWith("[")) JSONArray(jsonText) else JSONObject(jsonText)
            for (seg in cleaned.split(".")) {
                val arrMatch = Regex("^([^\\[]*)\\[(\\d+)]$").matchEntire(seg)
                if (arrMatch != null) {
                    val key = arrMatch.groupValues[1]
                    val idx = arrMatch.groupValues[2].toInt()
                    if (key.isNotEmpty() && cur is JSONObject) cur = cur.opt(key)
                    cur = (cur as? JSONArray)?.opt(idx)
                } else {
                    cur = (cur as? JSONObject)?.opt(seg)
                }
                if (cur == null || cur == JSONObject.NULL) return null
            }
            cur.toString()
        }.getOrNull()
    }
}
