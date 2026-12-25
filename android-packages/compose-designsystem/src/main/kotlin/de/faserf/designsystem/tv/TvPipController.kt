// SPDX-License-Identifier: MIT
package de.faserf.designsystem.tv

import android.app.Activity
import android.app.ActivityManager
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.util.Rational
import android.view.View
import androidx.annotation.RequiresApi

/** Active multitasking PiP path on Android TV / Google TV devices. */
enum class TvPipMode {
    /** Native OS Picture-in-Picture (Google TV 14/16+ with `FEATURE_PICTURE_IN_PICTURE`). */
    NATIVE_SYSTEM_PIP,

    /** D-pad focusable floating corner-PiP dock fallback for Google TV 11–13 or low-RAM OEMs. */
    IN_APP_CORNER_DOCK,
}

/** Dock corner positions for [TvInAppPipHost], cycled clockwise via [next]. */
enum class TvPipCorner {
    TOP_RIGHT,
    BOTTOM_RIGHT,
    BOTTOM_LEFT,
    TOP_LEFT;

    fun next(): TvPipCorner = when (this) {
        TOP_RIGHT -> BOTTOM_RIGHT
        BOTTOM_RIGHT -> BOTTOM_LEFT
        BOTTOM_LEFT -> TOP_LEFT
        TOP_LEFT -> TOP_RIGHT
    }
}

/** Configuration for building Android TV [PictureInPictureParams]. */
data class TvPipConfig(
    val aspectWidth: Int = 16,
    val aspectHeight: Int = 9,
    val autoEnterEnabled: Boolean = true,
    val seamlessResizeEnabled: Boolean = true,
    val title: String = "",
    val isPlaying: Boolean = true,
) {
    fun clampedRational(): Rational {
        val w = aspectWidth.coerceAtLeast(1)
        val h = aspectHeight.coerceAtLeast(1)
        val ratio = w.toFloat() / h.toFloat()
        // Android enforces aspect ratio bounds roughly between 0.4184 and 2.39.
        return when {
            ratio < 0.42f -> Rational(42, 100)
            ratio > 2.38f -> Rational(238, 100)
            else -> Rational(w, h)
        }
    }
}

const val TV_SYSTEM_PIP_MIN_SDK: Int = 34 // Google TV 14+ native system PiP

/**
 * Pure-JVM testable resolver choosing between native System TV PiP and the in-app D-pad corner dock.
 */
fun resolveTvPipMode(
    sdkInt: Int,
    hasSystemPipFeature: Boolean,
    isLowRamDevice: Boolean = false,
    userPrefersInAppDock: Boolean = false,
): TvPipMode = if (
    !userPrefersInAppDock &&
    !isLowRamDevice &&
    sdkInt >= TV_SYSTEM_PIP_MIN_SDK &&
    hasSystemPipFeature
) {
    TvPipMode.NATIVE_SYSTEM_PIP
} else {
    TvPipMode.IN_APP_CORNER_DOCK
}

@RequiresApi(31)
private object Api31PipParamsOps {
    fun applySeamlessAndAutoEnter(
        builder: PictureInPictureParams.Builder,
        autoEnterEnabled: Boolean,
        seamlessResizeEnabled: Boolean,
    ) {
        builder.setAutoEnterEnabled(autoEnterEnabled)
        builder.setSeamlessResizeEnabled(seamlessResizeEnabled)
    }
}

@RequiresApi(33)
private object Api33KeepClearOps {
    fun applyKeepClearRects(rootView: View, rects: List<Rect>) {
        rootView.preferKeepClearRects = rects
    }

    fun applyTitle(builder: PictureInPictureParams.Builder, title: String) {
        if (title.isNotBlank()) builder.setTitle(title)
    }
}

/**
 * Dual-path TV PiP controller: builds API 26–36+ [PictureInPictureParams] (including
 * `setAutoEnterEnabled`, `setSeamlessResizeEnabled`, `RemoteAction`s, and `preferKeepClearRects`)
 * and gracefully falls back to [TvPipMode.IN_APP_CORNER_DOCK] on Google TV 11–13 or restricted OEMs.
 */
object TvPipController {
    fun detectMode(
        context: Context,
        userPrefersInAppDock: Boolean = false,
    ): TvPipMode {
        val hasFeature = runCatching {
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        }.getOrDefault(false)
        val isLowRam = runCatching {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true
        }.getOrDefault(false)
        return resolveTvPipMode(
            sdkInt = Build.VERSION.SDK_INT,
            hasSystemPipFeature = hasFeature,
            isLowRamDevice = isLowRam,
            userPrefersInAppDock = userPrefersInAppDock,
        )
    }

    fun buildPipParams(
        config: TvPipConfig,
        actions: List<RemoteAction> = emptyList(),
    ): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(config.clampedRational())
        if (actions.isNotEmpty()) {
            builder.setActions(actions)
        }
        if (Build.VERSION.SDK_INT >= 31) {
            Api31PipParamsOps.applySeamlessAndAutoEnter(
                builder = builder,
                autoEnterEnabled = config.autoEnterEnabled,
                seamlessResizeEnabled = config.seamlessResizeEnabled,
            )
        }
        if (Build.VERSION.SDK_INT >= 33) {
            Api33KeepClearOps.applyTitle(builder, config.title)
        }
        return builder.build()
    }

    /** Marks subtitle / HUD view bounds as keep-clear rectangles on API 33+ so PiP never covers them. */
    fun updateKeepClearRects(rootView: View, keepClearViews: List<View>) {
        if (Build.VERSION.SDK_INT < 33) return
        val rects = keepClearViews.mapNotNull { view ->
            if (!view.isShown || view.width <= 0 || view.height <= 0) return@mapNotNull null
            val location = IntArray(2)
            view.getLocationInWindow(location)
            Rect(location[0], location[1], location[0] + view.width, location[1] + view.height)
        }
        runCatching { Api33KeepClearOps.applyKeepClearRects(rootView, rects) }
    }

    /** Attempts native system TV PiP when supported; returns [TvPipMode.IN_APP_CORNER_DOCK] on fallback. */
    fun enterPip(
        activity: Activity,
        config: TvPipConfig,
        actions: List<RemoteAction> = emptyList(),
        keepClearViews: List<View> = emptyList(),
        userPrefersInAppDock: Boolean = false,
    ): TvPipMode {
        val mode = detectMode(activity, userPrefersInAppDock = userPrefersInAppDock)
        if (mode != TvPipMode.NATIVE_SYSTEM_PIP) return TvPipMode.IN_APP_CORNER_DOCK

        if (keepClearViews.isNotEmpty()) {
            activity.window?.decorView?.let { decor ->
                updateKeepClearRects(decor, keepClearViews)
            }
        }
        val params = buildPipParams(config = config, actions = actions)
        val entered = runCatching { activity.enterPictureInPictureMode(params) }.getOrDefault(false)
        return if (entered) TvPipMode.NATIVE_SYSTEM_PIP else TvPipMode.IN_APP_CORNER_DOCK
    }
}
