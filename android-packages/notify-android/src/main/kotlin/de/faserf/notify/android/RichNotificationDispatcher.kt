// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import de.faserf.notify.MessagingItem
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotificationStyle
import de.faserf.notify.TriageTier
import de.faserf.notify.escalation.EscalationEngine

data class ProgressSegmentSpec(val length: Int, val colorArgb: Int? = null)
data class ProgressPointSpec(val position: Int, val colorArgb: Int? = null)

data class LiveUpdateMetadata(
    val isPromoted: Boolean,
    val shortCriticalText: String,
    val totalSegmentLength: Int,
    val clampedProgress: Int?,
)

data class RichNotificationAction(
    val id: String,
    val label: String,
    val payload: String = "",
    val isInlineReply: Boolean = false,
    val replyHint: String = "Reply…",
    val semanticAction: String = "",
)

data class RichNotificationRequest(
    val channelId: String = FaserfNotificationChannelRegistry.CH_AUTO_ALERTS,
    val notificationId: Int,
    val tag: String? = null,
    val groupKey: String? = null,
    val title: String,
    val body: String,
    val bigText: String = "",
    val imageBitmap: Bitmap? = null,
    val ongoing: Boolean = false,
    val silent: Boolean = false,
    val timeoutMs: Long = 0L,
    val bypassDnd: Boolean = false,
    val vibrationPattern: LongArray? = null,
    val actions: List<RichNotificationAction> = emptyList(),
    val progress: Int? = null,
    val progressMax: Int = 100,
    val progressIndeterminate: Boolean = false,
    val promotedShortText: String = "",
    val contentIntent: PendingIntent? = null,
    val actionBroadcastAction: String = ACTION_NOTIFY_BUTTON,
    val actionReceiverPackage: String? = null,
    val progressSegments: List<ProgressSegmentSpec> = emptyList(),
    val progressPoints: List<ProgressPointSpec> = emptyList(),
    val progressTrackerIcon: Bitmap? = null,
    val style: NotificationStyle = NotificationStyle.DEFAULT,
    val inboxLines: List<String> = emptyList(),
    val messages: List<MessagingItem> = emptyList(),
    val callerName: String = "",
    val shortcutId: String = "",
    val bubble: Boolean = false,
    val chronometerMs: Long? = null,
    val chronometerCountdown: Boolean = false,
    val colorized: Boolean = false,
    val accentColorArgb: Int? = null,
    val sensitive: Boolean = false,
    val suppressStockTv: Boolean = true,
    val smallIconRes: Int = 0,
    val subText: String = "",
    val groupSummaryTitle: String = "",
    val category: String = "",
) {
    companion object {
        const val ACTION_NOTIFY_BUTTON = "de.faserf.notify.ACTION_BUTTON"
        const val EXTRA_ACTION_ID = "faserf_action_id"
        const val EXTRA_ACTION_PAYLOAD = "faserf_action_payload"
        const val EXTRA_NOTIFICATION_ID = "faserf_notification_id"
        const val EXTRA_NOTIFICATION_TAG = "faserf_notification_tag"
        const val EXTRA_REPLY_KEY = "faserf_inline_reply"
    }
}

/**
 * Publishes rich Android 8–18 Beta 1 notifications cleanly without private `mBuilder` reflection:
 * Promoted Ongoing Live Updates, ProgressStyle, MessagingStyle, InboxStyle, CallStyle,
 * BigPicture/BigText, Bubbles, RemoteInput + semantic actions, GroupSummary, Chronometer,
 * OTP/sensitive redaction, TvExtender, and smart escalation overlay fallback signaling.
 */
object RichNotificationDispatcher {
    /** Overflow-safe, always non-negative PendingIntent requestCode (avoids signed Int wraparound). */
    fun safeActionRequestCode(notificationId: Int, tag: String?, actionId: String, index: Int): Int {
        var h = notificationId
        h = 31 * h + (tag?.hashCode() ?: 0)
        h = 31 * h + actionId.hashCode()
        h = 31 * h + index
        return h and 0x7FFF_FFFF
    }

    /** Returns true when a notification with the given ID/tag is currently posted. */
    fun isNotificationActive(context: Context, notificationId: Int, tag: String? = null): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return runCatching {
            nm.activeNotifications.any { it.id == notificationId && (tag == null || it.tag == tag) }
        }.getOrDefault(false)
    }

    fun buildLiveUpdateMetadata(req: RichNotificationRequest, apiLevel: Int = 36): LiveUpdateMetadata {
        val shortText = Android18StyleBuilder.formatLiveChipText(req.promotedShortText, 7)
        val totalSeg = req.progressSegments.filter { it.length > 0 }.sumOf { it.length }
        val max = if (totalSeg > 0) totalSeg else req.progressMax.coerceAtLeast(1)
        val clamped = req.progress?.coerceIn(0, max)
        val promoted = apiLevel >= 36 &&
            req.ongoing &&
            !req.sensitive &&
            req.title.isNotBlank() &&
            shortText.isNotEmpty()
        return LiveUpdateMetadata(
            isPromoted = promoted,
            shortCriticalText = if (promoted) shortText else "",
            totalSegmentLength = max,
            clampedProgress = clamped,
        )
    }

    /** Returns true when Phone should also render an in-app/system escalation overlay. */
    fun shouldEscalateToPhoneOverlay(envelope: NotificationEnvelope): Boolean =
        EscalationEngine.requiresPhoneOverlay(envelope.escalation, osSupportsPersistentNagging = false)

    fun toRequest(
        envelope: NotificationEnvelope,
        notificationId: Int = envelope.effectiveId.hashCode(),
        contentIntent: PendingIntent? = null,
        actionBroadcastAction: String = RichNotificationRequest.ACTION_NOTIFY_BUTTON,
        actionReceiverPackage: String? = null,
    ): RichNotificationRequest {
        val ext = Android18StyleBuilder.extractExtras(envelope)
        val isCritical = envelope.triageTier == TriageTier.CRITICAL
        val isAmbient = envelope.isSilentHud || envelope.triageTier == TriageTier.AMBIENT
        val liveCard = envelope.liveCard
        val mappedActions = envelope.actions.take(3).map { act ->
            RichNotificationAction(
                id = act.id,
                label = act.label,
                payload = act.callbackData.ifBlank { act.callbackUrl.ifBlank { act.url } },
                isInlineReply = act.isInlineReply,
                replyHint = act.replyHint.ifBlank { ext.replyHint.ifBlank { "Reply…" } },
                semanticAction = act.semanticAction.ifBlank { ext.semanticAction },
            )
        }
        val ch = NotificationChannelRouter.resolveWithCustomPassthrough(envelope)
        val ongoing = ext.sticky || ext.persistent || ext.promotedLiveUpdate || (liveCard != null && (liveCard.progress ?: 0) in 0..99)
        val shortText = ext.shortCriticalText.ifBlank { liveCard?.statusText.orEmpty() }.take(7)
        val prog = ext.progress ?: liveCard?.progress
        return RichNotificationRequest(
            channelId = ch,
            notificationId = notificationId,
            tag = envelope.replaceTag.ifBlank { null },
            groupKey = ext.groupKey.ifBlank { envelope.threadId.ifBlank { envelope.topic.ifBlank { null } } },
            title = envelope.title.ifBlank { envelope.badge.ifBlank { "Notification" } },
            body = envelope.message,
            bigText = envelope.expandableDetails,
            ongoing = ongoing,
            silent = isAmbient,
            timeoutMs = if (!ongoing && envelope.durationSeconds > 0 && !isCritical) envelope.durationSeconds * 1_000L else 0L,
            bypassDnd = isCritical,
            actions = mappedActions,
            progress = prog,
            progressMax = ext.progressMax,
            progressIndeterminate = ext.progressIndeterminate,
            promotedShortText = shortText,
            contentIntent = contentIntent,
            actionBroadcastAction = actionBroadcastAction,
            actionReceiverPackage = actionReceiverPackage,
            progressSegments = ext.progressSegments.map { ProgressSegmentSpec(it.length, Android18StyleBuilder.parseColorOrNull(it.colorHex)) },
            progressPoints = ext.progressPoints.map { ProgressPointSpec(it.position, Android18StyleBuilder.parseColorOrNull(it.colorHex)) },
            style = if (ext.promotedLiveUpdate || prog != null) NotificationStyle.PROGRESS else ext.style,
            inboxLines = ext.inboxLines,
            messages = ext.messages,
            callerName = ext.callerName,
            shortcutId = ext.shortcutId,
            bubble = ext.bubble,
            chronometerMs = ext.chronometerMs,
            chronometerCountdown = ext.chronometerCountdown,
            colorized = ext.colorized,
            accentColorArgb = Android18StyleBuilder.parseColorOrNull(envelope.resolvedAccentHex),
            sensitive = ext.sensitive,
            suppressStockTv = envelope.tvExtras?.suppressStockToast ?: true,
            subText = envelope.badge.trim(),
        )
    }

    fun dispatch(
        context: Context,
        envelope: NotificationEnvelope,
        contentIntent: PendingIntent? = null,
        actionBroadcastAction: String = RichNotificationRequest.ACTION_NOTIFY_BUTTON,
        actionReceiverPackage: String? = null,
    ) {
        if (envelope.clearNotification || envelope.dismissId.isNotBlank()) {
            val targetId = envelope.dismissId.ifBlank { envelope.effectiveId }
            cancel(context, targetId.hashCode(), envelope.replaceTag.ifBlank { null })
            if (envelope.clearNotification) return
        }
        if (!envelope.postSystemNotification) return
        publish(
            context = context,
            req = toRequest(envelope, envelope.effectiveId.hashCode(), contentIntent, actionBroadcastAction, actionReceiverPackage),
        )
    }

    fun publish(context: Context, req: RichNotificationRequest) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channelId = if (req.bypassDnd) {
            FaserfNotificationChannelRegistry.CH_HA_CRITICAL
        } else {
            FaserfNotificationChannelRegistry.ensureChannel(context, req.channelId)
        }
        val canPromote = Android18StyleBuilder.canPostPromotedLiveUpdates(context)
        val meta = buildLiveUpdateMetadata(req, if (canPromote) Build.VERSION.SDK_INT else 35)
        val smallIcon = if (req.smallIconRes != 0) req.smallIconRes else Android18StyleBuilder.resolveDefaultSmallIcon(context)
        val summaryTitle = Android18StyleBuilder.resolveGroupSummaryTitle(req.groupKey.orEmpty(), req.groupSummaryTitle)
        val shouldUseNativeProgress = Build.VERSION.SDK_INT >= 36 &&
            req.imageBitmap == null &&
            (req.style == NotificationStyle.PROGRESS || (meta.isPromoted && (req.progress != null || req.progressIndeterminate)))
        if (shouldUseNativeProgress) {
            val native = Android18StyleBuilder.buildNativeProgressNotification(context, channelId, req, meta, smallIcon)
            if (native != null) {
                if (!req.tag.isNullOrBlank()) nm.notify(req.tag, req.notificationId, native) else nm.notify(req.notificationId, native)
                // Do not wrap promoted Live Updates in a group summary; Pixel AOD/chip promotion can be suppressed.
                if (!meta.isPromoted && !req.groupKey.isNullOrBlank()) {
                    Android18StyleBuilder.postGroupSummary(context, channelId, req.groupKey, summaryTitle, req.title, req.timeoutMs)
                }
                return
            }
        }
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(smallIcon)
            .setContentTitle(req.title)
            .setContentText(req.body)
            .setOngoing(req.ongoing)
            .setAutoCancel(!req.ongoing)
            .setSilent(req.silent)
            .setOnlyAlertOnce(req.ongoing)
            .setColorized(req.colorized)
            .addExtras(
                Bundle().apply {
                    if (meta.isPromoted) {
                        putBoolean(Android18StyleBuilder.EXTRA_REQUEST_PROMOTED_ONGOING, true)
                        putString(Android18StyleBuilder.EXTRA_SHORT_CRITICAL_TEXT, meta.shortCriticalText)
                    }
                    if (req.sensitive) putBoolean(Android18StyleBuilder.EXTRA_SENSITIVE_CONTENT, true)
                },
            )
        req.accentColorArgb?.let(builder::setColor)
        if (req.subText.isNotBlank()) builder.setSubText(req.subText)
        if (req.sensitive) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        } else if (req.ongoing || meta.isPromoted) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        }
        if (req.ongoing && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        }
        if (req.chronometerMs != null) {
            builder.setUsesChronometer(true).setWhen(req.chronometerMs).setShowWhen(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) builder.setChronometerCountDown(req.chronometerCountdown)
        }
        val resolvedContentIntent = req.contentIntent ?: Android18StyleBuilder.defaultLaunchPendingIntent(context, req.notificationId)
        if (resolvedContentIntent != null) builder.setContentIntent(resolvedContentIntent)
        if (!req.groupKey.isNullOrBlank()) builder.setGroup(req.groupKey)
        if (req.timeoutMs > 0L) builder.setTimeoutAfter(req.timeoutMs)
        if (req.vibrationPattern != null && req.vibrationPattern.isNotEmpty()) builder.setVibrate(req.vibrationPattern)
        if (req.bypassDnd) {
            builder.setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_ALARM).setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        } else if (!req.silent && !Android18StyleBuilder.isTelevision(context) &&
            (req.channelId.startsWith("wellbeing") || req.channelId == "eye_care" || req.actions.isNotEmpty())
        ) {
            builder.setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_REMINDER)
        }
        if (req.style != NotificationStyle.PROGRESS) Android18StyleBuilder.applyCompatStyle(builder, req)
        if (req.progress != null || req.progressIndeterminate) {
            builder.setCategory(NotificationCompat.CATEGORY_PROGRESS)
            builder.setProgress(req.progressMax.coerceAtLeast(1), (req.progress ?: 0).coerceIn(0, req.progressMax.coerceAtLeast(1)), req.progressIndeterminate)
        }
        Android18StyleBuilder.applyBubble(builder, context, req, resolvedContentIntent)
        Android18StyleBuilder.applyTvExtender(builder, Android18StyleBuilder.isTelevision(context), req.suppressStockTv)
        req.actions.take(3).forEachIndexed { idx, act ->
            val requestCode = safeActionRequestCode(req.notificationId, req.tag, act.id, idx)
            val directActivityIntent = resolveDirectActivityIntent(context, act, req)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (act.isInlineReply && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE
            val pi = if (directActivityIntent != null) {
                PendingIntent.getActivity(context, requestCode, directActivityIntent, flags)
            } else {
                val intent = Intent(req.actionBroadcastAction).apply {
                    val pkg = req.actionReceiverPackage?.takeIf(String::isNotBlank) ?: context.packageName
                    setPackage(pkg)
                    putExtra(RichNotificationRequest.EXTRA_ACTION_ID, act.id)
                    putExtra(RichNotificationRequest.EXTRA_ACTION_PAYLOAD, act.payload)
                    putExtra(RichNotificationRequest.EXTRA_NOTIFICATION_ID, req.notificationId)
                    req.tag?.let { putExtra(RichNotificationRequest.EXTRA_NOTIFICATION_TAG, it) }
                }
                PendingIntent.getBroadcast(context, requestCode, intent, flags)
            }
            val ab = NotificationCompat.Action.Builder(0, act.label, pi)
                .setSemanticAction(Android18StyleBuilder.resolveSemanticAction(act.semanticAction))
            if (act.isInlineReply) {
                ab.addRemoteInput(RemoteInput.Builder(RichNotificationRequest.EXTRA_REPLY_KEY).setLabel(act.replyHint).build())
            }
            builder.addAction(ab.build())
        }
        if (!req.tag.isNullOrBlank()) nm.notify(req.tag, req.notificationId, builder.build()) else nm.notify(req.notificationId, builder.build())
        if (!meta.isPromoted && !req.groupKey.isNullOrBlank()) {
            Android18StyleBuilder.postGroupSummary(context, channelId, req.groupKey, summaryTitle, req.title, req.timeoutMs)
        }
    }

    /**
     * Resolves navigable notification action buttons straight to Activity intents so
     * Android 12+ notification trampoline restrictions never silently block taps.
     */
    internal fun resolveDirectActivityIntent(
        context: Context,
        act: RichNotificationAction,
        req: RichNotificationRequest,
    ): Intent? {
        if (act.isInlineReply) return null
        val uriString = when {
            act.id == "auto:open_routines" -> "faserf-app://routines"
            act.payload.startsWith("faserf://", true) ||
                act.payload.startsWith("faserf-app://", true) ||
                act.payload.startsWith("cevlon://", true) ||
                act.payload.startsWith("smarthome-launcher://", true) ||
                act.payload.startsWith("homeassistant://", true) ||
                act.payload.startsWith("http://", true) ||
                act.payload.startsWith("https://", true) -> act.payload.trim()
            else -> return null
        }
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        val isHttp = uriString.startsWith("http://", true) || uriString.startsWith("https://", true)
        return Intent(Intent.ACTION_VIEW, uri).apply {
            if (!isHttp) {
                setPackage(req.actionReceiverPackage?.takeIf(String::isNotBlank) ?: context.packageName)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(RichNotificationRequest.EXTRA_ACTION_ID, act.id)
            putExtra(RichNotificationRequest.EXTRA_NOTIFICATION_ID, req.notificationId)
            req.tag?.let { putExtra(RichNotificationRequest.EXTRA_NOTIFICATION_TAG, it) }
        }
    }

    fun cancel(context: Context, notificationId: Int, tag: String? = null) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val groupKey = runCatching {
            nm.activeNotifications.firstOrNull { it.id == notificationId && (tag == null || it.tag == tag) }?.notification?.group
        }.getOrNull()
        if (!tag.isNullOrBlank()) nm.cancel(tag, notificationId) else nm.cancel(notificationId)
        if (!groupKey.isNullOrBlank()) Android18StyleBuilder.cancelGroupSummaryIfOrphaned(context, groupKey)
    }

    fun endLiveUpdate(
        context: Context,
        notificationId: Int,
        tag: String? = null,
        finalRequest: RichNotificationRequest? = null,
        cancelAfter: Boolean = true,
        forceFinalIfMissing: Boolean = false,
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val stillActive = runCatching { nm.activeNotifications.any { it.id == notificationId && (tag == null || it.tag == tag) } }.getOrDefault(false)
        if (finalRequest != null && (stillActive || forceFinalIfMissing || !cancelAfter)) {
            val safeBody = finalRequest.body.ifBlank { finalRequest.title }
            publish(context, finalRequest.copy(body = safeBody, ongoing = false, promotedShortText = "", silent = finalRequest.silent))
        }
        if (cancelAfter) cancel(context, notificationId, tag)
    }
}
