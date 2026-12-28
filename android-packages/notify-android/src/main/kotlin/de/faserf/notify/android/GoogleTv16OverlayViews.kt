// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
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
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import de.faserf.notify.EscalationTier
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotifyAction
import java.util.Locale

/**
 * Authentic Google TV 16 & Android 16 Pixel overlay visual helpers:
 * - Uniform Android system sans-serif (Roboto) typography
 * - Overscan-safe margin calculation (5% TV overscan)
 * - Segmented progress bar & checklist rendering
 * - Integrated Hold-to-Dismiss pill (fill drawn inside pill, leak-safe detach cleanup)
 * - Smooth GPU-composited enter/exit animations
 */
object GoogleTv16OverlayViews {
    val sansRegular: Typeface = Typeface.SANS_SERIF
    val sansMedium: Typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)

    fun overscanMargins(context: Context, overscanSafe: Boolean): Pair<Int, Int> {
        val dm = context.resources.displayMetrics
        val density = dm.density.takeIf { it > 0f } ?: 1f
        fun dp(v: Int): Int = (v * density + 0.5f).toInt()
        if (!overscanSafe || !Android18StyleBuilder.isTelevision(context)) {
            return dp(12) to dp(12)
        }
        val mx = ((dm.widthPixels * 0.045f).toInt()).coerceAtLeast(dp(32))
        val my = ((dm.heightPixels * 0.045f).toInt()).coerceAtLeast(dp(24))
        return mx to my
    }

    fun rounded(fill: Int, radiusPx: Int, strokePx: Int = 0, strokeColor: Int = Color.TRANSPARENT): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusPx.toFloat()
            if (strokePx > 0) setStroke(strokePx, strokeColor)
        }

    fun text(
        context: Context,
        value: String,
        sizeSp: Float,
        color: Int,
        maxLines: Int,
        bold: Boolean = false,
    ): TextView = TextView(context).apply {
        text = value
        textSize = sizeSp
        setTextColor(color)
        typeface = if (bold) sansMedium else sansRegular
        includeFontPadding = false
        this.maxLines = maxLines
        ellipsize = TextUtils.TruncateAt.END
    }

    /** Subtle Google TV 16 metadata header: small 7dp accent dot + clean uppercase label. */
    fun metaDotLabel(context: Context, label: String, dotColor: Int, textColor: Int, dp: (Int) -> Int): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(dotColor)
                    }
                },
                LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) },
            )
            addView(
                text(context, label, 11f, textColor, 1, bold = true).apply {
                    letterSpacing = 0.06f
                },
            )
        }

    fun pill(context: Context, label: String, color: Int, marginEndPx: Int): TextView =
        text(context, label, 11f, color, 1, bold = true).apply {
            setPadding(18, 5, 18, 5)
            background = rounded(Color.argb(38, Color.red(color), Color.green(color), Color.blue(color)), 999)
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
                progressBackgroundTintList = ColorStateList.valueOf(0x28FFFFFF)
            }
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            segs.forEachIndexed { idx, seg ->
                val col = Android18StyleBuilder.parseColorOrNull(seg.colorHex) ?: accent
                addView(
                    View(context).apply { background = rounded(col, dp(3)) },
                    LinearLayout.LayoutParams(0, dp(5), seg.length.coerceAtLeast(1).toFloat()).apply {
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
        return metaDotLabel(context, label, accent, Color.argb(215, 226, 232, 240), dp)
    }

    /**
     * Hold-to-dismiss pill with integrated fill progress inside the button
     * (works via touch hold and D-Pad center/enter hold, auto-cleans callbacks on detach).
     */
    fun buildHoldToDismissButton(
        context: Context,
        holdMs: Long,
        accent: Int,
        surface: Int,
        fg: Int,
        dp: (Int) -> Int,
        autoRequestFocus: Boolean = true,
        onComplete: () -> Unit,
    ): View {
        val de = Locale.getDefault().language.equals("de", ignoreCase = true)
        val baseLabel = if (de) "Gedrückt halten (${(holdMs / 1000L).coerceAtLeast(1L)}s)" else "Hold to dismiss (${(holdMs / 1000L).coerceAtLeast(1L)}s)"
        val safeHoldMs = holdMs.coerceAtLeast(500L)
        val handler = Handler(Looper.getMainLooper())
        val radius = dp(999)
        var startedAt = 0L
        var holding = false
        var completed = false

        val fillView = View(context).apply {
            background = rounded(accent, radius)
            alpha = 0.38f
            pivotX = 0f
            scaleX = 0f
        }
        val labelTv = text(context, baseLabel, 13f, fg, 1, bold = true).apply {
            gravity = Gravity.CENTER
        }
        val container = FrameLayout(context).apply {
            minimumHeight = dp(44)
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            clipToOutline = true
            background = rounded(Color.argb(36, 255, 255, 255), radius, dp(1).coerceAtLeast(1), Color.argb(46, 255, 255, 255))
            addView(fillView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(labelTv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44), Gravity.CENTER))
            setOnFocusChangeListener { v, hasFocus ->
                v.background = if (hasFocus) {
                    rounded(Color.argb(54, 255, 255, 255), radius, dp(2).coerceAtLeast(2), fg)
                } else {
                    rounded(Color.argb(36, 255, 255, 255), radius, dp(1).coerceAtLeast(1), Color.argb(46, 255, 255, 255))
                }
            }
        }

        val tick = object : Runnable {
            override fun run() {
                if (!holding || completed) return
                val elapsed = System.currentTimeMillis() - startedAt
                val frac = (elapsed.toDouble() / safeHoldMs.toDouble()).toFloat().coerceIn(0f, 1f)
                fillView.pivotX = 0f
                fillView.scaleX = frac
                if (frac >= 1f) {
                    holding = false
                    completed = true
                    onComplete()
                } else {
                    handler.postDelayed(this, 16L)
                }
            }
        }
        fun startHold() {
            if (holding || completed) return
            holding = true
            startedAt = System.currentTimeMillis()
            handler.post(tick)
        }
        fun stopHold() {
            holding = false
            handler.removeCallbacks(tick)
            if (!completed) {
                fillView.animate().scaleX(0f).setDuration(140L).start()
            }
        }

        container.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startHold(); true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { stopHold(); true }
                else -> false
            }
        }
        container.setOnKeyListener { _, keyCode, ev ->
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                if (ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount == 0) startHold()
                if (ev.action == KeyEvent.ACTION_UP || ev.isCanceled) stopHold()
                true
            } else {
                false
            }
        }
        container.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (autoRequestFocus) {
                    v.post { if (v.isAttachedToWindow) v.requestFocus() }
                }
            }

            override fun onViewDetachedFromWindow(v: View) {
                holding = false
                handler.removeCallbacks(tick)
            }
        })
        return container
    }

    /** Smooth native enter animation (spring slide-down on Phone, calm slide+fade on TV). */
    fun animateEnter(view: View, isPhone: Boolean) {
        val density = view.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
        view.alpha = 0f
        if (isPhone) {
            view.translationY = -48f * density
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(320L)
                .setInterpolator(OvershootInterpolator(0.55f))
                .start()
        } else {
            view.translationX = 28f * density
            view.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(240L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
        }
    }

    /** Smooth native exit animation before removing the overlay window. */
    fun animateExit(view: View, isPhone: Boolean, onEnd: () -> Unit) {
        val density = view.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
        val anim = view.animate()
            .alpha(0f)
            .setDuration(if (isPhone) 190L else 170L)
            .setInterpolator(AccelerateInterpolator())
        if (isPhone) anim.translationY(-36f * density) else anim.translationX(24f * density)
        anim.withEndAction(onEnd).start()
    }

    fun actionAccent(action: NotifyAction, defaultAccent: Int): Int = when {
        action.destructive -> 0xFFEF4444.toInt()
        action.undo -> 0xFFF59E0B.toInt()
        else -> defaultAccent
    }
}
