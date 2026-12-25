// SPDX-License-Identifier: MIT
package de.faserf.notify.android.eyecare

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * Wordless, silent, zero-focus 6dp warm amber breathing dot shown at the screen edge
 * for 4 seconds every 20 minutes as a gentle 20-20-20 gaze reminder.
 */
class Peripheral202020Overlay(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = appContext.getSystemService(WindowManager::class.java)
    private var dotView: View? = null
    private val hideRunnable = Runnable { fadeOutAndRemove() }

    fun pulse(durationMs: Long = DEFAULT_DURATION_MS) {
        if (!Settings.canDrawOverlays(appContext)) return
        runOnMain {
            removeImmediate()
            val density = appContext.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
            val sizePx = (DOT_SIZE_DP * density + 0.5f).toInt().coerceAtLeast(8)
            val marginPx = (DOT_MARGIN_DP * density + 0.5f).toInt()
            val view = View(appContext).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(215, 245, 158, 11))
                }
                alpha = 0f
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            val params = WindowManager.LayoutParams(
                sizePx,
                sizePx,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = marginPx
                y = marginPx
                title = "FaserF 20-20-20 Dot"
            }
            runCatching {
                windowManager.addView(view, params)
                dotView = view
                view.animate().alpha(0.85f).setDuration(600L).start()
                mainHandler.postDelayed(hideRunnable, durationMs.coerceIn(2_000L, 8_000L))
            }
        }
    }

    fun release() {
        runOnMain {
            mainHandler.removeCallbacks(hideRunnable)
            removeImmediate()
        }
    }

    private fun fadeOutAndRemove() {
        val view = dotView ?: return
        view.animate().alpha(0f).setDuration(700L).withEndAction {
            if (dotView === view) removeImmediate()
        }.start()
    }

    private fun removeImmediate() {
        dotView?.let { v ->
            v.animate().cancel()
            runCatching { windowManager.removeViewImmediate(v) }
        }
        dotView = null
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    companion object {
        private const val DOT_SIZE_DP = 6
        private const val DOT_MARGIN_DP = 18
        const val DEFAULT_DURATION_MS = 4_000L
    }
}
