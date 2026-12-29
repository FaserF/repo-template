// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.platform

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.Surface
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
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

    /**
     * Hints LTPO 1–120 Hz displays to ramp up to 120 Hz during spring/gesture animations.
     * Uses `View.setRequestedFrameRate(float)` (API 35+) safely via reflection for SDK portability.
     */
    fun requestHighRefreshSpringBurst(view: View?, targetFps: Float = 120f): Boolean {
        if (view == null || Build.VERSION.SDK_INT < 35) return false
        return runCatching {
            val method = view.javaClass.getMethod("setRequestedFrameRate", Float::class.javaPrimitiveType)
            method.invoke(view, targetFps.coerceIn(60f, 120f))
            true
        }.getOrDefault(false)
    }

    /**
     * Hints LTPO displays to lock down to cinema cadence (`24f` / `23.976f`) for video playback surfaces,
     * saving display power on Pixel 10 Pro and OLED TVs.
     */
    fun requestCinemaFrameRate(surface: Surface?, fps: Float = 24f): Boolean {
        if (surface == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !surface.isValid) return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                surface.setFrameRate(
                    fps.coerceIn(1f, 120f),
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                    Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS,
                )
            } else {
                surface.setFrameRate(
                    fps.coerceIn(1f, 120f),
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                )
            }
            true
        }.getOrDefault(false)
    }

    /**
     * Enables Ultra HDR / wide-gamut HDR window color mode when the attached display supports HDR.
     */
    fun enableUltraHdrIfSupported(window: Window?): Boolean {
        if (window == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return runCatching {
            val isHdr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                window.context.resources.configuration.isScreenHdr
            } else {
                window.windowManager?.defaultDisplay?.isHdr == true
            }
            if (!isHdr) return false
            window.colorMode = ActivityInfo.COLOR_MODE_HDR
            true
        }.getOrDefault(false)
    }

    /**
     * Android 17 mandatory large-screen adaptivity: only lock landscape on true TV hardware;
     * phones, tablets, foldables, App Bubbles, and desktop freeform windows stay adaptive.
     */
    fun applyAdaptiveOrientation(activity: Activity, isTvHardware: Boolean) {
        val target = if (isTvHardware) {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        runCatching { activity.requestedOrientation = target }
    }

    /** Detects Android 15–18 desktop windowing / freeform mode. */
    fun isDesktopWindowingMode(context: Context): Boolean {
        val cfg = context.resources.configuration
        return (cfg.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_DESK
    }

    /** Checks low-RAM / cgroup v2 soft memory budget hints (Android 17/18). */
    fun isLowRamOrCgroupConstrained(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        if (am.isLowRamDevice) return true
        return runCatching {
            val mem = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mem)
            mem.lowMemory || (mem.totalMem > 0L && mem.availMem.toFloat() / mem.totalMem.toFloat() < 0.14f)
        }.getOrDefault(false)
    }

    /**
     * Registers a non-consuming system navigation observer callback on API 36/37+
     * (`OnBackInvokedDispatcher.PRIORITY_SYSTEM_NAVIGATION_OBSERVER`) via reflection so apps
     * can persist state or emit telemetry on OS Back-to-Home without blocking predictive back.
     */
    fun registerSystemBackObserver(
        activity: Activity,
        onSystemBackObserved: () -> Unit,
    ): AutoCloseable {
        if (Build.VERSION.SDK_INT < 36) return AutoCloseable {}
        return runCatching {
            val dispatcher: OnBackInvokedDispatcher = activity.onBackInvokedDispatcher
            val priorityField = dispatcher.javaClass.fields.firstOrNull { it.name == "PRIORITY_SYSTEM_NAVIGATION_OBSERVER" }
                ?: OnBackInvokedDispatcher::class.java.getField("PRIORITY_SYSTEM_NAVIGATION_OBSERVER")
            val priority = priorityField.getInt(null)
            val callback = OnBackInvokedCallback { onSystemBackObserved() }
            dispatcher.registerOnBackInvokedCallback(priority, callback)
            AutoCloseable {
                runCatching { dispatcher.unregisterOnBackInvokedCallback(callback) }
            }
        }.getOrElse { AutoCloseable {} }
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
