package de.faserf.ecosystem.mqtt

import org.json.JSONArray
import org.json.JSONObject

/**
 * Shared HA MQTT Auto-Discovery builders, loopback ADB command specs,
 * and SemVer release asset selection helpers.
 */
object HaMqttDiscoveryBuilder {
    fun buildSensorConfig(
        discoveryPrefix: String,
        topicPrefix: String,
        deviceId: String,
        deviceName: String,
        objectId: String,
        name: String,
        icon: String = "mdi:television",
    ): Pair<String, JSONObject> {
        val uniqueId = "${deviceId}_$objectId"
        val topic = "$discoveryPrefix/sensor/$deviceId/$objectId/config"
        val payload = JSONObject()
            .put("name", name)
            .put("unique_id", uniqueId)
            .put("state_topic", "$topicPrefix/$deviceId/$objectId/state")
            .put("icon", icon)
            .put(
                "device",
                JSONObject()
                    .put("identifiers", JSONArray().put(deviceId))
                    .put("name", deviceName)
                    .put("manufacturer", "FaserF"),
            )
        return topic to payload
    }

    fun buildSwitchConfig(
        discoveryPrefix: String,
        topicPrefix: String,
        deviceId: String,
        deviceName: String,
        objectId: String,
        name: String,
        icon: String = "mdi:toggle-switch",
    ): Pair<String, JSONObject> {
        val (baseTopic, payload) = buildSensorConfig(
            discoveryPrefix, topicPrefix, deviceId, deviceName, objectId, name, icon,
        )
        val switchTopic = baseTopic.replace("/sensor/", "/switch/")
        payload.put("command_topic", "$topicPrefix/$deviceId/$objectId/set")
        return switchTopic to payload
    }
}

object MultiTargetUpdateSpec {
    fun parseSemVer(raw: String): List<Int> =
        raw.trim().removePrefix("v").split("-", "+")[0]
            .split(".")
            .map { it.toIntOrNull() ?: 0 }
            .let { parts -> listOf(parts.getOrElse(0) { 0 }, parts.getOrElse(1) { 0 }, parts.getOrElse(2) { 0 }) }

    fun isNewer(candidateVersion: String, currentVersion: String): Boolean {
        val c = parseSemVer(candidateVersion)
        val cur = parseSemVer(currentVersion)
        for (i in 0..2) {
            if (c[i] != cur[i]) return c[i] > cur[i]
        }
        return false
    }

    fun pickApkAsset(assetNames: List<String>, flavor: String = "standard"): String? {
        val apks = assetNames.filter { it.endsWith(".apk", ignoreCase = true) }
        return apks.firstOrNull { it.contains(flavor, ignoreCase = true) }
            ?: apks.firstOrNull { !it.contains("fullfleet", ignoreCase = true) }
            ?: apks.firstOrNull()
    }
}
