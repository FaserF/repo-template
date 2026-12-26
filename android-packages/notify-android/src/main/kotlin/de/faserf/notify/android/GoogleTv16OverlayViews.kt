// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import de.faserf.notify.EscalationTier
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotifyAction
import java.util.Locale

/**
 * Authentic Google TV 16 overlay visual helpers:
 * - Overscan-safe margin calculation (5% TV overscan)
 * - Segmented progress bar & checklist rendering
 * - Hold-to-dismiss button for `CRITICAL_OVERLAY` break modals (touch + D-Pad center/enter)
 * - Escalation nagging pulse badge & snooze-cap countdown
 */
object GoogleTv16OverlayViews {
    fun overscanMargins(context: Context, overscanSafe: Boolean): Pair<Int, Int> {
        val dm = context.resources.displayMetrics
        val density = dm.density.takeIf { it > 0f } ?: 1f
        fun dp(v: Int): Int = (v * density + 0.5f).toInt()
        if (!overscanSafe || !Android18StyleBuilder.isTelevision(context)) {
            return dp(24) to dp(24)
        }
        val mx = ((dm.widthPixels * 0.05f).toInt()).coerceAtLeast(dp(36))
        val my = ((dm.heightPixels * 0.05f).toInt()).coerceAtLeast(dp(28))
        return mx to my
    }

    fun rounded(fill: Int, radiusPx: Int, strokePx: Int = 0, strokeColor: Int = Color.TRANSPARENT): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusPx.toFloat()
            if (strokePx > 0) setStroke(strokePx, strokeColor)
        }

    fun text(context: Context, value: String, sizeSp: Float, color: Int, maxLines: Int): TextView =
        TextView(context).apply {
            text = value
            textSize = sizeSp
            setTextColor(color)
            this.maxLines = maxLines
            ellipsize = TextUtils.TruncateAt.END
        }

    fun pill(context: Context, label: String, color: Int, marginEndPx: Int): TextView =
        text(context, label, 11f, color, 1).apply {
            setPadding(18, 5, 18, 5)
            background = rounded(Color.argb(46, Color.red(color), Color.green(color), Color.blue(color)), 999, 1, color)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = marginEndPx
            }
        }

    fun buildChecklistView(context: Context, envelope: NotificationEnvelope, fg: Int, muted: Int, dp: (Int) -> Int): View? {
        val items = envelope.liveCard?.checklist.orEmpty()
        if (items.isEmpty()) return null
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            items.take(4).forEach { item ->
                val prefix = if (item.checked) "✓ " else "○ "
                addView(
                    text(context, "$prefix${item.label}", 12f, if (item.checked) muted else fg, 1),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(3)
                    },
                )
            }
        }
    }

    fun buildSegmentedProgress(context: Context, envelope: NotificationEnvelope, accent: Int, dp: (Int) -> Int): View? {
        val pct = envelope.liveCard?.progress ?: envelope.androidExtras?.progress ?: return null
        val segs = envelope.androidExtras?.progressSegments.orEmpty()
        if (segs.isEmpty()) {
            return ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = pct.coerceIn(0, 100)
                progressTintList = ColorStateList.valueOf(accent)
                progressBackgroundTintList = ColorStateList.valueOf(0x33FFFFFF)
            }
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            segs.forEachIndexed { idx, seg ->
                val col = Android18StyleBuilder.parseColorOrNull(seg.colorHex) ?: accent
                addView(
                    View(context).apply { background = rounded(col, dp(3)) },
                    LinearLayout.LayoutParams(0, dp(6), seg.length.coerceAtLeast(1).toFloat()).apply {
                        if (idx > 0) marginStart = dp(4)
                    },
                )
            }
        }
    }

    fun buildEscalationBanner(context: Context, envelope: NotificationEnvelope, accent: Int, dp: (Int) -> Int): View? {
        val esc = envelope.escalation ?: return null
        if (esc.tier != EscalationTier.NAGGING && esc.tier != EscalationTier.CRITICAL_OVERLAY) return null
        val de = Locale.getDefault().language.equals("de", ignoreCase = true)
        val remaining = (esc.maxSnoozes - esc.snoozeCount).coerceAtLeast(0)
        val label = when {
            esc.tier == EscalationTier.CRITICAL_OVERLAY -> if (de) "PAUSE ERFORDERLICH" else "BREAK REQUIRED"
            remaining == 0 -> if (de) "LETZTE ERINNERUNG" else "FINAL REMINDER"
            else -> if (de) "ERINNERUNG · $remaining× Snooze frei" else "REMINDER · $remaining snooze left"
        }
        return pill(context, label, accent, dp(4))
    }

    /** Hold-to-dismiss button working via both touch hold and D-Pad center/enter hold. */
    fun buildHoldToDismissButton(
        context: Context,
        holdMs: Long,
        accent: Int,
        surface: Int,
        fg: Int,
        dp: (Int) -> Int,
        onComplete: () -> Unit,
    ): View {
        val de = Locale.getDefault().language.equals("de", ignoreCase = true)
        val baseLabel = if (de) "Gedrückt halten (${holdMs / 1000}s)" else "Hold to dismiss (${holdMs / 1000}s)"
        val handler = Handler(Looper.getMainLooper())
        val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            this.progress = 0
            progressTintList = ColorStateList.valueOf(accent)
        }
        var startedAt = 0L
        var holding = false
        val tick = object : Runnable {
            override fun run() {
                if (!holding) return
                val elapsed = System.currentTimeMillis() - startedAt
                val p = ((elapsed.toDouble() / holdMs.coerceAtLeast(500L)) * 100.0).toInt().coerceIn(0, 100)
                progress.progress = p
                if (p >= 100) {
                    holding = false
                    onComplete()
                } else {
                    handler.postDelayed(this, 40L)
                }
            }
        }
        fun startHold() {
            if (holding) return
            holding = true
            startedAt = System.currentTimeMillis()
            handler.post(tick)
        }
        fun stopHold() {
            holding = false
            handler.removeCallbacks(tick)
            progress.progress = 0
        }
        val states = arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf())
        val btn = TextView(context).apply {
            text = baseLabel
            textSize = 13f
            gravity = Gravity.CENTER
            minHeight = dp(44)
            isFocusable = true
            isFocusableInTouchMode = true
            setTextColor(ColorStateList(states, intArrayOf(surface, fg)))
            background = StateListDrawable().apply {
                addState(states[0], rounded(fg, dp(14), 2, accent))
                addState(states[1], rounded(Color.argb(64, Color.red(accent), Color.green(accent), Color.blue(accent)), dp(14), 2, accent))
            }
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { startHold(); true }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { stopHold(); true }
                    else -> false
                }
            }
            setOnKeyListener { _, keyCode, ev ->
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                    if (ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount == 0) startHold()
                    if (ev.action == KeyEvent.ACTION_UP) stopHold()
                    true
                } else {
                    false
                }
            }
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
            addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)).apply { topMargin = dp(4) })
        }
    }

    fun actionAccent(action: NotifyAction, defaultAccent: Int): Int = when {
        action.destructive -> 0xFFEF4444.toInt()
        action.undo -> 0xFFF59E0B.toInt()
        else -> defaultAccent
    }
}
