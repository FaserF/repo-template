// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.LocusIdCompat
import androidx.core.graphics.drawable.IconCompat

/**
 * Builds branded per-Virtual-App notifications with:
 * - Dedicated `NotificationChannel` (`vapp_<id>`) & grouping (`vapp_group_<id>`)
 * - Branded monochrome small icon, adaptive large icon, accent color, and sub-text
 * - `LocusIdCompat` (`locus:vapp_<id>`) for Android 11–18 context intelligence
 * - Deduplicated `PendingIntent` targeting the standalone Virtual App host (`faserf-vapp://<id>`)
 * - Android 16–18 Promoted Live Updates (`ProgressStyle`) & Bubbles support
 */
data class VirtualAppNotificationPayload(
    val appId: String,
    val title: String,
    val body: String,
    val appTitle: String = VirtualAppNotificationRegistry.specFor(appId)?.titleEn ?: appId,
    val smallIconRes: Int = 0,
    val largeIcon: Bitmap? = null,
    val accentColorArgb: Int = VirtualAppNotificationRegistry.specFor(appId)?.accentColorArgb ?: 0xFF0F172A.toInt(),
    val sectionId: String? = null,
    val deepLinkUri: String? = null,
    val ongoing: Boolean = false,
    val progress: Int? = null,
    val progressMax: Int = 100,
    val shortCriticalText: String? = null,
    val bubble: Boolean = false,
    val number: Int? = null,
)

object VirtualAppNotificationBuilder {
    const val GROUP_PREFIX = "vapp_group_"
    const val LOCUS_PREFIX = "locus:vapp_"

    fun groupKeyFor(appId: String): String = "$GROUP_PREFIX${appId.trim().lowercase()}"

    fun locusIdFor(appId: String): String = "$LOCUS_PREFIX${appId.trim().lowercase()}"

    /** Builds a deep-link PendingIntent targeting the standalone Virtual App host activity. */
    fun buildContentPendingIntent(
        context: Context,
        hostActivityClass: Class<*>,
        payload: VirtualAppNotificationPayload,
        requestCode: Int = payload.appId.hashCode(),
    ): PendingIntent {
        val cleanId = payload.appId.trim().lowercase()
        val intent = Intent(context, hostActivityClass).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("faserf-vapp://$cleanId")
            putExtra("faserf.vapp.surface", cleanId)
            if (!payload.sectionId.isNullOrBlank()) putExtra("faserf.vapp.section", payload.sectionId)
            if (!payload.deepLinkUri.isNullOrBlank()) putExtra("faserf.vapp.deeplink", payload.deepLinkUri)
            addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(context, requestCode, intent, flags)
    }

    /**
     * Builds a branded `Notification` for a Virtual App, automatically upgrading to native
     * Android 16–18 `ProgressStyle` Live Updates when requested and supported.
     */
    fun build(
        context: Context,
        payload: VirtualAppNotificationPayload,
        contentIntent: PendingIntent? = null,
        bubbleIntent: PendingIntent? = null,
    ): Notification {
        val spec = VirtualAppNotificationRegistry.specFor(payload.appId)
        val channelId = spec?.channelId ?: VirtualAppNotificationRegistry.channelIdFor(payload.appId)
        val supportsLive = spec?.supportsLiveUpdates == true
        val supportsBubble = spec?.supportsBubbles == true

        val resolvedSmallIcon = if (payload.smallIconRes != 0) payload.smallIconRes else Android18StyleBuilder.resolveDefaultSmallIcon(context)
        if (supportsLive && payload.progress != null && Build.VERSION.SDK_INT >= 36) {
            val req = RichNotificationRequest(
                channelId = channelId,
                notificationId = payload.appId.hashCode(),
                title = payload.title,
                body = payload.body,
                ongoing = payload.ongoing,
                contentIntent = contentIntent,
                groupKey = groupKeyFor(payload.appId),
                groupSummaryTitle = payload.appTitle,
                subText = payload.appTitle,
                smallIconRes = resolvedSmallIcon,
                accentColorArgb = payload.accentColorArgb,
                progress = payload.progress,
                progressMax = payload.progressMax,
                promotedShortText = payload.shortCriticalText.orEmpty(),
            )
            val meta = LiveUpdateMetadata(
                isPromoted = Android18StyleBuilder.canPostPromotedLiveUpdates(context),
                shortCriticalText = payload.shortCriticalText?.take(12) ?: "${payload.progress}%",
                clampedProgress = payload.progress.coerceIn(0, payload.progressMax),
                totalSegmentLength = payload.progressMax.coerceAtLeast(1),
            )
            val nativeLive = Android18StyleBuilder.buildNativeProgressNotification(
                context = context,
                channelId = channelId,
                req = req,
                meta = meta,
                smallIconRes = resolvedSmallIcon,
            )
            if (nativeLive != null) return nativeLive
        }

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(resolvedSmallIcon)
            .setContentTitle(payload.title)
            .setContentText(payload.body)
            .setSubText(payload.appTitle)
            .setColor(payload.accentColorArgb)
            .setGroup(groupKeyFor(payload.appId))
            .setLocusId(LocusIdCompat(locusIdFor(payload.appId)))
            .setAutoCancel(!payload.ongoing)
            .setOngoing(payload.ongoing)
            .setOnlyAlertOnce(payload.ongoing)
            .setBadgeIconType(NotificationCompat.BADGE_ICON_SMALL)

        if (contentIntent != null) builder.setContentIntent(contentIntent)
        if (payload.largeIcon != null) builder.setLargeIcon(payload.largeIcon)
        if (payload.number != null && payload.number > 0) builder.setNumber(payload.number)
        if (payload.progress != null) {
            builder.setProgress(payload.progressMax.coerceAtLeast(1), payload.progress.coerceIn(0, payload.progressMax), false)
        }
        if (supportsBubble && payload.bubble && bubbleIntent != null) {
            val bubbleIcon = if (payload.largeIcon != null) {
                IconCompat.createWithBitmap(payload.largeIcon)
            } else {
                IconCompat.createWithResource(context, resolvedSmallIcon)
            }
            Android18StyleBuilder.applyBubble(
                builder = builder,
                context = context,
                req = RichNotificationRequest(
                    channelId = channelId,
                    notificationId = payload.appId.hashCode(),
                    title = payload.title,
                    body = payload.body,
                    bubble = true,
                    shortcutId = "faserf_vapp_${payload.appId}",
                ),
                bubbleIntent = bubbleIntent,
                bubbleIcon = bubbleIcon,
            )
        }
        return builder.build()
    }
}
