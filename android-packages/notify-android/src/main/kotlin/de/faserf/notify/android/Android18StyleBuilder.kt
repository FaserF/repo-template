// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.graphics.drawable.IconCompat
import de.faserf.notify.AndroidNotificationExtras
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotificationStyle

/**
 * Android 8–18 Beta 1 style & platform feature builder with zero private `mBuilder` reflection.
 * Handles Promoted Live Updates, ProgressStyle, MessagingStyle, InboxStyle, CallStyle,
 * BigPicture/BigText, Bubbles, Chronometer, GroupSummary, OTP redaction, and TV extender.
 */
object Android18StyleBuilder {
    const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    const val EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText"
    const val EXTRA_SENSITIVE_CONTENT = "android.isSensitiveContent"

    fun isTelevision(context: Context): Boolean {
        val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager ?: return false
        return uiMode.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    fun canPostPromotedLiveUpdates(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return runCatching {
            val m = nm.javaClass.methods.firstOrNull { it.name == "canPostPromotedNotifications" && it.parameterTypes.isEmpty() }
            (m?.invoke(nm) as? Boolean) ?: true
        }.getOrDefault(true)
    }

    fun parseColorOrNull(hex: String?): Int? =
        hex?.trim()?.takeIf { it.startsWith("#") }?.let { runCatching { Color.parseColor(it) }.getOrNull() }

    /** Maps semantic action names to `NotificationCompat.Action.SEMANTIC_ACTION_*`. */
    fun resolveSemanticAction(name: String): Int = when (name.trim().lowercase()) {
        "reply" -> NotificationCompat.Action.SEMANTIC_ACTION_REPLY
        "mark_read", "mark_as_read", "mark_done" -> NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ
        "archive" -> NotificationCompat.Action.SEMANTIC_ACTION_ARCHIVE
        "delete", "dismiss" -> NotificationCompat.Action.SEMANTIC_ACTION_DELETE
        "mute", "snooze" -> NotificationCompat.Action.SEMANTIC_ACTION_MUTE
        "call" -> NotificationCompat.Action.SEMANTIC_ACTION_CALL
        else -> NotificationCompat.Action.SEMANTIC_ACTION_NONE
    }

    /** Formats concise Android 16+ promoted Live Update chip text (`<= maxLen` chars, no trailing punctuation). */
    fun formatLiveChipText(raw: String, maxLen: Int = 7): String =
        raw.trim().replace(Regex("\\s+"), " ").take(maxLen.coerceAtLeast(1)).trimEnd('·', ':', '-', ',', '.')

    fun resolveDefaultSmallIcon(context: Context): Int {
        val res = context.resources
        val pkg = context.packageName
        for (name in arrayOf("ic_stat_cevlon", "ic_stat_notification", "flick_notification", "ic_notification")) {
            val id = res.getIdentifier(name, "drawable", pkg)
            if (id != 0) return id
        }
        return android.R.drawable.ic_dialog_info
    }

    fun resolveGroupSummaryTitle(groupKey: String, explicitTitle: String = "", isGerman: Boolean = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)): String {
        val explicit = explicitTitle.trim()
        if (explicit.isNotEmpty()) return explicit
        val key = groupKey.trim().lowercase()
        return when {
            key == "live_updates:routines" -> if (isGerman) "Automationen" else "Automations"
            key.startsWith("live_updates") -> if (isGerman) "Live-Updates" else "Live Updates"
            key.startsWith("vapp_group_") -> key.removePrefix("vapp_group_").replace('_', ' ').replaceFirstChar { it.titlecase() }
            key == "automation_confirmations" -> if (isGerman) "Automations-Bestätigungen" else "Automation Confirmations"
            key == "ha_alerts" || key == "home_alerts" -> if (isGerman) "Smart-Home-Hinweise" else "Home Alerts"
            key.contains(':') -> key.substringAfter(':').replace('_', ' ').replace('-', ' ').replaceFirstChar { it.titlecase() }
            else -> groupKey.replace('_', ' ').replace('-', ' ').replaceFirstChar { it.titlecase() }
        }
    }

    /** Builds a safe default launch [PendingIntent] targeting the host app when no explicit contentIntent is supplied. */
    fun defaultLaunchPendingIntent(
        context: Context,
        requestCode: Int,
        deepLinkUri: String = "faserf-app://ai-notifications",
    ): PendingIntent? {
        val pm = context.packageManager
        val deepLink = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(deepLinkUri)).apply {
            setPackage(context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val intent = if (runCatching { pm.resolveActivity(deepLink, 0) != null }.getOrDefault(false)) {
            deepLink
        } else {
            pm.getLaunchIntentForPackage(context.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        } ?: return null
        return runCatching {
            PendingIntent.getActivity(
                context,
                requestCode and 0x7FFF_FFFF,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }.getOrNull()
    }

    /** Builds a native Android 16–18 `Notification` with `ProgressStyle` directly (no reflection). */
    fun buildNativeProgressNotification(
        context: Context,
        channelId: String,
        req: RichNotificationRequest,
        meta: LiveUpdateMetadata,
        smallIconRes: Int = 0,
    ): Notification? {
        if (Build.VERSION.SDK_INT < 36) return null
        return runCatching {
            val resolvedIcon = if (smallIconRes != 0) smallIconRes else resolveDefaultSmallIcon(context)
            val nb = Notification.Builder(context, channelId)
                .setSmallIcon(resolvedIcon)
                .setContentTitle(req.title)
                .setContentText(req.body)
                .setOngoing(req.ongoing)
                .setAutoCancel(!req.ongoing)
                .setOnlyAlertOnce(req.ongoing)
                .setColorized(false) // Android 16+ silently rejects promotion if colorized is true.
                .setVisibility(if (req.sensitive) Notification.VISIBILITY_PRIVATE else Notification.VISIBILITY_PUBLIC)
                .setExtras(
                    Bundle().apply {
                        if (meta.isPromoted) {
                            putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
                            putString(EXTRA_SHORT_CRITICAL_TEXT, meta.shortCriticalText)
                        }
                    },
                )
            if (req.subText.isNotBlank()) nb.setSubText(req.subText)
            val resolvedContentIntent = req.contentIntent ?: defaultLaunchPendingIntent(context, req.notificationId)
            if (resolvedContentIntent != null) nb.setContentIntent(resolvedContentIntent)
            if (!req.groupKey.isNullOrBlank() && !meta.isPromoted) nb.setGroup(req.groupKey)
            if (req.timeoutMs > 0L) nb.setTimeoutAfter(req.timeoutMs)
            req.accentColorArgb?.let(nb::setColor)
            if (req.chronometerMs != null) {
                nb.setUsesChronometer(true).setWhen(req.chronometerMs).setShowWhen(true)
                nb.setChronometerCountDown(req.chronometerCountdown)
            } else {
                nb.setWhen(System.currentTimeMillis()).setShowWhen(true)
            }
            val style = Notification.ProgressStyle()
            val segs = req.progressSegments.filter { it.length > 0 }
            if (segs.isNotEmpty()) {
                style.setProgressSegments(
                    segs.map { s ->
                        Notification.ProgressStyle.Segment(s.length).apply {
                            s.colorArgb?.let { runCatching { setColor(it) } }
                        }
                    },
                )
            } else {
                style.setProgressSegments(listOf(Notification.ProgressStyle.Segment(meta.totalSegmentLength)))
            }
            val pts = req.progressPoints.filter { it.position in 0..meta.totalSegmentLength }
            if (pts.isNotEmpty()) {
                style.setProgressPoints(
                    pts.map { p ->
                        Notification.ProgressStyle.Point(p.position).apply {
                            p.colorArgb?.let { runCatching { setColor(it) } }
                        }
                    },
                )
            }
            if (meta.clampedProgress != null && !req.progressIndeterminate) {
                style.setProgress(meta.clampedProgress)
            } else {
                style.setProgressIndeterminate(true)
            }
            if (req.progressTrackerIcon != null) {
                runCatching {
                    val m = style.javaClass.methods.firstOrNull { it.name == "setProgressTrackerIcon" && it.parameterTypes.size == 1 }
                    m?.invoke(style, Icon.createWithBitmap(req.progressTrackerIcon))
                }
            }
            nb.setStyle(style)
            if (meta.isPromoted) {
                nb.setRequestPromotedOngoing(true)
                nb.setShortCriticalText(meta.shortCriticalText)
            }
            val resolvedCategory = req.category.ifBlank { Notification.CATEGORY_PROGRESS }
            nb.setCategory(resolvedCategory)
            req.actions.take(3).forEachIndexed { idx, act ->
                val intent = Intent(req.actionBroadcastAction).apply {
                    val pkg = req.actionReceiverPackage?.takeIf(String::isNotBlank) ?: context.packageName
                    setPackage(pkg)
                    putExtra(RichNotificationRequest.EXTRA_ACTION_ID, act.id)
                    putExtra(RichNotificationRequest.EXTRA_ACTION_PAYLOAD, act.payload)
                    putExtra(RichNotificationRequest.EXTRA_NOTIFICATION_ID, req.notificationId)
                    req.tag?.let { putExtra(RichNotificationRequest.EXTRA_NOTIFICATION_TAG, it) }
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (act.isInlineReply && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        PendingIntent.FLAG_MUTABLE
                    } else {
                        PendingIntent.FLAG_IMMUTABLE
                    }
                val pi = PendingIntent.getBroadcast(
                    context,
                    RichNotificationDispatcher.safeActionRequestCode(req.notificationId, req.tag, act.id, idx),
                    intent,
                    flags,
                )
                val ab = Notification.Action.Builder(null as Icon?, act.label, pi)
                if (act.isInlineReply) {
                    ab.addRemoteInput(
                        android.app.RemoteInput.Builder(RichNotificationRequest.EXTRA_REPLY_KEY)
                            .setLabel(act.replyHint)
                            .build(),
                    )
                }
                nb.addAction(ab.build())
            }
            nb.build()
        }.getOrNull()
    }

    /** Applies non-ProgressStyle styles (`BigPicture`, `BigText`, `Inbox`, `Messaging`, `Call`). */
    fun applyCompatStyle(
        builder: NotificationCompat.Builder,
        req: RichNotificationRequest,
    ) {
        when (req.style) {
            NotificationStyle.MESSAGING -> if (req.messages.isNotEmpty()) {
                val me = Person.Builder().setName("You").build()
                val msgStyle = NotificationCompat.MessagingStyle(me)
                if (req.title.isNotBlank()) msgStyle.setConversationTitle(req.title)
                req.messages.takeLast(12).forEach { m ->
                    val person = if (m.isSelf) me else Person.Builder().setName(m.sender.ifBlank { "Contact" }).build()
                    msgStyle.addMessage(m.text, m.timestampMs.takeIf { it > 0L } ?: System.currentTimeMillis(), person)
                }
                builder.setStyle(msgStyle)
                return
            }
            NotificationStyle.INBOX -> if (req.inboxLines.isNotEmpty()) {
                val inbox = NotificationCompat.InboxStyle().setBigContentTitle(req.title)
                req.inboxLines.take(7).forEach(inbox::addLine)
                builder.setStyle(inbox)
                return
            }
            NotificationStyle.CALL -> if (req.callerName.isNotBlank() && req.contentIntent != null) {
                val caller = Person.Builder().setName(req.callerName).setImportant(true).build()
                builder.setStyle(NotificationCompat.CallStyle.forScreeningCall(caller, req.contentIntent, req.contentIntent))
                builder.setCategory(NotificationCompat.CATEGORY_CALL)
                return
            }
            NotificationStyle.BIG_PICTURE -> if (req.imageBitmap != null) {
                builder.setStyle(
                    NotificationCompat.BigPictureStyle()
                        .bigPicture(req.imageBitmap)
                        .setSummaryText(req.body)
                        .showBigPictureWhenCollapsed(true),
                )
                return
            }
            else -> Unit
        }
        when {
            req.imageBitmap != null -> builder.setStyle(
                NotificationCompat.BigPictureStyle().bigPicture(req.imageBitmap).setSummaryText(req.body),
            )
            req.bigText.isNotBlank() -> builder.setStyle(NotificationCompat.BigTextStyle().bigText(req.bigText))
        }
    }

    /** Attaches Android 11–18 Bubble metadata when requested and shortcut/intent exist. */
    fun applyBubble(
        builder: NotificationCompat.Builder,
        context: Context,
        req: RichNotificationRequest,
        bubbleIntent: PendingIntent?,
        bubbleIcon: IconCompat? = null,
    ) {
        if (!req.bubble || bubbleIntent == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val icon = bubbleIcon ?: IconCompat.createWithResource(context, resolveDefaultSmallIcon(context))
        val meta = NotificationCompat.BubbleMetadata.Builder(bubbleIntent, icon)
            .setDesiredHeight(560)
            .setAutoExpandBubble(false)
            .setSuppressNotification(false)
            .build()
        builder.setBubbleMetadata(meta)
        if (req.shortcutId.isNotBlank()) builder.setShortcutId(req.shortcutId)
    }

    /** Ensures a group summary parent exists so grouped notifications stack properly on Android 7+. */
    fun postGroupSummary(
        context: Context,
        channelId: String,
        groupKey: String,
        title: String,
        summaryText: String = "",
        timeoutMs: Long = 0L,
    ) {
        if (groupKey.isBlank()) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val summaryTitle = resolveGroupSummaryTitle(groupKey, if (title == groupKey) "" else title)
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(resolveDefaultSmallIcon(context))
            .setContentTitle(summaryTitle)
            .setGroup(groupKey)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setAutoCancel(true)
            .setSilent(true)
        if (summaryText.isNotBlank()) builder.setContentText(summaryText)
        defaultLaunchPendingIntent(context, groupKey.hashCode())?.let(builder::setContentIntent)
        if (timeoutMs > 0L) builder.setTimeoutAfter(timeoutMs)
        nm.notify("group:$groupKey", groupKey.hashCode(), builder.build())
    }

    /** Cancels a group summary notification if no non-summary child notifications remain active. */
    fun cancelGroupSummaryIfOrphaned(context: Context, groupKey: String) {
        if (groupKey.isBlank()) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val hasChildren = runCatching {
            nm.activeNotifications.any { sbn ->
                sbn.notification.group == groupKey &&
                    (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0
            }
        }.getOrDefault(false)
        if (!hasChildren) {
            nm.cancel("group:$groupKey", groupKey.hashCode())
        }
    }

    fun applyTvExtender(builder: NotificationCompat.Builder, isTv: Boolean, suppressStock: Boolean) {
        if (!isTv) return
        val ext = NotificationCompat.TvExtender()
            .setChannelId(FaserfNotificationChannelRegistry.CH_HA_ALERTS)
            .setSuppressShowOverApps(suppressStock)
        builder.extend(ext)
    }

    fun extractExtras(envelope: NotificationEnvelope): AndroidNotificationExtras =
        envelope.androidExtras ?: AndroidNotificationExtras()
}
