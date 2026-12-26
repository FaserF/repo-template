// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotifyAction
import de.faserf.notify.snooze.SnoozePreset
import java.util.Locale

enum class OverlayAnchor(val wireName: String, val androidGravity: Int) {
    TOP_END("top_end", Gravity.TOP or Gravity.END),
    TOP_START("top_start", Gravity.TOP or Gravity.START),
    BOTTOM_END("bottom_end", Gravity.BOTTOM or Gravity.END),
    BOTTOM_START("bottom_start", Gravity.BOTTOM or Gravity.START),
    CENTER("center", Gravity.CENTER),
    ;

    companion object {
        fun fromWire(raw: String?): OverlayAnchor =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: TOP_END
    }
}

data class OverlayRenderModel(
    val id: String,
    val title: String,
    val message: String,
    val badgeLabel: String,
    val occurrencePill: String,
    val progressPercent: Int?,
    val etaLabel: String,
    val expandableDetails: String,
    val actions: List<NotifyAction>,
    val allowSnooze: Boolean = false,
    val snoozeTopic: String = "",
    val silentHudPill: Boolean,
    val interactive: Boolean,
    val accentHex: String,
    val anchor: OverlayAnchor,
    val durationMs: Long,
)

data class OverlayCallbacks(
    val onAction: (envelope: NotificationEnvelope, action: NotifyAction) -> Unit = { _, _ -> },
    val onDismiss: (envelope: NotificationEnvelope) -> Unit = {},
    val onSnooze: (envelope: NotificationEnvelope, preset: SnoozePreset) -> Unit = { _, _ -> },
    val onDetailsToggled: (expanded: Boolean) -> Unit = {},
    val onNavigationFeedback: () -> Unit = {},
)

/**
 * Unified D-Pad focusable & touch-friendly Notification / Live-Card overlay model & Android View builder
 * consolidating legacy `NoticeOverlay` and `DualNotificationEngine`.
 */
object UnifiedOverlayRenderer {
    const val MAX_ACTION_BUTTONS: Int = 3
    private val HEX_COLOR_RE = Regex("^#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")

    fun normalizeHexColor(hex: String?, fallback: String = "#38BDF8"): String {
        val clean = hex?.trim().orEmpty()
        return if (HEX_COLOR_RE.matches(clean)) clean.uppercase() else fallback
    }

    fun buildModel(envelope: NotificationEnvelope, maxActions: Int = MAX_ACTION_BUTTONS): OverlayRenderModel {
        val silentPill = envelope.isSilentHud
        val cappedActions = if (silentPill) emptyList() else envelope.actions.take(maxActions.coerceIn(0, MAX_ACTION_BUTTONS))
        val details = if (silentPill) "" else envelope.expandableDetails.trim()
        val live = envelope.liveCard
        val eta = listOfNotNull(live?.statusText?.takeIf(String::isNotBlank), live?.etaText?.takeIf(String::isNotBlank)).joinToString(" • ")
        return OverlayRenderModel(
            id = envelope.effectiveId,
            title = envelope.title.ifBlank { envelope.message },
            message = if (envelope.title.isBlank()) "" else envelope.message,
            badgeLabel = envelope.badge.trim().uppercase(),
            occurrencePill = if (envelope.occurrenceCount > 1) "×${envelope.occurrenceCount}" else "",
            progressPercent = live?.progress?.coerceIn(0, 100),
            etaLabel = eta,
            expandableDetails = details,
            actions = cappedActions,
            allowSnooze = !silentPill && envelope.allowSnooze,
            snoozeTopic = envelope.effectiveSnoozeTopic,
            silentHudPill = silentPill,
            interactive = !silentPill && (cappedActions.isNotEmpty() || details.isNotEmpty() || envelope.allowSnooze),
            accentHex = normalizeHexColor(envelope.resolvedAccentHex),
            anchor = OverlayAnchor.fromWire(envelope.position),
            durationMs = envelope.durationSeconds.coerceIn(2, 120) * 1000L,
        )
    }

    fun createWindowLayoutParams(context: Context, model: OverlayRenderModel): WindowManager.LayoutParams {
        val density = context.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
        fun dp(v: Int): Int = (v * density + 0.5f).toInt()
        val width = if (model.silentHudPill) ViewGroup.LayoutParams.WRAP_CONTENT else {
            val screenW = context.resources.displayMetrics.widthPixels.takeIf { it > 0 } ?: dp(420)
            minOf(dp(360), screenW - dp(64)).coerceAtLeast(dp(220))
        }
        val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            (if (model.interactive) 0 else (WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)) or
            (if (model.anchor == OverlayAnchor.CENTER) WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else 0)
        val (marginX, marginY) = GoogleTv16OverlayViews.overscanMargins(context, overscanSafe = true)
        return WindowManager.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT).apply {
            gravity = model.anchor.androidGravity
            x = marginX; y = marginY; title = "FaserF Google TV 16 Overlay"
        }
    }

    fun buildView(context: Context, envelope: NotificationEnvelope, callbacks: OverlayCallbacks = OverlayCallbacks()): LinearLayout {
        val model = buildModel(envelope)
        val density = context.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
        fun dp(v: Int): Int = (v * density + 0.5f).toInt()
        val accent = runCatching { Color.parseColor(model.accentHex) }.getOrDefault(0xFF38BDF8.toInt())
        val surface = 0xEB0B1220.toInt(); val fg = 0xFFEDF0F5.toInt(); val muted = 0xFF94A3B8.toInt()
        val border = Color.argb(170, Color.red(accent), Color.green(accent), Color.blue(accent))

        val root = object : LinearLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) callbacks.onNavigationFeedback()
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) callbacks.onDismiss(envelope)
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            orientation = if (model.silentHudPill) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = if (model.silentHudPill) Gravity.CENTER_VERTICAL else Gravity.NO_GRAVITY
            val padH = dp(if (model.silentHudPill) 16 else 20); val padV = dp(if (model.silentHudPill) 10 else 16)
            setPadding(padH, padV, padH, padV)
            background = roundedShape(surface, dp(if (model.silentHudPill) 999 else 20), dp(1).coerceAtLeast(2), border)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityLiveRegion = if (model.silentHudPill) View.ACCESSIBILITY_LIVE_REGION_NONE else View.ACCESSIBILITY_LIVE_REGION_POLITE
        }

        if (model.silentHudPill) {
            if (model.badgeLabel.isNotEmpty()) root.addView(buildPill(context, model.badgeLabel, accent, dp(8)))
            if (model.occurrencePill.isNotEmpty()) root.addView(buildPill(context, model.occurrencePill, 0xFFFBBF24.toInt(), dp(8)))
            root.addView(buildText(context, model.title, 14f, fg, 1))
            if (model.etaLabel.isNotEmpty()) root.addView(buildText(context, " • ${model.etaLabel}", 12f, muted, 1))
            return root
        }

        GoogleTv16OverlayViews.buildEscalationBanner(context, envelope, accent, ::dp)?.let {
            root.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        }
        if (model.badgeLabel.isNotEmpty() || model.occurrencePill.isNotEmpty()) {
            val pills = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            if (model.badgeLabel.isNotEmpty()) pills.addView(buildPill(context, model.badgeLabel, accent, dp(6)))
            if (model.occurrencePill.isNotEmpty()) pills.addView(buildPill(context, model.occurrencePill, 0xFFFBBF24.toInt(), dp(6)))
            root.addView(pills, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        }
        if (model.title.isNotEmpty()) root.addView(buildText(context, model.title, 17f, fg, 2))
        if (model.message.isNotEmpty()) root.addView(buildText(context, model.message, 14f, 0xFFCBD5E1.toInt(), 4), matchWrapParams(dp(4)))
        if (model.etaLabel.isNotEmpty()) root.addView(buildText(context, model.etaLabel, 12f, muted, 1), matchWrapParams(dp(8)))
        GoogleTv16OverlayViews.buildSegmentedProgress(context, envelope, accent, ::dp)?.let {
            root.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)).apply { topMargin = dp(6) })
        }
        GoogleTv16OverlayViews.buildChecklistView(context, envelope, fg, muted, ::dp)?.let {
            root.addView(it, matchWrapParams(dp(6)))
        }
        val holdMs = envelope.escalation?.holdToDismissMs ?: 0L
        if (holdMs > 0L) {
            root.addView(
                GoogleTv16OverlayViews.buildHoldToDismissButton(context, holdMs, accent, surface, fg, ::dp) {
                    callbacks.onDismiss(envelope)
                },
                matchWrapParams(dp(10)),
            )
        }
        if (model.expandableDetails.isNotEmpty()) {
            val detailTv = buildText(context, model.expandableDetails, 12f, muted, 8).apply { visibility = View.GONE }
            val toggle = buildFocusButton(context, "Show details", accent, surface, fg, dp(12), dp(36)) { btn ->
                val show = detailTv.visibility == View.GONE
                detailTv.visibility = if (show) View.VISIBLE else View.GONE
                btn.text = if (show) "Hide details" else "Show details"
                callbacks.onDetailsToggled(show)
            }
            root.addView(toggle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)).apply { topMargin = dp(8) })
            root.addView(detailTv, matchWrapParams(dp(6)))
        }
        if (model.actions.isNotEmpty()) {
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            model.actions.forEachIndexed { idx, action ->
                val btn = buildFocusButton(context, action.label, accent, surface, fg, dp(14), dp(44)) { callbacks.onAction(envelope, action) }
                row.addView(btn, LinearLayout.LayoutParams(0, dp(44), 1f).apply { if (idx > 0) marginStart = dp(8) })
                if (idx == 0) btn.post { btn.requestFocus() }
            }
            root.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(12) })
        }
        if (model.allowSnooze) {
            val isGerman = Locale.getDefault().language.equals("de", ignoreCase = true)
            val footer = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val dayLabel = if (isGerman) "Heute Ruhe" else "Mute today"
            val weekLabel = if (isGerman) "7 Tage Pause" else "Mute 7 days"
            val dayChip = buildSubtleSnoozeChip(context, dayLabel, accent, surface, muted, dp(10), dp(28)) {
                callbacks.onSnooze(envelope, SnoozePreset.REST_OF_DAY)
            }
            val sep = buildText(context, " · ", 11f, Color.argb(120, 148, 163, 184), 1)
            val weekChip = buildSubtleSnoozeChip(context, weekLabel, accent, surface, muted, dp(10), dp(28)) {
                callbacks.onSnooze(envelope, SnoozePreset.ONE_WEEK)
            }
            footer.addView(dayChip)
            footer.addView(sep)
            footer.addView(weekChip)
            root.addView(footer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
                gravity = Gravity.END
            })
        }
        return root
    }

    private fun matchWrapParams(topPx: Int) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = topPx }

    private fun buildPill(context: Context, label: String, color: Int, marginEndPx: Int): TextView = buildText(context, label, 11f, color, 1).apply {
        setPadding(18, 4, 18, 4)
        background = roundedShape(Color.argb(42, Color.red(color), Color.green(color), Color.blue(color)), 999, 1, color)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = marginEndPx }
    }

    private fun buildText(context: Context, value: String, sizeSp: Float, color: Int, lines: Int): TextView = TextView(context).apply {
        text = value; textSize = sizeSp; setTextColor(color); maxLines = lines; ellipsize = TextUtils.TruncateAt.END
    }

    private fun buildFocusButton(context: Context, label: String, accent: Int, surface: Int, fg: Int, radiusPx: Int, minHeightPx: Int, onClick: (TextView) -> Unit): TextView {
        val states = arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_pressed), intArrayOf())
        return TextView(context).apply {
            text = label; textSize = 13f; gravity = Gravity.CENTER; minHeight = minHeightPx; setPadding(24, 0, 24, 0)
            isFocusable = true; isFocusableInTouchMode = true; isClickable = true
            setTextColor(ColorStateList(states, intArrayOf(surface, surface, fg)))
            background = StateListDrawable().apply {
                addState(states[0], roundedShape(fg, radiusPx, 2, accent))
                addState(states[1], roundedShape(fg, radiusPx, 2, accent))
                addState(states[2], roundedShape(Color.argb(56, Color.red(accent), Color.green(accent), Color.blue(accent)), radiusPx, 2, accent))
            }
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info); info.className = Button::class.java.name
                }
            }
            setOnClickListener { onClick(this) }
        }
    }

    private fun buildSubtleSnoozeChip(context: Context, label: String, accent: Int, surface: Int, muted: Int, radiusPx: Int, minHeightPx: Int, onClick: () -> Unit): TextView {
        val states = arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_pressed), intArrayOf())
        return TextView(context).apply {
            text = label; textSize = 11f; gravity = Gravity.CENTER; minHeight = minHeightPx; setPadding(16, 4, 16, 4)
            isFocusable = true; isFocusableInTouchMode = true; isClickable = true
            setTextColor(ColorStateList(states, intArrayOf(surface, surface, muted)))
            background = StateListDrawable().apply {
                addState(states[0], roundedShape(0xFFCBD5E1.toInt(), radiusPx, 1, accent))
                addState(states[1], roundedShape(0xFFCBD5E1.toInt(), radiusPx, 1, accent))
                addState(states[2], roundedShape(Color.argb(24, 148, 163, 184), radiusPx, 1, Color.argb(44, 148, 163, 184)))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun roundedShape(fill: Int, radiusPx: Int, strokePx: Int = 0, strokeColor: Int = Color.TRANSPARENT): GradientDrawable =
        GradientDrawable().apply { setColor(fill); cornerRadius = radiusPx.toFloat(); if (strokePx > 0) setStroke(strokePx, strokeColor) }
}
