// SPDX-License-Identifier: MIT
package de.faserf.notify.redroid

import de.faserf.notify.AndroidNotificationExtras
import de.faserf.notify.LiveCardSpec
import de.faserf.notify.MessagingItem
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotificationSource
import de.faserf.notify.NotificationStyle
import de.faserf.notify.NotifyAction
import de.faserf.notify.TriageTier

data class RawOsAction(
    val id: String,
    val label: String,
    val hasRemoteInput: Boolean = false,
    val replyHint: String = "",
    val semanticAction: String = "",
)

data class RawOsNotification(
    val osKey: String,
    val deviceId: String,
    val packageName: String,
    val appName: String,
    val channelId: String = "",
    val groupKey: String = "",
    val title: String = "",
    val text: String = "",
    val bigText: String = "",
    val timestampMs: Long = 0L,
    val importance: Int = 3,
    val ongoing: Boolean = false,
    val clearable: Boolean = true,
    val progress: Int? = null,
    val progressMax: Int = 100,
    val progressIndeterminate: Boolean = false,
    val styleHint: String = "default",
    val mediaUrl: String = "",
    val messages: List<MessagingItem> = emptyList(),
    val actions: List<RawOsAction> = emptyList(),
)

data class RedroidRoundtripCommand(
    val targetDeviceId: String,
    val osKey: String,
    val packageName: String,
    val command: String, // "dismiss" | "action" | "reply"
    val actionId: String = "",
    val replyText: String = "",
)

/**
 * Pure-JVM bidirectional translator between Redroid/Android raw StatusBarNotifications
 * and canonical [NotificationEnvelope] v2 objects with isolated `source = REDROID`.
 */
object RedroidNotificationTranslator {
    fun isRedroidDeviceId(deviceId: String): Boolean {
        val low = deviceId.trim().lowercase()
        return low.contains("redroid") || low.contains("virtual") || low.contains("testbed")
    }

    fun toEnvelope(
        raw: RawOsNotification,
        mutedPackages: Set<String> = emptySet(),
        allowedPackages: Set<String> = emptySet(),
    ): NotificationEnvelope? {
        val pkg = raw.packageName.trim()
        if (mutedPackages.any { it.equals(pkg, ignoreCase = true) }) return null
        if (allowedPackages.isNotEmpty() && allowedPackages.none { it.equals(pkg, ignoreCase = true) }) return null
        val triage = when {
            raw.importance >= 4 -> TriageTier.URGENT
            raw.importance <= 1 -> TriageTier.AMBIENT
            else -> TriageTier.NORMAL
        }
        val style = when {
            raw.messages.isNotEmpty() -> NotificationStyle.MESSAGING
            raw.progress != null || raw.progressIndeterminate -> NotificationStyle.PROGRESS
            raw.mediaUrl.isNotBlank() -> NotificationStyle.BIG_PICTURE
            raw.bigText.isNotBlank() -> NotificationStyle.BIG_TEXT
            else -> NotificationStyle.fromWire(raw.styleHint)
        }
        val pct = if (raw.progress != null && raw.progressMax > 0) {
            ((raw.progress.toDouble() / raw.progressMax) * 100.0).toInt().coerceIn(0, 100)
        } else {
            null
        }
        val mappedActions = raw.actions.map { act ->
            NotifyAction(
                id = "redroid:${act.id}",
                label = act.label,
                callbackData = "${raw.deviceId}|${raw.osKey}|${act.id}",
                isInlineReply = act.hasRemoteInput,
                replyHint = act.replyHint.ifBlank { "Reply..." },
                semanticAction = act.semanticAction,
            )
        }
        val dedup = "redroid:${raw.deviceId}:${raw.packageName}:${raw.osKey}"
        return NotificationEnvelope(
            id = "rd_${raw.osKey.hashCode().toUInt().toString(16)}",
            replaceTag = "rd:${raw.packageName}:${raw.osKey}",
            threadId = raw.groupKey.ifBlank { raw.packageName },
            topic = if (raw.messages.isNotEmpty()) "comms" else "devices",
            title = raw.title.ifBlank { raw.appName.ifBlank { pkg } },
            message = raw.text.ifBlank { raw.bigText },
            badge = "REDROID · ${raw.appName.ifBlank { pkg.substringAfterLast('.') }.uppercase()}",
            triageTier = triage,
            silent = raw.importance <= 1,
            expandableDetails = raw.bigText,
            mediaUrl = raw.mediaUrl,
            channel = "redroid_bridge",
            timestampMs = raw.timestampMs,
            actions = mappedActions,
            liveCard = if (pct != null || raw.ongoing) LiveCardSpec(progress = pct, statusText = if (pct != null) "$pct%" else "LIVE") else null,
            source = NotificationSource.REDROID,
            sourceDeviceId = raw.deviceId,
            sourcePackage = pkg,
            meshDedupKey = dedup,
            originOsKeys = mapOf(raw.deviceId to raw.osKey),
            androidExtras = AndroidNotificationExtras(
                style = style,
                channelId = raw.channelId.ifBlank { "redroid_bridge" },
                groupKey = raw.groupKey.ifBlank { "redroid:$pkg" },
                sticky = !raw.clearable,
                persistent = raw.ongoing,
                progress = raw.progress,
                progressMax = raw.progressMax.coerceAtLeast(1),
                progressIndeterminate = raw.progressIndeterminate,
                messages = raw.messages,
                replyHint = raw.actions.firstOrNull { it.hasRemoteInput }?.replyHint.orEmpty(),
            ),
        )
    }

    fun toRoundtripCommand(
        envelope: NotificationEnvelope,
        command: String,
        actionId: String = "",
        replyText: String = "",
    ): RedroidRoundtripCommand? {
        if (envelope.source != NotificationSource.REDROID) return null
        val targetDevice = envelope.sourceDeviceId.ifBlank { envelope.originOsKeys.keys.firstOrNull().orEmpty() }
        val osKey = envelope.originOsKeys[targetDevice] ?: envelope.originOsKeys.values.firstOrNull().orEmpty()
        if (targetDevice.isBlank() || osKey.isBlank()) return null
        return RedroidRoundtripCommand(
            targetDeviceId = targetDevice,
            osKey = osKey,
            packageName = envelope.sourcePackage,
            command = command.trim().lowercase(),
            actionId = actionId.removePrefix("redroid:"),
            replyText = replyText,
        )
    }
}
