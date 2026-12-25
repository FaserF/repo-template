// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.platform

import android.app.ActivityOptions
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.core.view.HapticFeedbackConstantsCompat

/**
 * Centralized Android 13–18 platform compatibility utilities shared across all FaserF apps:
 * - Real frosted-glass window blur (`Window.setBackgroundBlurRadius`)
 * - Desktop Windowing freeform launch bounds
 * - Clip-reveal launch transitions
 * - Explicit URI read/write grants + `ClipData` (required when targeting Android 18 / API 38)
 * - Native Per-App Language settings intent (`Settings.ACTION_APP_LOCALE_SETTINGS`)
 * - Consistent OEM haptic feedback signature
 */
object Android18PlatformCompat {
    fun applyWindowBlur(window: Window?, radiusPx: Int = 42) {
        if (window == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        runCatching {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.setBackgroundBlurRadius(radiusPx.coerceIn(0, 120))
        }
    }

    fun createFreeformLaunchOptions(context: Context, widthDp: Int = 900, heightDp: Int = 640): Bundle? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
        val dm = context.resources.displayMetrics
        val w = (widthDp * dm.density).toInt().coerceAtMost(dm.widthPixels)
        val h = (heightDp * dm.density).toInt().coerceAtMost(dm.heightPixels)
        val left = ((dm.widthPixels - w) / 2).coerceAtLeast(0)
        val top = ((dm.heightPixels - h) / 2).coerceAtLeast(0)
        return runCatching {
            ActivityOptions.makeBasic()
                .setLaunchBounds(Rect(left, top, left + w, top + h))
                .toBundle()
        }.getOrNull()
    }

    fun createClipRevealOptions(anchor: View?): Bundle? {
        if (anchor == null || anchor.width <= 0 || anchor.height <= 0) return null
        return ActivityOptions.makeClipRevealAnimation(anchor, 0, 0, anchor.width, anchor.height).toBundle()
    }

    /** Android 18 Beta 1 stops granting implicit read/write URI permissions on share/capture intents. */
    fun attachExplicitUriGrant(intent: Intent, uri: Uri, allowWrite: Boolean = false): Intent {
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (allowWrite) intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (intent.clipData == null) {
            intent.clipData = ClipData.newRawUri("shared_uri", uri)
        }
        return intent
    }

    /** Builds the native Android 13–17+ Per-App Language settings intent with clean fallback. */
    fun buildAppLocaleSettingsIntent(packageName: String): Intent {
        val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Settings.ACTION_APP_LOCALE_SETTINGS
        } else {
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        }
        return Intent(action, Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    object OemHaptics {
        fun confirm(view: View) {
            view.performHapticFeedback(HapticFeedbackConstantsCompat.CONFIRM)
        }

        fun reject(view: View) {
            view.performHapticFeedback(HapticFeedbackConstantsCompat.REJECT)
        }

        fun segmentTick(view: View) {
            view.performHapticFeedback(HapticFeedbackConstantsCompat.SEGMENT_TICK)
        }

        fun gestureStart(view: View) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                view.performHapticFeedback(HapticFeedbackConstants.GESTURE_START)
            } else {
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
        }
    }
}
