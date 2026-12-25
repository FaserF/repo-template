// SPDX-License-Identifier: MIT
package de.faserf.automation

import org.json.JSONArray
import org.json.JSONObject

/** Lifecycle transitions emitted by unified media & music playback hosts. */
enum class MediaLifecycleKind {
    STARTED,
    PAUSED,
    RESUMED,
    STOPPED,
    COMPLETED,
}

/** Versioned cross-device sync envelope for routines exchanged across Phone, TV, HA & Hermes. */
data class FleetRoutineSyncPayload(
    val schemaVersion: Int = FleetRoutineSyncCodec.CURRENT_SCHEMA_VERSION,
    val sourceDeviceId: String = "",
    val updatedAtMs: Long = 0L,
    val rules: List<AutomationRule> = emptyList(),
    val deletedRuleIds: List<String> = emptyList(),
)

/**
 * Versioned JSON codec for synchronizing [AutomationRule] definitions across fleet nodes.
 * Uses [AutomationRuleCodec] internally so all triggers, conditions, actions, and exit steps
 * round-trip losslessly.
 */
object FleetRoutineSyncCodec {
    const val CURRENT_SCHEMA_VERSION = 1

    fun encode(payload: FleetRoutineSyncPayload): String {
        val rulesJson = JSONArray(AutomationRuleCodec.encodeRules(payload.rules))
        val deletedJson = JSONArray().apply {
            payload.deletedRuleIds.filter { it.isNotBlank() }.forEach(::put)
        }
        return JSONObject()
            .put("schema_version", payload.schemaVersion)
            .put("source_device_id", payload.sourceDeviceId)
            .put("updated_at_ms", payload.updatedAtMs)
            .put("rules", rulesJson)
            .put("deleted_rule_ids", deletedJson)
            .toString()
    }

    fun decode(raw: String): FleetRoutineSyncPayload? {
        if (raw.isBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            val version = obj.optInt("schema_version", 0)
            if (version <= 0) return@runCatching null
            val rulesRaw = obj.optJSONArray("rules")?.toString().orEmpty()
            val deleted = obj.optJSONArray("deleted_rule_ids")?.let { arr ->
                (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf(String::isNotBlank) }
            }.orEmpty()
            FleetRoutineSyncPayload(
                schemaVersion = version,
                sourceDeviceId = obj.optString("source_device_id"),
                updatedAtMs = obj.optLong("updated_at_ms", 0L),
                rules = if (rulesRaw.isBlank()) emptyList() else AutomationRuleCodec.decodeRules(rulesRaw),
                deletedRuleIds = deleted,
            )
        }.getOrNull()
    }
}
