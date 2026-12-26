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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Pure JDK 25 FFM Windows 10/11 WinRT Toast Notification Bridge (v2):
 * - Canonical `NotificationEnvelope` v2 XML (`hero` & `appLogoOverride` images, `<progress>`,
 *   `<audio>`, `scenario`, `<header>` grouping, dynamic `<actions>`, inline reply `<input>`,
 *   `Tag`/`Group` in-place replacement & `History.Remove`, `ExpirationTime`, `SuppressPopup`)
 * - HKCU `Software\Classes\AppUserModelId\<appId>` registration fallback for unsigned/per-user apps
 * - Focus Assist / Quiet Time / Fullscreen D3D detection via `shell32.dll` `SHQueryUserNotificationState`
 */
object WindowsToastBridge {
    const val QUNS_BUSY = 2
    const val QUNS_RUNNING_D3D_FULL_SCREEN = 3
    const val QUNS_PRESENTATION_MODE = 4
    const val QUNS_QUIET_TIME = 6
    private const val AUMID_REGISTRY_PREFIX = "Software\\Classes\\AppUserModelId\\"

    @Volatile var focusAssistOverrideForTest: Boolean? = null
    @Volatile var winRtSenderOverrideForTest: ((String) -> Boolean)? = null
    @Volatile private var nativeTransport: WinRtToastTransport? = null
    private val registeredAumids = ConcurrentHashMap.newKeySet<String>()
    private val actionCallbacks = ConcurrentHashMap<String, () -> Unit>()
    private val replyCallbacks = ConcurrentHashMap<String, (String, String) -> Unit>()

    /** Pluggable low-latency WinRT/COM Toast transport (e.g. Rust `omnidesk` sidecar). */
    interface WinRtToastTransport {
        fun sendToastXml(
            toastXml: String,
            appUserModelId: String,
            tag: String,
            group: String,
            suppressPopup: Boolean,
            expirationSeconds: Int?,
        ): Boolean

        fun updateProgress(tag: String, group: String, progress: Double, statusText: String, valueText: String): Boolean
        fun removeToast(tag: String, group: String, appUserModelId: String): Boolean
    }

    /** Registers or clears a native WinRT Toast transport replacing PowerShell spawn overhead. */
    fun setTransport(transport: WinRtToastTransport?) {
        nativeTransport = transport
    }

    private val shell32 by lazy { WindowsFfm.loadLibraryOrNull("shell32") }
    private val shQueryUserNotificationState by lazy {
        shell32?.bind("SHQueryUserNotificationState", FunctionDescriptor.of(JAVA_INT, ADDRESS))
    }

    internal fun isValidAppUserModelId(appUserModelId: String): Boolean {
        val trimmed = appUserModelId.trim()
        return trimmed.isNotEmpty() && !trimmed.contains("..") && !trimmed.contains('\\') && !trimmed.contains('/')
    }

    internal fun aumidRegistryKey(appUserModelId: String): String =
        "$AUMID_REGISTRY_PREFIX${appUserModelId.trim()}"

    /**
     * Registers an AppUserModelID under `HKCU\Software\Classes\AppUserModelId\<appId>` so WinRT toasts
     * deliver reliably for unsigned or per-user Windows 11 desktop builds. Returns `false` off Windows.
     */
    fun registerAppUserModelId(
        appUserModelId: String,
        displayName: String = appUserModelId,
        iconUri: String? = null,
    ): Boolean {
        if (!WindowsFfm.isWindowsOs() || !isValidAppUserModelId(appUserModelId)) return false
        val key = aumidRegistryKey(appUserModelId)
        return runCatching {
            val nameOk = WindowsRegistry.setString(
                WindowsRegistry.Root.CURRENT_USER,
                key,
                "DisplayName",
                displayName.ifBlank { appUserModelId }.take(128),
            )
            val showOk = WindowsRegistry.setDword(
                WindowsRegistry.Root.CURRENT_USER,
                key,
                "ShowInSettings",
                1L,
            )
            val iconOk = if (!iconUri.isNullOrBlank()) {
                WindowsRegistry.setString(WindowsRegistry.Root.CURRENT_USER, key, "IconUri", iconUri.take(512))
            } else {
                true
            }
            (nameOk || showOk) && iconOk
        }.onSuccess { ok ->
            if (ok) registeredAumids.add(appUserModelId.trim())
        }.getOrDefault(false)
    }

    fun ensureAppUserModelIdRegistered(
        appUserModelId: String,
        displayName: String = appUserModelId,
        iconUri: String? = null,
    ): Boolean {
        val id = appUserModelId.trim()
        if (!isValidAppUserModelId(id)) return false
        if (id in registeredAumids) return true
        return registerAppUserModelId(id, displayName, iconUri)
    }

    /** Invokes and clears an optional action callback registered for [notificationKey]. */
    fun dispatchAction(notificationKey: String): Boolean {
        val callback = actionCallbacks.remove(notificationKey) ?: return false
        callback()
        return true
    }

    /** Registers a callback invoked when a WinRT Toast delivers an action ID and optional inline reply text. */
    fun registerReplyCallback(notificationKey: String, callback: (actionId: String, replyText: String) -> Unit) {
        if (notificationKey.isNotBlank()) replyCallbacks[notificationKey] = callback
    }

    /** Dispatches an Action Center button or inline-reply activation to its registered handler. */
    fun dispatchActionWithReply(notificationKey: String, actionId: String, replyText: String = ""): Boolean {
        val cb = replyCallbacks[notificationKey]
        if (cb != null) {
            cb(actionId, replyText)
            return true
        }
        return dispatchAction(notificationKey)
    }

    /** Builds a WinRT data-bound progress toast XML payload suitable for live updates. */
    fun buildProgressToastXml(title: String, statusText: String, progress: Double, urlScheme: String = "faserf-app"): String {
        val pct = progress.coerceIn(0.0, 1.0)
        val pctStr = "${(pct * 100).toInt()}%"
        return """<toast launch="${escapeXml(urlScheme)}://downloads"><visual><binding template="ToastGeneric"><text>${escapeXml(title.take(120))}</text><progress value="$pct" valueStringOverride="${escapeXml(pctStr)}" status="${escapeXml(statusText.take(80))}"/></binding></visual></toast>"""
    }

    /** Shows or updates a live progress toast (uses [nativeTransport] when present). */
    fun showProgressToast(
        tag: String,
        group: String,
        title: String,
        statusText: String,
        progress: Double,
        appUserModelId: String = "FaserF.DesktopApp",
        appLabel: String = "FaserF Desktop",
    ): Boolean {
        val xml = buildProgressToastXml(title, statusText, progress)
        if (!WindowsFfm.isWindowsOs()) {
            return winRtSenderOverrideForTest?.invoke(xml) ?: (nativeTransport?.sendToastXml(xml, appUserModelId, tag, group, true, null) ?: true)
        }
        return winRtSenderOverrideForTest?.invoke(xml)
            ?: nativeTransport?.sendToastXml(xml, appUserModelId, tag, group, true, null)
            ?: run {
                ensureAppUserModelIdRegistered(appUserModelId, appLabel)
                sendWinRtToast(xml, appUserModelId, tag, group, suppressPopup = true)
            }
    }

    /** Pushes an in-place progress update to an active toast via [nativeTransport]. */
    fun updateProgressToast(
        tag: String,
        group: String,
        progress: Double,
        statusText: String,
        valueText: String = "${(progress.coerceIn(0.0, 1.0) * 100).toInt()}%",
    ): Boolean = nativeTransport?.updateProgress(tag, group, progress.coerceIn(0.0, 1.0), statusText, valueText) ?: false

    fun queryFocusAssistBusy(): Boolean {
        focusAssistOverrideForTest?.let { return it }
        if (!WindowsFfm.isWindowsOs()) return false
        val fn = shQueryUserNotificationState ?: return false
        return runCatching {
            Arena.ofConfined().use { arena ->
                val state = arena.allocate(JAVA_INT)
                val hr = fn.invokeExact(state) as Int
                if (hr != 0) return@use false
                val v = state.get(JAVA_INT, 0L)
                v == QUNS_BUSY ||
                    v == QUNS_RUNNING_D3D_FULL_SCREEN ||
                    v == QUNS_PRESENTATION_MODE ||
                    v == QUNS_QUIET_TIME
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
        actionLabel: String? = null,
    ): String {
        val safeTitle = escapeXml(title.take(120))
        val safeBody = escapeXml(body.take(320))
        val safeApp = escapeXml(appLabel.take(64))
        val safeScheme = escapeXml(urlScheme)
        val safeLaunch = escapeXml(launchPath)
        val encKey = escapeXml(URLEncoder.encode(notificationKey, Charsets.UTF_8))
        val safeActionLabel = actionLabel?.takeIf { it.isNotBlank() }?.let { escapeXml(it.take(40)) }
        val actionsBlock = buildString {
            if (notificationKey.isNotBlank() || safeActionLabel != null) {
                append("<actions>")
                if (safeActionLabel != null) {
                    append("""<action content="$safeActionLabel" activationType="protocol" arguments="$safeScheme://notif/action?key=$encKey"/>""")
                }
                if (notificationKey.isNotBlank()) {
                    if (hasInlineReply) {
                        append("""<input id="replyText" type="text" placeHolderContent="Reply..."/>""")
                        append("""<action content="Reply" activationType="protocol" arguments="$safeScheme://notif/reply?key=$encKey"/>""")
                    }
                    append("""<action content="Dismiss" activationType="protocol" arguments="$safeScheme://notif/dismiss?key=$encKey"/>""")
                }
                append("</actions>")
            }
        }
        return """<toast launch="$safeScheme://$safeLaunch"><visual><binding template="ToastGeneric"><text>$safeTitle</text><text>$safeBody</text><text placement="attribution">$safeApp</text></binding></visual>$actionsBlock</toast>"""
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
        val safeScheme = escapeXml(urlScheme)
        val encKey = escapeXml(URLEncoder.encode(envelope.effectiveId, Charsets.UTF_8))
        val safeTitle = escapeXml(envelope.title.ifBlank { envelope.badge }.take(120))
        val safeBody = escapeXml(envelope.message.take(320))
        val safeAttr = escapeXml((win?.attribution?.ifBlank { appLabel } ?: appLabel).take(64))
        val heroUrl = win?.heroImageUrl?.ifBlank { envelope.mediaUrl } ?: envelope.mediaUrl
        val logoUrl = win?.appLogoUrl.orEmpty()
        val progress = envelope.liveCard?.progress ?: envelope.androidExtras?.progress
        val headerId = envelope.threadId.ifBlank { envelope.topic }
        val hasReply = envelope.actions.any { it.isInlineReply }

        return buildString {
            append("""<toast launch="$safeScheme://notifications?id=$encKey"$scenarioAttr>""")
            if (headerId.isNotBlank()) {
                append("""<header id="${escapeXml(headerId.take(48))}" title="${escapeXml(envelope.topic.replaceFirstChar(Char::titlecase))}" arguments="$safeScheme://notifications?topic=${escapeXml(envelope.topic)}"/>""")
            }
            append("""<visual><binding template="ToastGeneric">""")
            append("<text>$safeTitle</text><text>$safeBody</text>")
            append("""<text placement="attribution">$safeAttr</text>""")
            if (isHttpUrl(heroUrl)) append("""<image placement="hero" src="${escapeXml(heroUrl)}"/>""")
            if (isHttpUrl(logoUrl)) append("""<image placement="appLogoOverride" hint-crop="circle" src="${escapeXml(logoUrl)}"/>""")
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
                val encAct = escapeXml(URLEncoder.encode(act.id, Charsets.UTF_8))
                append("""<action content="${escapeXml(act.label.take(40))}" activationType="protocol" arguments="$safeScheme://notif/action?key=$encKey&amp;action=$encAct"/>""")
            }
            append("""<action content="Dismiss" activationType="protocol" arguments="$safeScheme://notif/dismiss?key=$encKey"/>""")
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
            winRtSenderOverrideForTest?.invoke(xml)
                ?: nativeTransport?.sendToastXml(
                    xml,
                    appUserModelId,
                    tag,
                    group,
                    envelope.windowsExtras?.suppressPopup == true || envelope.isSilentHud,
                    envelope.durationSeconds.takeIf { it > 0 && envelope.androidExtras?.sticky != true },
                )
                ?: run {
                    ensureAppUserModelIdRegistered(appUserModelId, appLabel)
                    sendWinRtToast(
                        toastXml = xml,
                        appUserModelId = appUserModelId,
                        tag = tag,
                        group = group,
                        suppressPopup = envelope.windowsExtras?.suppressPopup == true || envelope.isSilentHud,
                        expirationSeconds = envelope.durationSeconds.takeIf { it > 0 && envelope.androidExtras?.sticky != true },
                    )
                }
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
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
        fallbackTrayNotify: (String, String) -> Unit = { _, _ -> },
    ): Boolean {
        if (shouldSuppress(pkg = pkg, mutedApps = mutedApps, respectFocusAssist = respectFocusAssist)) return false
        if (notificationKey.isNotBlank() && onAction != null) {
            actionCallbacks[notificationKey] = onAction
        }
        val xml = buildToastXml(title, body, notificationKey, hasInlineReply, appLabel, urlScheme, actionLabel = actionLabel)
        if (!WindowsFfm.isWindowsOs()) {
            fallbackTrayNotify(title, body)
            return true
        }
        val sent = runCatching {
            winRtSenderOverrideForTest?.invoke(xml) ?: run {
                ensureAppUserModelIdRegistered(appUserModelId, appLabel)
                sendWinRtToast(xml, appUserModelId)
            }
        }.getOrDefault(false)
        if (!sent) fallbackTrayNotify(title, body)
        return true
    }

    fun removeToast(tag: String, group: String, appUserModelId: String = "FaserF.DesktopApp"): Boolean {
        if (!WindowsFfm.isWindowsOs()) return nativeTransport?.removeToast(tag, group, appUserModelId) ?: true
        nativeTransport?.let { return it.removeToast(tag, group, appUserModelId) }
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

    private fun isHttpUrl(url: String): Boolean =
        url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

    fun escapeXml(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            val code = ch.code
            if (code in 0x00..0x08 || code == 0x0B || code == 0x0C || code in 0x0E..0x1F) continue
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }
}
