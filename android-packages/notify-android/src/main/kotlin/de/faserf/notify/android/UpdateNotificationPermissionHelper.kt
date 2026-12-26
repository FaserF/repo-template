// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/** Escalation step for Android 13+ runtime `POST_NOTIFICATIONS` requests. */
enum class NotificationPermissionStep {
    GRANTED,
    SUPPRESSED,
    REQUEST_SYSTEM,
    SHOW_RATIONALE,
    OPEN_SETTINGS,
}

/**
 * Clean-room 3-step `POST_NOTIFICATIONS` permission helper:
 * 1. First ask -> OS system prompt.
 * 2. Denied once -> explain why update alerts matter, then re-request.
 * 3. Permanently denied -> deep-link into per-app notification settings.
 * Users can suppress the rationale/settings prompts permanently.
 */
object UpdateNotificationPermissionHelper {
    private const val PREFS_NAME = "faserf_notify_perm"
    private const val KEY_ASKED = "post_notifications_asked"
    private const val KEY_DISMISSED = "post_notifications_dismissed"
    const val DEFAULT_REQUEST_CODE = 0x7F31

    /** Pure JVM-testable state transition resolver. */
    fun resolveStep(
        sdkInt: Int,
        isGranted: Boolean,
        promptDismissed: Boolean,
        alreadyAsked: Boolean,
        shouldShowRationale: Boolean,
    ): NotificationPermissionStep = when {
        sdkInt < 33 || isGranted -> NotificationPermissionStep.GRANTED
        promptDismissed -> NotificationPermissionStep.SUPPRESSED
        !alreadyAsked -> NotificationPermissionStep.REQUEST_SYSTEM
        shouldShowRationale -> NotificationPermissionStep.SHOW_RATIONALE
        else -> NotificationPermissionStep.OPEN_SETTINGS
    }

    fun isGranted(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    fun currentStep(activity: Activity): NotificationPermissionStep {
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val shouldShow = Build.VERSION.SDK_INT >= 33 &&
            ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
        return resolveStep(
            sdkInt = Build.VERSION.SDK_INT,
            isGranted = isGranted(activity),
            promptDismissed = prefs.getBoolean(KEY_DISMISSED, false),
            alreadyAsked = prefs.getBoolean(KEY_ASKED, false),
            shouldShowRationale = shouldShow,
        )
    }

    fun requestSystemPrompt(activity: Activity, requestCode: Int = DEFAULT_REQUEST_CODE) {
        if (Build.VERSION.SDK_INT < 33) return
        activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ASKED, true)
            .apply()
        ActivityCompat.requestPermissions(activity, arrayOf(Manifest.permission.POST_NOTIFICATIONS), requestCode)
    }

    fun dismissPromptsForever(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DISMISSED, true)
            .apply()
    }

    fun openAppNotificationSettings(context: Context): Boolean = runCatching {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    /** Android 16–18 promoted Live Update capability check. */
    fun canPostPromotedNotifications(context: Context): Boolean =
        Android18StyleBuilder.canPostPromotedLiveUpdates(context)

    fun openPromotedNotificationsSettings(context: Context): Boolean = runCatching {
        val action = if (Build.VERSION.SDK_INT >= 36) {
            "android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS"
        } else {
            Settings.ACTION_APP_NOTIFICATION_SETTINGS
        }
        val intent = Intent(action)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrElse { openAppNotificationSettings(context) }
}
