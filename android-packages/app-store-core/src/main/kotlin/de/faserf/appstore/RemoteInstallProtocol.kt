// SPDX-License-Identifier: MIT
package de.faserf.appstore

import org.json.JSONObject
import java.util.UUID

/**
 * JSON wire protocol for Desktop -> TV/Phone remote install & update triggers over
 * Companion HTTP or MQTT `PluginRelayRouter` namespace `"appstore"`.
 */
object RemoteInstallProtocol {
    const val RELAY_NAMESPACE = "appstore"
    const val SUBTOPIC_INSTALL = "install"
    const val SUBTOPIC_UPDATE_ALL = "update_all"
    const val SUBTOPIC_STATUS = "status"

    const val ACTION_INSTALL = "install"
    const val ACTION_UPDATE = "update"
    const val ACTION_UPDATE_ALL = "update_all"

    data class RemoteInstallCommand(
        val commandId: String = UUID.randomUUID().toString(),
        val action: String = ACTION_INSTALL,
        val appId: String = "",
        val backend: StoreBackend = StoreBackend.PLAY_MARKET,
        val title: String = "",
        val versionCode: Long = 0L,
        val versionName: String = "",
        val downloadUrl: String? = null,
        val targetDeviceId: String = "",
        val preferSilent: Boolean = true,
        val timestampMs: Long = System.currentTimeMillis(),
    ) {
        fun toInstallRequest(): InstallRequest = InstallRequest(
            appId = appId,
            backend = backend,
            title = title.ifBlank { appId },
            versionCode = versionCode,
            versionName = versionName,
            downloadUrl = downloadUrl,
            targetDeviceId = targetDeviceId.ifBlank { null },
            preferSilent = preferSilent,
        )
    }

    data class RemoteInstallAck(
        val commandId: String,
        val appId: String,
        val state: InstallState,
        val message: String = "",
        val deviceId: String = "",
        val progressPct: Int = 0,
        val timestampMs: Long = System.currentTimeMillis(),
    )

    fun encodeCommand(cmd: RemoteInstallCommand): String = JSONObject().apply {
        put("command_id", cmd.commandId)
        put("action", cmd.action)
        put("app_id", cmd.appId)
        put("backend", cmd.backend.wireName)
        put("title", cmd.title)
        put("version_code", cmd.versionCode)
        put("version_name", cmd.versionName)
        if (!cmd.downloadUrl.isNullOrBlank()) put("download_url", cmd.downloadUrl)
        put("target_device_id", cmd.targetDeviceId)
        put("prefer_silent", cmd.preferSilent)
        put("ts", cmd.timestampMs)
    }.toString()

    fun decodeCommand(json: String): Result<RemoteInstallCommand> = runCatching {
        val obj = JSONObject(json)
        val action = obj.optString("action", ACTION_INSTALL).trim()
        require(action in setOf(ACTION_INSTALL, ACTION_UPDATE, ACTION_UPDATE_ALL)) {
            "Unsupported remote install action: '$action'"
        }
        val appId = obj.optString("app_id").trim()
        if (action != ACTION_UPDATE_ALL) {
            require(appId.isNotEmpty()) { "Remote install command requires non-blank app_id" }
        }
        val backend = StoreBackend.fromWire(obj.optString("backend")) ?: StoreBackend.PLAY_MARKET
        RemoteInstallCommand(
            commandId = obj.optString("command_id").ifBlank { UUID.randomUUID().toString() },
            action = action,
            appId = appId,
            backend = backend,
            title = obj.optString("title"),
            versionCode = obj.optLong("version_code", 0L),
            versionName = obj.optString("version_name"),
            downloadUrl = obj.optString("download_url").ifBlank { null },
            targetDeviceId = obj.optString("target_device_id"),
            preferSilent = obj.optBoolean("prefer_silent", true),
            timestampMs = obj.optLong("ts", System.currentTimeMillis()),
        )
    }

    fun encodeAck(ack: RemoteInstallAck): String = JSONObject().apply {
        put("command_id", ack.commandId)
        put("app_id", ack.appId)
        put("state", ack.state.wireName)
        put("message", ack.message)
        put("device_id", ack.deviceId)
        put("progress_pct", ack.progressPct.coerceIn(0, 100))
        put("ts", ack.timestampMs)
    }.toString()

    fun decodeAck(json: String): Result<RemoteInstallAck> = runCatching {
        val obj = JSONObject(json)
        val cmdId = obj.optString("command_id").trim()
        require(cmdId.isNotEmpty()) { "Remote install ack requires command_id" }
        RemoteInstallAck(
            commandId = cmdId,
            appId = obj.optString("app_id"),
            state = InstallState.fromWire(obj.optString("state")),
            message = obj.optString("message"),
            deviceId = obj.optString("device_id"),
            progressPct = obj.optInt("progress_pct", 0).coerceIn(0, 100),
            timestampMs = obj.optLong("ts", System.currentTimeMillis()),
        )
    }
}
