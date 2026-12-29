// SPDX-License-Identifier: MIT
package de.faserf.remotesettings

import de.faserf.network.optBoolOrNull
import de.faserf.network.optDoubleOrNull
import de.faserf.network.optIntOrNull
import de.faserf.network.optLongOrNull
import de.faserf.network.optStringOrNull
import de.faserf.network.toObjectList
import de.faserf.network.toStringList
import org.json.JSONArray
import org.json.JSONObject

enum class RemoteDevicePlatform(val wireId: String, val displayLabel: String) {
    ANDROID_PHONE("android_phone", "Android Phone"),
    ANDROID_TV("android_tv", "Android TV"),
    WINDOWS_DESKTOP("windows_desktop", "Windows"),
    WEB_PWA("web_pwa", "Web"),
    ;

    companion object {
        fun fromWire(value: String?): RemoteDevicePlatform = when (value?.trim()?.lowercase()) {
            "android_tv", "tv", "leanback", "google_tv" -> ANDROID_TV
            "windows_desktop", "windows", "desktop", "pc", "win" -> WINDOWS_DESKTOP
            "web_pwa", "web", "pwa", "browser" -> WEB_PWA
            else -> ANDROID_PHONE
        }
    }
}

enum class RemoteSettingsPillar(val wireId: String, val order: Int, val defaultLabel: String) {
    OS_SETTINGS("os_settings", 0, "OS Settings"),
    LAUNCHER_SETTINGS("launcher_settings", 1, "Launcher Settings"),
    IN_APP_SETTINGS("in_app_settings", 2, "In-App Settings"),
    UPDATES("updates", 3, "Updates"),
    ABOUT("about", 4, "About"),
    GENERAL("general", 1, "General"),
    APPEARANCE("appearance", 2, "Appearance"),
    CONNECTIONS("connections", 3, "Connections"),
    PLUGINS_UPDATES("plugins_updates", 4, "Plugins & Updates"),
    ADVANCED("advanced", 5, "Advanced"),
    ;

    companion object {
        fun fromWire(value: String?): RemoteSettingsPillar {
            val clean = value?.trim()?.lowercase().orEmpty()
            entries.firstOrNull { it.wireId == clean }?.let { return it }
            return when (clean) {
                "plugins", "store_plugins", "plugins_extensions" -> PLUGINS_UPDATES
                "launcher" -> LAUNCHER_SETTINGS
                "theme", "look" -> APPEARANCE
                "diagnostics" -> ADVANCED
                else -> LAUNCHER_SETTINGS
            }
        }
    }
}

enum class RemoteSettingsEntryKind(val wireId: String) {
    TOGGLE("toggle"),
    SINGLE_CHOICE("single_choice"),
    SLIDER("slider"),
    ACTION("action"),
    OS_ACTION("os_action"),
    STATUS_PILL("status_pill"),
    TEXT_INPUT("text_input"),
    SECRET_INPUT("secret_input"),
    LIST_INPUT("list_input"),
    SUB_PAGE("sub_page"),
    ;

    companion object {
        fun fromWire(value: String?): RemoteSettingsEntryKind =
            entries.firstOrNull { it.wireId.equals(value?.trim(), ignoreCase = true) } ?: ACTION
    }
}

data class RemoteDeviceDescriptor(
    val deviceId: String,
    val name: String,
    val platform: RemoteDevicePlatform,
    val online: Boolean,
    val isLocal: Boolean = false,
    val lastSeenIso: String? = null,
    val companionUrl: String? = null,
    val transport: String? = null,
    val launcherVersion: String? = null,
    val capabilities: List<String> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("deviceId", deviceId)
        put("name", name)
        put("platform", platform.wireId)
        put("online", online)
        put("isLocal", isLocal)
        lastSeenIso?.let { put("lastSeenIso", it) }
        companionUrl?.let { put("companionUrl", it) }
        transport?.let { put("transport", it) }
        launcherVersion?.let { put("launcherVersion", it) }
        if (capabilities.isNotEmpty()) put("capabilities", JSONArray(capabilities))
    }

    companion object {
        fun fromJson(json: JSONObject): RemoteDeviceDescriptor = RemoteDeviceDescriptor(
            deviceId = json.optString("deviceId").ifBlank { json.optString("device_id") },
            name = json.optString("name").ifBlank { json.optString("device_name").ifBlank { json.optString("deviceId") } },
            platform = RemoteDevicePlatform.fromWire(
                json.optStringOrNull("platform") ?: json.optStringOrNull("device_class"),
            ),
            online = json.optBoolean("online", false),
            isLocal = json.optBoolean("isLocal", json.optBoolean("is_local", false)),
            lastSeenIso = json.optStringOrNull("lastSeenIso") ?: json.optStringOrNull("last_seen"),
            companionUrl = json.optStringOrNull("companionUrl") ?: json.optStringOrNull("companion_url"),
            transport = json.optStringOrNull("transport") ?: json.optStringOrNull("active_transport"),
            launcherVersion = json.optStringOrNull("launcherVersion") ?: json.optStringOrNull("launcher_version"),
            capabilities = json.optJSONArray("capabilities").toStringList(),
        )
    }
}

/** Sorts local device first, then online devices alphabetically, then offline devices dimmed at the bottom. */
fun sortDevicesForSwitcher(devices: List<RemoteDeviceDescriptor>): List<RemoteDeviceDescriptor> =
    devices.sortedWith(
        compareBy<RemoteDeviceDescriptor>(
            { !it.isLocal },
            { !it.online },
            { it.name.lowercase() },
        ),
    )

data class RemoteSettingsChoiceOption(
    val id: String,
    val label: String,
    val subtitle: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("label", label)
        subtitle?.let { put("subtitle", it) }
    }

    companion object {
        fun fromJson(json: JSONObject): RemoteSettingsChoiceOption = RemoteSettingsChoiceOption(
            id = json.optString("id"),
            label = json.optString("label").ifBlank { json.optString("id") },
            subtitle = json.optStringOrNull("subtitle"),
        )
    }
}

data class RemoteSettingsEntry(
    val id: String,
    val kind: RemoteSettingsEntryKind,
    val title: String,
    val summary: String? = null,
    val iconKey: String = "settings",
    val iconTint: String = "default",
    val available: Boolean = true,
    val unavailableReason: String? = null,
    val destructive: Boolean = false,
    val requiresConfirmation: Boolean = false,
    val opensOnTargetDevice: Boolean = false,
    val checked: Boolean? = null,
    val selectedId: String? = null,
    val options: List<RemoteSettingsChoiceOption> = emptyList(),
    val value: Float? = null,
    val min: Float? = null,
    val max: Float? = null,
    val steps: Int? = null,
    val unit: String? = null,
    val statusLabel: String? = null,
    val tone: String? = null,
    val textValue: String? = null,
    val groups: List<RemoteSettingsGroup> = emptyList(),
    val pluginSlug: String? = null,
    val isCommunityPlugin: Boolean = false,
) {
    fun requiresGate(): Boolean = destructive || requiresConfirmation

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("kind", kind.wireId)
        put("title", title)
        summary?.let { put("summary", it) }
        put("iconKey", iconKey)
        put("iconTint", iconTint)
        put("available", available)
        unavailableReason?.let { put("unavailableReason", it) }
        if (destructive) put("destructive", true)
        if (requiresConfirmation) put("requiresConfirmation", true)
        if (opensOnTargetDevice) put("opensOnTargetDevice", true)
        checked?.let { put("checked", it) }
        selectedId?.let { put("selectedId", it) }
        if (options.isNotEmpty()) put("options", JSONArray(options.map { it.toJson() }))
        value?.let { put("value", it.toDouble()) }
        min?.let { put("min", it.toDouble()) }
        max?.let { put("max", it.toDouble()) }
        steps?.let { put("steps", it) }
        unit?.let { put("unit", it) }
        statusLabel?.let { put("statusLabel", it) }
        tone?.let { put("tone", it) }
        textValue?.let { put("textValue", it) }
        if (groups.isNotEmpty()) put("groups", JSONArray(groups.map { it.toJson() }))
        pluginSlug?.let { put("pluginSlug", it) }
        if (isCommunityPlugin) put("isCommunityPlugin", true)
    }

    companion object {
        fun fromJson(json: JSONObject): RemoteSettingsEntry = RemoteSettingsEntry(
            id = json.optString("id"),
            kind = RemoteSettingsEntryKind.fromWire(json.optString("kind")),
            title = json.optString("title").ifBlank { json.optString("id") },
            summary = json.optStringOrNull("summary"),
            iconKey = json.optString("iconKey", "settings").ifBlank { "settings" },
            iconTint = json.optString("iconTint", "default").ifBlank { "default" },
            available = json.optBoolean("available", true),
            unavailableReason = json.optStringOrNull("unavailableReason"),
            destructive = json.optBoolean("destructive", false),
            requiresConfirmation = json.optBoolean("requiresConfirmation", false),
            opensOnTargetDevice = json.optBoolean("opensOnTargetDevice", false),
            checked = json.optBoolOrNull("checked"),
            selectedId = json.optStringOrNull("selectedId"),
            options = json.optJSONArray("options").toObjectList().map(RemoteSettingsChoiceOption::fromJson),
            value = json.optDoubleOrNull("value")?.toFloat(),
            min = json.optDoubleOrNull("min")?.toFloat(),
            max = json.optDoubleOrNull("max")?.toFloat(),
            steps = json.optIntOrNull("steps"),
            unit = json.optStringOrNull("unit"),
            statusLabel = json.optStringOrNull("statusLabel"),
            tone = json.optStringOrNull("tone"),
            textValue = json.optStringOrNull("textValue"),
            groups = json.optJSONArray("groups").toObjectList().map(RemoteSettingsGroup::fromJson),
            pluginSlug = json.optStringOrNull("pluginSlug"),
            isCommunityPlugin = json.optBoolean("isCommunityPlugin", false),
        )
    }
}

data class RemoteSettingsGroup(
    val id: String,
    val title: String? = null,
    val entries: List<RemoteSettingsEntry> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        title?.let { put("title", it) }
        put("entries", JSONArray(entries.map { it.toJson() }))
    }

    companion object {
        fun fromJson(json: JSONObject): RemoteSettingsGroup = RemoteSettingsGroup(
            id = json.optString("id"),
            title = json.optStringOrNull("title"),
            entries = json.optJSONArray("entries").toObjectList().map(RemoteSettingsEntry::fromJson),
        )
    }
}

data class RemoteSettingsSection(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val pillar: RemoteSettingsPillar = RemoteSettingsPillar.LAUNCHER_SETTINGS,
    val iconKey: String = "settings",
    val iconTint: String = "primary",
    val order: Int = 0,
    val available: Boolean = true,
    val unavailableReason: String? = null,
    val groups: List<RemoteSettingsGroup> = emptyList(),
    val pluginSlug: String? = null,
    val isCommunityPlugin: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        subtitle?.let { put("subtitle", it) }
        put("pillar", pillar.wireId)
        put("iconKey", iconKey)
        put("iconTint", iconTint)
        put("order", order)
        put("available", available)
        unavailableReason?.let { put("unavailableReason", it) }
        put("groups", JSONArray(groups.map { it.toJson() }))
        pluginSlug?.let { put("pluginSlug", it) }
        if (isCommunityPlugin) put("isCommunityPlugin", true)
    }

    companion object {
        fun fromJson(json: JSONObject): RemoteSettingsSection = RemoteSettingsSection(
            id = json.optString("id"),
            title = json.optString("title").ifBlank { json.optString("id") },
            subtitle = json.optStringOrNull("subtitle"),
            pillar = RemoteSettingsPillar.fromWire(json.optStringOrNull("pillar")),
            iconKey = json.optString("iconKey", "settings").ifBlank { "settings" },
            iconTint = json.optString("iconTint", "primary").ifBlank { "primary" },
            order = json.optInt("order", 0),
            available = json.optBoolean("available", true),
            unavailableReason = json.optStringOrNull("unavailableReason"),
            groups = json.optJSONArray("groups").toObjectList().map(RemoteSettingsGroup::fromJson),
            pluginSlug = json.optStringOrNull("pluginSlug"),
            isCommunityPlugin = json.optBoolean("isCommunityPlugin", false),
        )
    }
}
