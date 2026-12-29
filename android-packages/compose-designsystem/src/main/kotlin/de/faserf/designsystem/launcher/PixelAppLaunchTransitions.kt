// SPDX-License-Identifier: MIT
package de.faserf.designsystem.launcher

import android.app.ActivityOptions
import android.graphics.Rect as AndroidRect
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.compose.ui.geometry.Rect
import kotlin.math.roundToInt

/**
 * Centralized Pixel Android 18-style icon-anchored launch transition builder.
 * Computes window-relative source bounds and creates a crisp `ClipReveal` (or `ScaleUp`)
 * transition bundle while respecting reduced-motion preferences.
 */
object PixelAppLaunchTransitions {
    fun toSourceBounds(bounds: Rect?): AndroidRect? {
        if (bounds == null || bounds.width <= 0f || bounds.height <= 0f) return null
        return AndroidRect(
            bounds.left.roundToInt(),
            bounds.top.roundToInt(),
            bounds.right.roundToInt(),
            bounds.bottom.roundToInt(),
        )
    }

    fun buildIconLaunchOptions(
        view: View?,
        anchorRectInRoot: Rect?,
        reducedMotion: Boolean = false,
        fallbackEnterAnim: Int = 0,
        fallbackExitAnim: Int = 0,
    ): Bundle? {
        if (reducedMotion || view == null) return null
        // On API 34+, SystemUI Shell Transitions handle predictive back & icon zoom natively
        // when `sourceBounds` is attached to the launch Intent / LauncherApps call.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        if (anchorRectInRoot != null && anchorRectInRoot.width > 0f && anchorRectInRoot.height > 0f) {
            val viewLoc = IntArray(2)
            val rootLoc = IntArray(2)
            view.getLocationInWindow(viewLoc)
            view.rootView?.getLocationInWindow(rootLoc)
            val maxW = view.width.coerceAtLeast(1)
            val maxH = view.height.coerceAtLeast(1)
            val x = (anchorRectInRoot.left - (viewLoc[0] - rootLoc[0])).roundToInt().coerceIn(0, (maxW - 1).coerceAtLeast(0))
            val y = (anchorRectInRoot.top - (viewLoc[1] - rootLoc[1])).roundToInt().coerceIn(0, (maxH - 1).coerceAtLeast(0))
            val w = anchorRectInRoot.width.roundToInt().coerceIn(1, (maxW - x).coerceAtLeast(1))
            val h = anchorRectInRoot.height.roundToInt().coerceIn(1, (maxH - y).coerceAtLeast(1))
            return runCatching {
                ActivityOptions.makeClipRevealAnimation(view, x, y, w, h).toBundle()
            }.getOrElse {
                runCatching { ActivityOptions.makeScaleUpAnimation(view, x, y, w, h).toBundle() }.getOrNull()
            }
        }
        if (fallbackEnterAnim != 0 || fallbackExitAnim != 0) {
            return runCatching {
                ActivityOptions.makeCustomAnimation(view.context, fallbackEnterAnim, fallbackExitAnim).toBundle()
            }.getOrNull()
        }
        return null
    }
}
