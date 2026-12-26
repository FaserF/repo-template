// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import de.faserf.desktop.windows.WindowsFfm.bind
import de.faserf.notify.NotificationEnvelope
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Pure JDK 25 FFM Windows 10/11 WinRT Toast Notification Bridge (v2):
 * - Canonical `NotificationEnvelope` v2 XML (`hero` & `appLogoOverride` images, `<progress>`,
 *   `<audio>`, `scenario`, `<header>` grouping, dynamic `<actions>`, inline reply `<input>`,
 *   `Tag`/`Group` in-place replacement & `History.Remove`, `ExpirationTime`, `SuppressPopup`)
 * - Focus Assist / Fullscreen D3D detection via `shell32.dll` `SHQueryUserNotificationState`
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

    /** Backwards-compatible v1 builder delegating to the v2 XML layout. */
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
        return """<toast launch="$urlScheme://$launchPath"><visual><binding template="ToastGeneric"><text>$safeTitle</text><text>$safeBody</text><text placement="attribution">$safeApp</text></binding></visual>$actionsBlock</toast>"""
    }

    /** Builds a full WinRT `ToastGeneric` XML payload from a canonical v2 [NotificationEnvelope]. */
    fun buildEnvelopeToastXml(
        envelope: NotificationEnvelope,
        appLabel: String = "FaserF Desktop",
        urlScheme: String = "faserf-app",
    ): String {
        val win = envelope.windowsExtras
        val scenario = win?.scenario?.takeIf { it in setOf("reminder", "alarm", "incomingCall", "urgent") }
        val scenarioAttr = if (scenario != null) """ scenario="$scenario"""" else ""
        val encKey = URLEncoder.encode(envelope.effectiveId, Charsets.UTF_8)
        val safeTitle = escapeXml(envelope.title.ifBlank { envelope.badge }.take(120))
        val safeBody = escapeXml(envelope.message.take(320))
        val safeAttr = escapeXml(win?.attribution?.ifBlank { appLabel } ?: appLabel)
        val heroUrl = win?.heroImageUrl?.ifBlank { envelope.mediaUrl } ?: envelope.mediaUrl
        val logoUrl = win?.appLogoUrl.orEmpty()
        val progress = envelope.liveCard?.progress ?: envelope.androidExtras?.progress
        val headerId = envelope.threadId.ifBlank { envelope.topic }
        val hasReply = envelope.actions.any { it.isInlineReply }

        return buildString {
            append("""<toast launch="$urlScheme://notifications?id=$encKey"$scenarioAttr>""")
            if (headerId.isNotBlank()) {
                append("""<header id="${escapeXml(headerId.take(48))}" title="${escapeXml(envelope.topic.replaceFirstChar(Char::titlecase))}" arguments="$urlScheme://notifications?topic=${escapeXml(envelope.topic)}"/>""")
            }
            append("""<visual><binding template="ToastGeneric">""")
            append("<text>$safeTitle</text><text>$safeBody</text>")
            append("""<text placement="attribution">$safeAttr</text>""")
            if (heroUrl.startsWith("http")) append("""<image placement="hero" src="${escapeXml(heroUrl)}"/>""")
            if (logoUrl.startsWith("http")) append("""<image placement="appLogoOverride" hint-crop="circle" src="${escapeXml(logoUrl)}"/>""")
            if (progress != null) {
                val frac = (progress.coerceIn(0, 100) / 100.0)
                val status = escapeXml(envelope.liveCard?.statusText.orEmpty().ifBlank { "$progress%" })
                append("""<progress title="${escapeXml(envelope.badge.ifBlank { "Progress" })}" value="$frac" valueStringOverride="$status" status="${escapeXml(envelope.liveCard?.etaText.orEmpty().ifBlank { "Running" })}"/>""")
            }
            append("</binding></visual>")
            if (envelope.isSilentHud || win?.suppressPopup == true) {
                append("""<audio silent="true"/>""")
            } else if (scenario == "alarm") {
                append("""<audio src="ms-winsoundevent:Notification.Looping.Alarm" loop="true"/>""")
            }
            append("<actions>")
            if (hasReply) {
                val hint = escapeXml(envelope.actions.firstOrNull { it.isInlineReply }?.replyHint?.ifBlank { "Reply..." } ?: "Reply...")
                append("""<input id="replyText" type="text" placeHolderContent="$hint"/>""")
            }
            envelope.actions.take(4).forEach { act ->
                val encAct = URLEncoder.encode(act.id, Charsets.UTF_8)
                append("""<action content="${escapeXml(act.label.take(40))}" activationType="protocol" arguments="$urlScheme://notif/action?key=$encKey&amp;action=$encAct"/>""")
            }
            append("""<action content="Dismiss" activationType="protocol" arguments="$urlScheme://notif/dismiss?key=$encKey"/>""")
            append("</actions></toast>")
        }
    }

    fun showEnvelope(
        envelope: NotificationEnvelope,
        appUserModelId: String = "FaserF.DesktopApp",
        appLabel: String = "FaserF Desktop",
        urlScheme: String = "faserf-app",
        mutedApps: Set<String> = emptySet(),
        respectFocusAssist: Boolean = true,
        fallbackTrayNotify: (String, String) -> Unit = { _, _ -> },
    ): Boolean {
        if (envelope.clearNotification || envelope.dismissId.isNotBlank()) {
            removeToast(
                tag = envelope.replaceTag.ifBlank { envelope.dismissId.ifBlank { envelope.effectiveId } },
                group = envelope.threadId.ifBlank { envelope.topic },
                appUserModelId = appUserModelId,
            )
            if (envelope.clearNotification) return true
        }
        val allowBypassFocus = envelope.windowsExtras?.scenario in setOf("alarm", "urgent", "incomingCall")
        if (shouldSuppress(envelope.sourcePackage, mutedApps, respectFocusAssist && !allowBypassFocus)) return false
        val xml = buildEnvelopeToastXml(envelope, appLabel, urlScheme)
        if (!WindowsFfm.isWindowsOs()) {
            fallbackTrayNotify(envelope.title, envelope.message)
            return true
        }
        val tag = envelope.replaceTag.ifBlank { envelope.effectiveId }.take(64)
        val group = envelope.threadId.ifBlank { envelope.topic }.take(64)
        val sent = runCatching {
            winRtSenderOverrideForTest?.invoke(xml) ?: sendWinRtToast(
                toastXml = xml,
                appUserModelId = appUserModelId,
                tag = tag,
                group = group,
                suppressPopup = envelope.windowsExtras?.suppressPopup == true || envelope.isSilentHud,
                expirationSeconds = envelope.durationSeconds.takeIf { it > 0 && envelope.androidExtras?.sticky != true },
            )
        }.getOrDefault(false)
        if (!sent) fallbackTrayNotify(envelope.title, envelope.message)
        return true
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

    fun removeToast(tag: String, group: String, appUserModelId: String = "FaserF.DesktopApp"): Boolean {
        if (!WindowsFfm.isWindowsOs()) return true
        val safeTag = tag.replace("'", "''").take(64)
        val safeGroup = group.replace("'", "''").take(64)
        val safeAumid = appUserModelId.replace("'", "''")
        val ps = """
            [Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null
            [Windows.UI.Notifications.ToastNotificationManager]::History.Remove('$safeTag', '$safeGroup', '$safeAumid')
        """.trimIndent()
        return runEncodedPowerShell(ps)
    }

    private fun sendWinRtToast(
        toastXml: String,
        appUserModelId: String,
        tag: String = "",
        group: String = "",
        suppressPopup: Boolean = false,
        expirationSeconds: Int? = null,
    ): Boolean {
        val xmlB64 = Base64.getEncoder().encodeToString(toastXml.toByteArray(Charsets.UTF_8))
        val safeAumid = appUserModelId.replace("'", "''")
        val safeTag = tag.replace("'", "''")
        val safeGroup = group.replace("'", "''")
        val d = '$'
        val psScript = buildString {
            appendLine("${d}ErrorActionPreference = 'Stop'")
            appendLine("[Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null")
            appendLine("[Windows.Data.Xml.Dom.XmlDocument, Windows.Data.Xml.Dom.XmlDocument, ContentType = WindowsRuntime] | Out-Null")
            appendLine("${d}xmlStr = [System.Text.Encoding]::UTF8.GetString([System.Convert]::FromBase64String('$xmlB64'))")
            appendLine("${d}doc = New-Object Windows.Data.Xml.Dom.XmlDocument")
            appendLine("${d}doc.LoadXml(${d}xmlStr)")
            appendLine("${d}toast = New-Object Windows.UI.Notifications.ToastNotification ${d}doc")
            if (safeTag.isNotBlank()) appendLine("${d}toast.Tag = '$safeTag'")
            if (safeGroup.isNotBlank()) appendLine("${d}toast.Group = '$safeGroup'")
            if (suppressPopup) appendLine("${d}toast.SuppressPopup = ${d}true")
            if (expirationSeconds != null) appendLine("${d}toast.ExpirationTime = [DateTimeOffset]::Now.AddSeconds($expirationSeconds)")
            appendLine("[Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier('$safeAumid').Show(${d}toast)")
        }
        return runEncodedPowerShell(psScript)
    }

    private fun runEncodedPowerShell(script: String): Boolean {
        val encodedCmd = Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
        val proc = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-EncodedCommand", encodedCmd)
            .redirectErrorStream(true).start()
        if (!proc.waitFor(5, TimeUnit.SECONDS)) { proc.destroyForcibly(); return false }
        return proc.exitValue() == 0
    }

    fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")
}
