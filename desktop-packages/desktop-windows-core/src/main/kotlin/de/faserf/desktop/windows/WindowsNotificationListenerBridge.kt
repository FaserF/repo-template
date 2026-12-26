// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotificationSource
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * WinRT `UserNotificationListener` bridge for capturing native Windows 11 3rd-party
 * OS notifications into the cross-device notification mesh and dismissing them remotely.
 * Gracefully returns empty results off-Windows or when listener permission is denied.
 */
object WindowsNotificationListenerBridge {
    @Volatile var snapshotOverrideForTest: (() -> String)? = null

    fun pollNotifications(deviceId: String = "windows-desktop"): List<NotificationEnvelope> {
        val jsonText = snapshotOverrideForTest?.invoke() ?: run {
            if (!WindowsFfm.isWindowsOs()) return emptyList()
            fetchWinRtNotificationsJson() ?: return emptyList()
        }
        return parseSnapshotJson(jsonText, deviceId)
    }

    fun parseSnapshotJson(jsonText: String, deviceId: String = "windows-desktop"): List<NotificationEnvelope> {
        val arr = runCatching { JSONArray(jsonText.trim()) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                if (id.isEmpty()) continue
                val app = obj.optString("app").trim().ifBlank { "Windows" }
                val title = obj.optString("title").trim()
                val body = obj.optString("body").trim()
                if (title.isEmpty() && body.isEmpty()) continue
                val ts = obj.optLong("timestamp_ms", System.currentTimeMillis())
                add(
                    NotificationEnvelope(
                        id = "win_$id",
                        replaceTag = "win:$id",
                        topic = "devices",
                        title = title.ifBlank { app },
                        message = body,
                        badge = "WIN · ${app.uppercase()}",
                        timestampMs = ts,
                        source = NotificationSource.WINDOWS,
                        sourceDeviceId = deviceId,
                        sourcePackage = app,
                        meshDedupKey = "windows:$deviceId:$id",
                        originOsKeys = mapOf(deviceId to id),
                    ),
                )
            }
        }
    }

    fun removeOsNotification(notificationId: String): Boolean {
        val idNum = notificationId.trim().toLongOrNull() ?: return false
        if (!WindowsFfm.isWindowsOs()) return true
        val d = '$'
        val ps = """
            ${d}ErrorActionPreference = 'Stop'
            [Windows.UI.Notifications.Management.UserNotificationListener, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null
            ${d}listener = [Windows.UI.Notifications.Management.UserNotificationListener]::Current
            ${d}listener.RemoveNotification([uint32]$idNum)
        """.trimIndent()
        val enc = Base64.getEncoder().encodeToString(ps.toByteArray(Charsets.UTF_16LE))
        val proc = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-EncodedCommand", enc)
            .redirectErrorStream(true).start()
        if (!proc.waitFor(5, TimeUnit.SECONDS)) { proc.destroyForcibly(); return false }
        return proc.exitValue() == 0
    }

    private fun fetchWinRtNotificationsJson(): String? {
        val d = '$'
        val ps = """
            ${d}ErrorActionPreference = 'SilentlyContinue'
            [Windows.UI.Notifications.Management.UserNotificationListener, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null
            ${d}listener = [Windows.UI.Notifications.Management.UserNotificationListener]::Current
            ${d}access = ${d}listener.RequestAccessAsync().GetAwaiter().GetResult()
            if (${d}access -ne 'Allowed') { '[]'; exit 0 }
            ${d}items = ${d}listener.GetNotificationsAsync([Windows.UI.Notifications.NotificationKinds]::Toast).GetAwaiter().GetResult()
            ${d}out = @()
            foreach (${d}n in ${d}items) {
                ${d}texts = @(${d}n.Notification.Visual.GetBinding('ToastGeneric').GetTextElements() | ForEach-Object { ${d}_.Text })
                ${d}out += [pscustomobject]@{
                    id = [string]${d}n.Id
                    app = [string]${d}n.AppInfo.DisplayInfo.DisplayName
                    title = if (${d}texts.Count -ge 1) ${d}texts[0] else ''
                    body = if (${d}texts.Count -ge 2) ${d}texts[1] else ''
                    timestamp_ms = ${d}n.CreationTime.ToUnixTimeMilliseconds()
                }
            }
            ConvertTo-Json -InputObject @(${d}out) -Compress
        """.trimIndent()
        val enc = Base64.getEncoder().encodeToString(ps.toByteArray(Charsets.UTF_16LE))
        val proc = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-EncodedCommand", enc)
            .redirectErrorStream(false).start()
        val text = proc.inputStream.bufferedReader(Charsets.UTF_8).readText()
        if (!proc.waitFor(6, TimeUnit.SECONDS)) { proc.destroyForcibly(); return null }
        return text.takeIf { proc.exitValue() == 0 && it.trim().startsWith("[") }
    }
}
