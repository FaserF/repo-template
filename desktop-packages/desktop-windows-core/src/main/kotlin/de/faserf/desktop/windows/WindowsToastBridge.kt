// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import de.faserf.desktop.windows.WindowsFfm.bind
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Pure JDK 25 FFM Windows 10/11 WinRT Toast Notification Bridge with:
 * - Parameterized AppUserModelID, app label, and protocol URL scheme
 * - Focus Assist / Fullscreen D3D detection via `shell32.dll` `SHQueryUserNotificationState`
 * - Per-app muted package filtering & graceful fallback callback off Windows
 */
object WindowsToastBridge {
    const val QUNS_BUSY = 2
    const val QUNS_RUNNING_D3D_FULL_SCREEN = 3
    const val QUNS_PRESENTATION_MODE = 4

    @Volatile var focusAssistOverrideForTest: Boolean? = null
    @Volatile var winRtSenderOverrideForTest: ((String) -> Boolean)? = null

    private val shell32 by lazy { WindowsFfm.loadLibraryOrNull("shell32") }
    private val shQueryUserNotificationState by lazy {
        shell32?.bind("SHQueryUserNotificationState", FunctionDescriptor.of(JAVA_INT, ADDRESS))
    }

    fun queryFocusAssistBusy(): Boolean {
        focusAssistOverrideForTest?.let { return it }
        val fn = shQueryUserNotificationState ?: return false
        return runCatching {
            Arena.ofConfined().use { arena ->
                val state = arena.allocate(JAVA_INT)
                val hr = fn.invokeExact(state) as Int
                if (hr != 0) return@use false
                val v = state.get(JAVA_INT, 0L)
                v == QUNS_BUSY || v == QUNS_RUNNING_D3D_FULL_SCREEN || v == QUNS_PRESENTATION_MODE
            }
        }.getOrDefault(false)
    }

    fun shouldSuppress(
        pkg: String,
        mutedApps: Set<String>,
        respectFocusAssist: Boolean,
        isFocusAssistBusy: Boolean = if (respectFocusAssist) queryFocusAssistBusy() else false,
    ): Boolean {
        if (pkg.isNotBlank() && mutedApps.any { it.equals(pkg.trim(), ignoreCase = true) }) return true
        return respectFocusAssist && isFocusAssistBusy
    }

    fun buildToastXml(
        title: String,
        body: String,
        notificationKey: String = "",
        hasInlineReply: Boolean = false,
        appLabel: String = "FaserF Desktop",
        urlScheme: String = "faserf-app",
        launchPath: String = "notifications",
    ): String {
        val safeTitle = escapeXml(title.take(120))
        val safeBody = escapeXml(body.take(320))
        val safeApp = escapeXml(appLabel.take(64))
        val encKey = URLEncoder.encode(notificationKey, Charsets.UTF_8)
        val actionsBlock = buildString {
            if (notificationKey.isNotBlank()) {
                append("<actions>")
                if (hasInlineReply) {
                    append("""<input id="replyText" type="text" placeHolderContent="Reply..."/>""")
                    append("""<action content="Reply" activationType="protocol" arguments="$urlScheme://notif/reply?key=$encKey"/>""")
                }
                append("""<action content="Dismiss" activationType="protocol" arguments="$urlScheme://notif/dismiss?key=$encKey"/>""")
                append("</actions>")
            }
        }
        return buildString {
            append("""<toast launch="$urlScheme://$launchPath"><visual><binding template="ToastGeneric">""")
            append("<text>$safeTitle</text><text>$safeBody</text>")
            append("""<text placement="attribution">$safeApp</text>""")
            append("</binding></visual>")
            append(actionsBlock)
            append("</toast>")
        }
    }

    fun showToast(
        title: String,
        body: String,
        appUserModelId: String = "FaserF.DesktopApp",
        appLabel: String = "FaserF Desktop",
        urlScheme: String = "faserf-app",
        pkg: String = "",
        notificationKey: String = "",
        hasInlineReply: Boolean = false,
        mutedApps: Set<String> = emptySet(),
        respectFocusAssist: Boolean = true,
        fallbackTrayNotify: (String, String) -> Unit = { _, _ -> },
    ): Boolean {
        if (shouldSuppress(pkg = pkg, mutedApps = mutedApps, respectFocusAssist = respectFocusAssist)) return false
        val xml = buildToastXml(title, body, notificationKey, hasInlineReply, appLabel, urlScheme)
        if (!WindowsFfm.isWindowsOs()) {
            fallbackTrayNotify(title, body)
            return true
        }
        val sent = runCatching { winRtSenderOverrideForTest?.invoke(xml) ?: sendWinRtToast(xml, appUserModelId) }.getOrDefault(false)
        if (!sent) fallbackTrayNotify(title, body)
        return true
    }

    private fun sendWinRtToast(toastXml: String, appUserModelId: String): Boolean {
        val xmlB64 = Base64.getEncoder().encodeToString(toastXml.toByteArray(Charsets.UTF_8))
        val safeAumid = appUserModelId.replace("'", "''")
        val d = '$'
        val psScript = """
            ${d}ErrorActionPreference = 'Stop'
            [Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null
            [Windows.Data.Xml.Dom.XmlDocument, Windows.Data.Xml.Dom.XmlDocument, ContentType = WindowsRuntime] | Out-Null
            ${d}xmlStr = [System.Text.Encoding]::UTF8.GetString([System.Convert]::FromBase64String('$xmlB64'))
            ${d}doc = New-Object Windows.Data.Xml.Dom.XmlDocument
            ${d}doc.LoadXml(${d}xmlStr)
            ${d}toast = New-Object Windows.UI.Notifications.ToastNotification ${d}doc
            [Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier('$safeAumid').Show(${d}toast)
        """.trimIndent()
        val encodedCmd = Base64.getEncoder().encodeToString(psScript.toByteArray(Charsets.UTF_16LE))
        val proc = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-EncodedCommand", encodedCmd)
            .redirectErrorStream(true).start()
        if (!proc.waitFor(5, TimeUnit.SECONDS)) { proc.destroyForcibly(); return false }
        return proc.exitValue() == 0
    }

    fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")
}
