// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import android.app.Notification
import android.os.Build
import android.service.notification.StatusBarNotification

/**
 * Runtime integrity guard detecting empty/malformed notifications (e.g., blank title/text
 * or empty Android AUTOGROUP_SUMMARY notifications) as structured anomalies.
 */
object FaserfNotificationIntegrityGuard {
    data class IntegrityFinding(
        val anomalyType: String,
        val channelId: String,
        val notificationId: Int,
        val isGroupSummary: Boolean,
        val detail: String,
    )

    fun isContentEmpty(
        title: CharSequence?,
        text: CharSequence?,
        bigText: CharSequence? = null,
        textLinesCount: Int = 0,
        hasCustomView: Boolean = false,
    ): Boolean {
        if (hasCustomView) return false
        val hasTitle = !title.isNullOrBlank()
        val hasBody = !text.isNullOrBlank() || !bigText.isNullOrBlank() || textLinesCount > 0
        return !hasTitle && !hasBody
    }

    @Suppress("DEPRECATION")
    fun inspectNotification(
        notification: Notification,
        channelId: String,
        notificationId: Int,
        anomalyType: String = "empty_live_notification",
    ): IntegrityFinding? {
        val extras = notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)
            ?: extras?.getCharSequence(Notification.EXTRA_TITLE_BIG)
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)
            ?: extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)
        val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)
        val textLines = extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.size ?: 0
        val hasCustomView = notification.contentView != null ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && notification.bigContentView != null)
        if (!isContentEmpty(title, text, bigText, textLines, hasCustomView)) {
            return null
        }
        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val detail = if (isGroupSummary) {
            "Empty group summary notification on channel=$channelId id=$notificationId"
        } else {
            "Empty notification without title/text on channel=$channelId id=$notificationId"
        }
        return IntegrityFinding(
            anomalyType = anomalyType,
            channelId = channelId,
            notificationId = notificationId,
            isGroupSummary = isGroupSummary,
            detail = detail,
        )
    }

    fun validateOutgoing(
        notification: Notification,
        channelId: String,
        notificationId: Int,
        onAnomaly: (IntegrityFinding) -> Unit,
    ): Boolean {
        val finding = inspectNotification(
            notification = notification,
            channelId = channelId,
            notificationId = notificationId,
            anomalyType = "empty_outgoing_notification",
        )
        if (finding != null) {
            onAnomaly(finding)
            return false
        }
        return true
    }

    fun inspectLiveOwnNotification(
        sbn: StatusBarNotification,
        ownPackage: String,
        onAnomaly: (IntegrityFinding) -> Unit,
    ): Boolean {
        if (sbn.packageName != ownPackage) return true
        val channelId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            sbn.notification.channelId.orEmpty()
        } else {
            ""
        }
        val finding = inspectNotification(
            notification = sbn.notification,
            channelId = channelId,
            notificationId = sbn.id,
            anomalyType = "empty_live_notification",
        )
        if (finding != null) {
            onAnomaly(finding)
            return false
        }
        return true
    }
}
