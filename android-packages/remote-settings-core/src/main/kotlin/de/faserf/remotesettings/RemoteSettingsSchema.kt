// SPDX-License-Identifier: MIT
package de.faserf.remotesettings

import de.faserf.network.optLongOrNull
import de.faserf.network.optStringOrNull
import de.faserf.network.toObjectList
import org.json.JSONArray
import org.json.JSONObject

data class RemoteSettingsSchema(
    val schemaVersion: Int = 1,
    val deviceId: String,
    val deviceName: String,
    val platform: RemoteDevicePlatform,
    val revision: Long = 0L,
    val updatedAtEpochMs: Long = System.currentTimeMillis(),
    val transport: String? = null,
    val sections: List<RemoteSettingsSection> = emptyList(),
) {
    fun findEntry(entryId: String): RemoteSettingsEntry? {
        fun searchGroups(groups: List<RemoteSettingsGroup>): RemoteSettingsEntry? {
            for (g in groups) {
                for (e in g.entries) {
                    if (e.id == entryId) return e
                    if (e.groups.isNotEmpty()) {
                        searchGroups(e.groups)?.let { return it }
                    }
                }
            }
            return null
        }
        return sections.firstNotNullOfOrNull { searchGroups(it.groups) }
    }

    fun mapEntry(entryId: String, transform: (RemoteSettingsEntry) -> RemoteSettingsEntry): RemoteSettingsSchema {
        fun mapGroups(groups: List<RemoteSettingsGroup>): List<RemoteSettingsGroup> = groups.map { group ->
            group.copy(
                entries = group.entries.map { entry ->
                    val updated = if (entry.id == entryId) transform(entry) else entry
                    if (updated.groups.isNotEmpty()) updated.copy(groups = mapGroups(updated.groups)) else updated
                },
            )
        }
        return copy(sections = sections.map { it.copy(groups = mapGroups(it.groups)) })
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("schemaVersion", schemaVersion)
        put("deviceId", deviceId)
        put("deviceName", deviceName)
        put("platform", platform.wireId)
        put("revision", revision)
        put("updatedAtEpochMs", updatedAtEpochMs)
        transport?.let { put("transport", it) }
        put("sections", JSONArray(sections.map { it.toJson() }))
    }

    companion object {
        fun fromJson(json: JSONObject): RemoteSettingsSchema = RemoteSettingsSchema(
            schemaVersion = json.optInt("schemaVersion", 1),
            deviceId = json.optString("deviceId").ifBlank { json.optString("device_id") },
            deviceName = json.optString("deviceName").ifBlank {
                json.optString("device_name").ifBlank { json.optString("deviceId") }
            },
            platform = RemoteDevicePlatform.fromWire(
                json.optStringOrNull("platform") ?: json.optStringOrNull("device_class"),
            ),
            revision = json.optLongOrNull("revision") ?: 0L,
            updatedAtEpochMs = json.optLongOrNull("updatedAtEpochMs")
                ?: json.optLongOrNull("updated_at_ms")
                ?: System.currentTimeMillis(),
            transport = json.optStringOrNull("transport"),
            sections = json.optJSONArray("sections").toObjectList().map(RemoteSettingsSection::fromJson),
        )
    }
}

data class RemoteSettingsMutationRequest(
    val requestId: String,
    val targetDeviceId: String,
    val entryId: String,
    val kind: RemoteSettingsEntryKind,
    val boolValue: Boolean? = null,
    val stringValue: String? = null,
    val floatValue: Float? = null,
    val confirmed: Boolean = false,
    val callerDeviceId: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("requestId", requestId)
        put("targetDeviceId", targetDeviceId)
        put("entryId", entryId)
        put("kind", kind.wireId)
        boolValue?.let { put("boolValue", it) }
        stringValue?.let { put("stringValue", it) }
        floatValue?.let { put("floatValue", it.toDouble()) }
        if (confirmed) put("confirmed", true)
        callerDeviceId?.let { put("callerDeviceId", it) }
    }

    companion object {
        fun fromJson(json: JSONObject): RemoteSettingsMutationRequest = RemoteSettingsMutationRequest(
            requestId = json.optString("requestId").ifBlank { json.optString("request_id") },
            targetDeviceId = json.optString("targetDeviceId").ifBlank { json.optString("target_device_id") },
            entryId = json.optString("entryId").ifBlank { json.optString("entry_id") },
            kind = RemoteSettingsEntryKind.fromWire(json.optString("kind")),
            boolValue = if (json.has("boolValue") && !json.isNull("boolValue")) json.optBoolean("boolValue") else null,
            stringValue = json.optStringOrNull("stringValue"),
            floatValue = if (json.has("floatValue") && !json.isNull("floatValue")) {
                json.optDouble("floatValue").takeUnless(Double::isNaN)?.toFloat()
            } else null,
            confirmed = json.optBoolean("confirmed", false),
            callerDeviceId = json.optStringOrNull("callerDeviceId"),
        )
    }
}

data class RemoteSettingsMutationResponse(
    val ok: Boolean,
    val requestId: String,
    val targetDeviceId: String,
    val entryId: String,
    val revision: Long = 0L,
    val updatedEntry: RemoteSettingsEntry? = null,
    val updatedSchema: RemoteSettingsSchema? = null,
    val requiresConfirmation: Boolean = false,
    val confirmationPrompt: String? = null,
    val error: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("ok", ok)
        put("requestId", requestId)
        put("targetDeviceId", targetDeviceId)
        put("entryId", entryId)
        put("revision", revision)
        updatedEntry?.let { put("updatedEntry", it.toJson()) }
        updatedSchema?.let { put("updatedSchema", it.toJson()) }
        if (requiresConfirmation) put("requiresConfirmation", true)
        confirmationPrompt?.let { put("confirmationPrompt", it) }
        error?.let { put("error", it) }
    }

    companion object {
        fun fromJson(json: JSONObject): RemoteSettingsMutationResponse = RemoteSettingsMutationResponse(
            ok = json.optBoolean("ok", false),
            requestId = json.optString("requestId").ifBlank { json.optString("request_id") },
            targetDeviceId = json.optString("targetDeviceId").ifBlank { json.optString("target_device_id") },
            entryId = json.optString("entryId").ifBlank { json.optString("entry_id") },
            revision = json.optLongOrNull("revision") ?: 0L,
            updatedEntry = json.optJSONObject("updatedEntry")?.let(RemoteSettingsEntry::fromJson),
            updatedSchema = json.optJSONObject("updatedSchema")?.let(RemoteSettingsSchema::fromJson),
            requiresConfirmation = json.optBoolean("requiresConfirmation", false),
            confirmationPrompt = json.optStringOrNull("confirmationPrompt"),
            error = json.optStringOrNull("error"),
        )
    }
}

data class RemoteSettingsPushEvent(
    val event: String = EVENT_NAME,
    val deviceId: String,
    val revision: Long,
    val updatedAtEpochMs: Long = System.currentTimeMillis(),
    val schema: RemoteSettingsSchema? = null,
    val changedEntries: List<RemoteSettingsEntry> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("event", event)
        put("deviceId", deviceId)
        put("revision", revision)
        put("updatedAtEpochMs", updatedAtEpochMs)
        schema?.let { put("schema", it.toJson()) }
        if (changedEntries.isNotEmpty()) {
            put("changedEntries", JSONArray(changedEntries.map { it.toJson() }))
        }
    }

    companion object {
        const val EVENT_NAME = "settings_schema_updated"

        fun fromJson(json: JSONObject): RemoteSettingsPushEvent = RemoteSettingsPushEvent(
            event = json.optString("event", EVENT_NAME).ifBlank { EVENT_NAME },
            deviceId = json.optString("deviceId").ifBlank { json.optString("device_id") },
            revision = json.optLongOrNull("revision") ?: 0L,
            updatedAtEpochMs = json.optLongOrNull("updatedAtEpochMs") ?: System.currentTimeMillis(),
            schema = json.optJSONObject("schema")?.let(RemoteSettingsSchema::fromJson),
            changedEntries = json.optJSONArray("changedEntries").toObjectList().map(RemoteSettingsEntry::fromJson),
        )
    }
}
