package de.faserf.androidcore.discovery

import org.json.JSONArray
import org.json.JSONObject

/**
 * Mutual service discovery announcement matching `shared/ecosystem/mutual-discovery-spec.json`.
 * Never includes credentials/tokens in retained MQTT payloads.
 */
data class ServiceAnnouncement(
    val service: String,
    val instanceId: String,
    val version: String,
    val baseUrl: String,
    val capabilities: List<String>,
    val authModes: List<String>,
    val wsUrl: String = "",
    val bootstrapApi: String = "",
    val backupApi: String = "",
    val mqttPrefix: String = "faserf",
) {
    fun topic(): String = "${mqttPrefix.trim('/').ifEmpty { "faserf" }}/discovery/$service/$instanceId"

    fun toJson(): JSONObject = JSONObject().apply {
        put("service", service)
        put("instance_id", instanceId)
        put("version", version)
        put("base_url", baseUrl.trimEnd('/'))
        put("capabilities", JSONArray(capabilities))
        put("auth_modes", JSONArray(authModes))
        put("mqtt_prefix", mqttPrefix)
        if (wsUrl.isNotBlank()) put("ws_url", wsUrl)
        if (bootstrapApi.isNotBlank()) put("bootstrap_api", bootstrapApi)
        if (backupApi.isNotBlank()) put("backup_api", backupApi)
    }

    companion object {
        const val MDNS_MEDIA_HUB = "_faserf-media._tcp."
        const val MDNS_HERMES = "_faserf-hermes._tcp."
        const val MDNS_LAUNCHER = "_faserf-launcher._tcp."

        fun fromJson(raw: String): ServiceAnnouncement? = runCatching {
            val obj = JSONObject(raw)
            val caps = buildList {
                val arr = obj.optJSONArray("capabilities") ?: JSONArray()
                for (i in 0 until arr.length()) add(arr.optString(i))
            }.filter { it.isNotBlank() }
            val modes = buildList {
                val arr = obj.optJSONArray("auth_modes") ?: JSONArray()
                for (i in 0 until arr.length()) add(arr.optString(i))
            }.filter { it.isNotBlank() }
            val baseUrl = obj.optString("base_url").trim()
            if (baseUrl.isBlank()) return null
            ServiceAnnouncement(
                service = obj.optString("service"),
                instanceId = obj.optString("instance_id"),
                version = obj.optString("version"),
                baseUrl = baseUrl,
                capabilities = caps,
                authModes = modes,
                wsUrl = obj.optString("ws_url"),
                bootstrapApi = obj.optString("bootstrap_api"),
                backupApi = obj.optString("backup_api"),
                mqttPrefix = obj.optString("mqtt_prefix", "faserf"),
            )
        }.getOrNull()
    }
}
