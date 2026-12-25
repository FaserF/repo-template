// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.TriageTier

data class RichNotificationAction(
    val id: String,
    val label: String,
    val payload: String = "",
    val isInlineReply: Boolean = false,
    val replyHint: String = "Reply…",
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
    val promotedShortText: String = "",
    val contentIntent: PendingIntent? = null,
    val actionBroadcastAction: String = ACTION_NOTIFY_BUTTON,
    val actionReceiverPackage: String? = null,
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
 * Publishes rich Tasker + Home Assistant parity notifications across Android 8–18:
 * BigPicture / BigText, up to 3 action buttons, inline RemoteInput reply, group summaries,
 * tags, auto-timeout, vibration patterns, DND-bypass channel routing, and Android 16–18
 * Promoted Live Updates extras.
 */
object RichNotificationDispatcher {
    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    private const val EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText"

    /** Maps a pure-JVM [NotificationEnvelope] into a [RichNotificationRequest]. */
    fun toRequest(
        envelope: NotificationEnvelope,
        notificationId: Int = envelope.effectiveId.hashCode(),
        contentIntent: PendingIntent? = null,
        actionBroadcastAction: String = RichNotificationRequest.ACTION_NOTIFY_BUTTON,
        actionReceiverPackage: String? = null,
    ): RichNotificationRequest {
        val isCritical = envelope.triageTier == TriageTier.CRITICAL
        val isAmbient = envelope.isSilentHud || envelope.triageTier == TriageTier.AMBIENT
        val liveCard = envelope.liveCard
        val mappedActions = envelope.actions.take(3).map { act ->
            RichNotificationAction(
                id = act.id,
                label = act.label,
                payload = act.callbackUrl.ifBlank { act.url },
            )
        }
        return RichNotificationRequest(
            channelId = if (isCritical) FaserfNotificationChannelRegistry.CH_HA_CRITICAL else envelope.channel.ifBlank { FaserfNotificationChannelRegistry.CH_AUTO_ALERTS },
            notificationId = notificationId,
            tag = envelope.replaceTag.ifBlank { null },
            groupKey = envelope.threadId.ifBlank { envelope.topic.ifBlank { null } },
            title = envelope.title.ifBlank { envelope.badge.ifBlank { "Notification" } },
            body = envelope.message,
            bigText = envelope.expandableDetails,
            ongoing = liveCard != null && (liveCard.progress ?: 0) in 0..99,
            silent = isAmbient,
            timeoutMs = if (liveCard == null && envelope.durationSeconds > 0 && !isCritical) envelope.durationSeconds * 1_000L else 0L,
            bypassDnd = isCritical,
            actions = mappedActions,
            progress = liveCard?.progress,
            progressMax = 100,
            promotedShortText = liveCard?.statusText?.take(12).orEmpty(),
            contentIntent = contentIntent,
            actionBroadcastAction = actionBroadcastAction,
            actionReceiverPackage = actionReceiverPackage,
        )
    }

    /** Maps and publishes a pure-JVM [NotificationEnvelope] via [publish]. */
    fun dispatch(
        context: Context,
        envelope: NotificationEnvelope,
        contentIntent: PendingIntent? = null,
        actionBroadcastAction: String = RichNotificationRequest.ACTION_NOTIFY_BUTTON,
        actionReceiverPackage: String? = null,
    ) {
        if (!envelope.postSystemNotification) return
        publish(
            context = context,
            req = toRequest(
                envelope = envelope,
                contentIntent = contentIntent,
                actionBroadcastAction = actionBroadcastAction,
                actionReceiverPackage = actionReceiverPackage,
            ),
        )
    }

    fun publish(context: Context, req: RichNotificationRequest) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channelId = if (req.bypassDnd) {
            FaserfNotificationChannelRegistry.CH_HA_CRITICAL
        } else {
            FaserfNotificationChannelRegistry.ensureCustomChannel(context, req.channelId, req.channelId)
        }

        val isLiveUpdate = req.promotedShortText.isNotBlank() && req.ongoing && Build.VERSION.SDK_INT >= 36
        val extras = Bundle().apply {
            if (isLiveUpdate) {
                putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
                putString(EXTRA_SHORT_CRITICAL_TEXT, req.promotedShortText.take(12))
            }
        }

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(req.title)
            .setContentText(req.body)
            .setOngoing(req.ongoing)
            .setAutoCancel(!req.ongoing)
            .setSilent(req.silent)
            .setOnlyAlertOnce(req.ongoing)
            .addExtras(extras)

        if (req.ongoing && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        }
        if (isLiveUpdate) {
            Api36LiveUpdateCompat.apply(builder, req.progress, req.progressMax, req.promotedShortText)
        }

        if (req.contentIntent != null) builder.setContentIntent(req.contentIntent)
        if (!req.groupKey.isNullOrBlank()) builder.setGroup(req.groupKey)
        if (req.timeoutMs > 0L) builder.setTimeoutAfter(req.timeoutMs)
        if (req.vibrationPattern != null && req.vibrationPattern.isNotEmpty()) builder.setVibrate(req.vibrationPattern)
        if (req.bypassDnd) {
            builder.setPriority(NotificationCompat.PRIORITY_HIGH)
            builder.setCategory(NotificationCompat.CATEGORY_ALARM)
            builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        }

        when {
            req.imageBitmap != null -> builder.setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(req.imageBitmap)
                    .setSummaryText(req.body),
            )
            req.bigText.isNotBlank() -> builder.setStyle(
                NotificationCompat.BigTextStyle().bigText(req.bigText),
            )
        }

        if (req.progress != null) {
            val max = req.progressMax.coerceAtLeast(1)
            builder.setCategory(NotificationCompat.CATEGORY_PROGRESS)
            builder.setProgress(max, req.progress.coerceIn(0, max), false)
        }

        req.actions.take(3).forEachIndexed { idx, act ->
            val intent = Intent(req.actionBroadcastAction).apply {
                req.actionReceiverPackage?.let { setPackage(it) }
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
            val pi = PendingIntent.getBroadcast(context, req.notificationId * 10 + idx, intent, flags)
            val actBuilder = NotificationCompat.Action.Builder(0, act.label, pi)
            if (act.isInlineReply) {
                val remoteInput = RemoteInput.Builder(RichNotificationRequest.EXTRA_REPLY_KEY)
                    .setLabel(act.replyHint)
                    .build()
                actBuilder.addRemoteInput(remoteInput)
            }
            builder.addAction(actBuilder.build())
        }

        if (!req.tag.isNullOrBlank()) {
            nm.notify(req.tag, req.notificationId, builder.build())
        } else {
            nm.notify(req.notificationId, builder.build())
        }
    }

    fun cancel(context: Context, notificationId: Int, tag: String? = null) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (!tag.isNullOrBlank()) nm.cancel(tag, notificationId) else nm.cancel(notificationId)
    }

    /**
     * Demotes an active Android 16/17 Promoted Live Update chip (`live = false`) before cancelling,
     * preventing stale status-bar or One UI Now Bar chips from lingering after completion.
     */
    fun endLiveUpdate(
        context: Context,
        notificationId: Int,
        tag: String? = null,
        finalRequest: RichNotificationRequest? = null,
        cancelAfter: Boolean = true,
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val stillActive = runCatching {
            nm.activeNotifications.any { it.id == notificationId && (tag == null || it.tag == tag) }
        }.getOrDefault(false)
        if (stillActive && finalRequest != null) {
            publish(context, finalRequest.copy(ongoing = false, promotedShortText = "", silent = true))
        }
        if (cancelAfter) cancel(context, notificationId, tag)
    }

    @RequiresApi(36)
    private object Api36LiveUpdateCompat {
        fun apply(
            builder: NotificationCompat.Builder,
            progress: Int?,
            progressMax: Int,
            shortText: String,
        ) {
            // Apply Notification.ProgressStyle reflectively when running on API 36+ devices
            // while remaining safe if a platform variant omits a beta setter.
            runCatching {
                val style = Notification.ProgressStyle()
                val max = progressMax.coerceAtLeast(1)
                if (progress != null) {
                    style.setProgressSegments(listOf(Notification.ProgressStyle.Segment(max)))
                    style.setProgress(progress.coerceIn(0, max))
                } else {
                    style.setProgressIndeterminate(true)
                }
                val nativeBuilder = builder.javaClass
                    .getDeclaredField("mBuilder")
                    .apply { isAccessible = true }
                    .get(builder) as? Notification.Builder
                nativeBuilder?.setStyle(style)
                nativeBuilder?.setShortCriticalText(shortText.take(12))
            }
        }
    }
}
