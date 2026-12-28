// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotifyAction
import de.faserf.notify.snooze.SnoozePreset
import java.util.Locale
import kotlin.math.abs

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
    val suppressFocusSteal: Boolean = false,
)

data class OverlayCallbacks(
    val onAction: (envelope: NotificationEnvelope, action: NotifyAction) -> Unit = { _, _ -> },
    val onDismiss: (envelope: NotificationEnvelope) -> Unit = {},
    val onSnooze: (envelope: NotificationEnvelope, preset: SnoozePreset) -> Unit = { _, _ -> },
    val onDetailsToggled: (expanded: Boolean) -> Unit = {},
    val onNavigationFeedback: () -> Unit = {},
)

/**
 * Unified D-Pad focusable Google TV 16 overlay & 1:1 Android 16 Pixel heads-up banner renderer.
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

    fun resolveWindowFlags(
        isTv: Boolean,
        interactive: Boolean,
        anchor: OverlayAnchor,
        suppressFocusSteal: Boolean = false,
    ): Int = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        (if (!isTv || suppressFocusSteal || !interactive) WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE else 0) or
        (if (!interactive) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0) or
        (if (anchor == OverlayAnchor.CENTER) WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else 0)

    fun createWindowLayoutParams(context: Context, model: OverlayRenderModel): WindowManager.LayoutParams {
        val density = context.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
        fun dp(v: Int): Int = (v * density + 0.5f).toInt()
        val isTv = Android18StyleBuilder.isTelevision(context)
        val screenW = context.resources.displayMetrics.widthPixels.takeIf { it > 0 } ?: dp(420)
        val width = when {
            model.silentHudPill -> ViewGroup.LayoutParams.WRAP_CONTENT
            !isTv -> (screenW - dp(24)).coerceAtMost(dp(440)).coerceAtLeast(dp(260))
            else -> minOf(dp(360), screenW - dp(64)).coerceAtLeast(dp(220))
        }
        val flags = resolveWindowFlags(
            isTv = isTv,
            interactive = model.interactive,
            anchor = model.anchor,
            suppressFocusSteal = model.suppressFocusSteal,
        )
        val (marginX, marginY) = GoogleTv16OverlayViews.overscanMargins(context, overscanSafe = true)
        return WindowManager.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT).apply {
            if (!isTv) {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = 0
                y = dp(42)
                title = "Smart Home notification"
            } else {
                gravity = model.anchor.androidGravity
                x = marginX
                y = marginY
                title = "Google TV 16 overlay"
            }
        }
    }

    fun buildView(context: Context, envelope: NotificationEnvelope, callbacks: OverlayCallbacks = OverlayCallbacks()): LinearLayout {
        val isTv = Android18StyleBuilder.isTelevision(context)
        return if (!isTv) {
            buildPhoneNativeHeadsUpView(context, envelope, callbacks)
        } else {
            buildTv16OverlayView(context, envelope, callbacks)
        }
    }

    /** 1:1 Android 16 / Pixel Material 3 heads-up notification card with swipe-to-dismiss. */
    private fun buildPhoneNativeHeadsUpView(
        context: Context,
        envelope: NotificationEnvelope,
        callbacks: OverlayCallbacks,
    ): LinearLayout {
        val model = buildModel(envelope)
        val density = context.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
        fun dp(v: Int): Int = (v * density + 0.5f).toInt()
        val isDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val surface = if (isDark) 0xF5202124.toInt() else 0xF8F8F9FA.toInt()
        val fg = if (isDark) 0xFFE8EAED.toInt() else 0xFF1F1F1F.toInt()
        val muted = if (isDark) 0xFF9AA0A6.toInt() else 0xFF5F6368.toInt()
        val hairline = if (isDark) 0x18FFFFFF else 0x12000000
        val accent = runCatching { Color.parseColor(model.accentHex) }.getOrDefault(0xFF8AB4F8.toInt())
        val isDe = Locale.getDefault().language.equals("de", ignoreCase = true)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
            background = GoogleTv16OverlayViews.rounded(surface, dp(28), dp(1).coerceAtLeast(1), hairline)
            elevation = dp(10).toFloat()
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }

        // Swipe up or horizontally to dismiss cleanly like Android 16 SystemUI heads-up.
        var downX = 0f
        var downY = 0f
        root.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = ev.rawX; downY = ev.rawY; false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    val dy = (ev.rawY - downY).coerceAtMost(0f)
                    if (abs(dx) > dp(8) || dy < -dp(8)) {
                        v.translationX = dx
                        v.translationY = dy
                        v.alpha = (1f - (maxOf(abs(dx), abs(dy)) / dp(160)).coerceIn(0f, 0.7f))
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (dy < -dp(44) || abs(dx) > dp(96)) {
                        GoogleTv16OverlayViews.animateExit(v, isPhone = true) { callbacks.onDismiss(envelope) }
                    } else {
                        v.animate().translationX(0f).translationY(0f).alpha(1f).setDuration(180L).start()
                    }
                    false
                }
                else -> false
            }
        }

        // Header: circular tinted app icon dot + badge/app name + "· now"
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconCircle = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accent)
            }
        }
        val innerDot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
        }
        iconCircle.addView(innerDot, FrameLayout.LayoutParams(dp(8), dp(8), Gravity.CENTER))
        header.addView(iconCircle, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) })
        val appLabel = model.badgeLabel.lowercase(Locale.getDefault()).replaceFirstChar { it.uppercase() }.ifBlank { "Smart Home" }
        val timeLabel = if (isDe) " · jetzt" else " · now"
        header.addView(GoogleTv16OverlayViews.text(context, "$appLabel$timeLabel", 12f, muted, 1))
        root.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })

        if (model.title.isNotEmpty()) {
            root.addView(GoogleTv16OverlayViews.text(context, model.title, 14.5f, fg, 2, bold = true))
        }
        if (model.message.isNotEmpty()) {
            root.addView(
                GoogleTv16OverlayViews.text(context, model.message, 13.5f, muted, 3),
                matchWrapParams(dp(2)),
            )
        }
        GoogleTv16OverlayViews.buildSegmentedProgress(context, envelope, accent, ::dp)?.let {
            root.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5)).apply { topMargin = dp(8) })
        }

        val holdMs = envelope.escalation?.holdToDismissMs ?: 0L
        if (holdMs > 0L) {
            root.addView(
                GoogleTv16OverlayViews.buildHoldToDismissButton(context, holdMs, accent, surface, fg, ::dp, autoRequestFocus = false) {
                    callbacks.onDismiss(envelope)
                },
                matchWrapParams(dp(8)),
            )
        } else if (model.actions.isNotEmpty() || model.allowSnooze) {
            val actionRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            model.actions.forEach { action ->
                val btn = buildM3TextAction(context, action.label, accent, ::dp) { callbacks.onAction(envelope, action) }
                actionRow.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(4) })
            }
            if (model.allowSnooze && model.actions.size < 3) {
                val label = if (isDe) "Heute Ruhe" else "Mute today"
                actionRow.addView(
                    buildM3TextAction(context, label, muted, ::dp) { callbacks.onSnooze(envelope, SnoozePreset.REST_OF_DAY) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)),
                )
            }
            root.addView(actionRow, matchWrapParams(dp(4)))
        }
        return root
    }

    /** Frosted Google TV 16 corner notification card (subtle 1dp hairline, Roboto sans-serif). */
    private fun buildTv16OverlayView(
        context: Context,
        envelope: NotificationEnvelope,
        callbacks: OverlayCallbacks,
    ): LinearLayout {
        val model = buildModel(envelope)
        val density = context.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
        fun dp(v: Int): Int = (v * density + 0.5f).toInt()
        val accent = runCatching { Color.parseColor(model.accentHex) }.getOrDefault(0xFF38BDF8.toInt())
        val surface = 0xE3141821.toInt()
        val fg = 0xFFF1F5F9.toInt()
        val muted = 0xFFCBD5E1.toInt()
        val subtleBorder = 0x20FFFFFF
        val requireAck = envelope.escalation?.requireAck == true

        val root = object : LinearLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) callbacks.onNavigationFeedback()
                if (event.keyCode == KeyEvent.KEYCODE_BACK && !requireAck) {
                    if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) callbacks.onDismiss(envelope)
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            orientation = if (model.silentHudPill) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = if (model.silentHudPill) Gravity.CENTER_VERTICAL else Gravity.NO_GRAVITY
            val padH = dp(if (model.silentHudPill) 16 else 22)
            val padV = dp(if (model.silentHudPill) 10 else 18)
            setPadding(padH, padV, padH, padV)
            elevation = dp(14).toFloat()
            background = GoogleTv16OverlayViews.rounded(surface, dp(if (model.silentHudPill) 999 else 24), dp(1).coerceAtLeast(1), subtleBorder)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityLiveRegion = if (model.silentHudPill) View.ACCESSIBILITY_LIVE_REGION_NONE else View.ACCESSIBILITY_LIVE_REGION_POLITE
        }

        if (model.silentHudPill) {
            val dotLabel = listOf(model.badgeLabel, model.occurrencePill).filter(String::isNotBlank).joinToString(" ")
            if (dotLabel.isNotEmpty()) {
                root.addView(
                    GoogleTv16OverlayViews.metaDotLabel(context, dotLabel, accent, muted, ::dp),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(10) },
                )
            }
            root.addView(GoogleTv16OverlayViews.text(context, model.title, 14f, fg, 1, bold = true))
            if (model.etaLabel.isNotEmpty()) root.addView(GoogleTv16OverlayViews.text(context, " · ${model.etaLabel}", 12f, muted, 1))
            return root
        }

        GoogleTv16OverlayViews.buildEscalationBanner(context, envelope, accent, ::dp)?.let {
            root.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        } ?: run {
            val label = listOf(model.badgeLabel, model.occurrencePill).filter(String::isNotBlank).joinToString(" ")
            if (label.isNotEmpty()) {
                root.addView(
                    GoogleTv16OverlayViews.metaDotLabel(context, label, accent, muted, ::dp),
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) },
                )
            }
        }
        if (model.title.isNotEmpty()) root.addView(GoogleTv16OverlayViews.text(context, model.title, 18f, fg, 2, bold = true))
        if (model.message.isNotEmpty()) root.addView(GoogleTv16OverlayViews.text(context, model.message, 14f, muted, 4), matchWrapParams(dp(4)))
        if (model.etaLabel.isNotEmpty()) root.addView(GoogleTv16OverlayViews.text(context, model.etaLabel, 12f, 0xFF94A3B8.toInt(), 1), matchWrapParams(dp(8)))
        GoogleTv16OverlayViews.buildSegmentedProgress(context, envelope, accent, ::dp)?.let {
            root.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5)).apply { topMargin = dp(8) })
        }
        GoogleTv16OverlayViews.buildChecklistView(context, envelope, fg, muted, ::dp)?.let {
            root.addView(it, matchWrapParams(dp(6)))
        }
        val holdMs = envelope.escalation?.holdToDismissMs ?: 0L
        if (holdMs > 0L) {
            root.addView(
                GoogleTv16OverlayViews.buildHoldToDismissButton(context, holdMs, accent, surface, fg, ::dp, autoRequestFocus = !model.suppressFocusSteal) {
                    callbacks.onDismiss(envelope)
                },
                matchWrapParams(dp(12)),
            )
        }
        if (model.expandableDetails.isNotEmpty()) {
            val detailTv = GoogleTv16OverlayViews.text(context, model.expandableDetails, 12f, muted, 8).apply { visibility = View.GONE }
            val toggle = buildFocusButton(context, "Show details", surface, fg, dp(999), dp(36)) { btn ->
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
                val btn = buildFocusButton(context, action.label, surface, fg, dp(999), dp(42)) { callbacks.onAction(envelope, action) }
                row.addView(btn, LinearLayout.LayoutParams(0, dp(42), 1f).apply { if (idx > 0) marginStart = dp(8) })
                if (idx == 0 && holdMs <= 0L && !model.suppressFocusSteal) btn.post { btn.requestFocus() }
            }
            root.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)).apply { topMargin = dp(14) })
        }
        if (model.allowSnooze) {
            val isGerman = Locale.getDefault().language.equals("de", ignoreCase = true)
            val footer = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val dayChip = buildSubtleSnoozeChip(context, if (isGerman) "Heute Ruhe" else "Mute today", surface, muted, dp(999), dp(28)) {
                callbacks.onSnooze(envelope, SnoozePreset.REST_OF_DAY)
            }
            val sep = GoogleTv16OverlayViews.text(context, " · ", 11f, Color.argb(120, 148, 163, 184), 1)
            val weekChip = buildSubtleSnoozeChip(context, if (isGerman) "7 Tage Pause" else "Mute 7 days", surface, muted, dp(999), dp(28)) {
                callbacks.onSnooze(envelope, SnoozePreset.ONE_WEEK)
            }
            footer.addView(dayChip)
            footer.addView(sep)
            footer.addView(weekChip)
            root.addView(footer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
                gravity = Gravity.END
            })
        }
        return root
    }

    private fun matchWrapParams(topPx: Int) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = topPx }

    private fun buildM3TextAction(context: Context, label: String, color: Int, dp: (Int) -> Int, onClick: () -> Unit): TextView =
        GoogleTv16OverlayViews.text(context, label, 13.5f, color, 1, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
            minimumHeight = dp(40)
            isClickable = true
            isFocusable = true
            background = GoogleTv16OverlayViews.rounded(Color.TRANSPARENT, dp(999))
            setOnClickListener { onClick() }
        }

    private fun buildFocusButton(context: Context, label: String, surface: Int, fg: Int, radiusPx: Int, minHeightPx: Int, onClick: (TextView) -> Unit): TextView {
        val states = arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_pressed), intArrayOf())
        return GoogleTv16OverlayViews.text(context, label, 13f, fg, 1, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = minHeightPx
            setPadding(28, 0, 28, 0)
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            setTextColor(ColorStateList(states, intArrayOf(surface, surface, fg)))
            background = StateListDrawable().apply {
                addState(states[0], GoogleTv16OverlayViews.rounded(fg, radiusPx))
                addState(states[1], GoogleTv16OverlayViews.rounded(fg, radiusPx))
                addState(states[2], GoogleTv16OverlayViews.rounded(0x1EFFFFFF, radiusPx))
            }
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                }
            }
            setOnClickListener { onClick(this) }
        }
    }

    private fun buildSubtleSnoozeChip(context: Context, label: String, surface: Int, muted: Int, radiusPx: Int, minHeightPx: Int, onClick: () -> Unit): TextView {
        val states = arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_pressed), intArrayOf())
        return GoogleTv16OverlayViews.text(context, label, 11f, muted, 1).apply {
            gravity = Gravity.CENTER
            minHeight = minHeightPx
            setPadding(16, 4, 16, 4)
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            setTextColor(ColorStateList(states, intArrayOf(surface, surface, muted)))
            background = StateListDrawable().apply {
                addState(states[0], GoogleTv16OverlayViews.rounded(0xFFE2E8F0.toInt(), radiusPx))
                addState(states[1], GoogleTv16OverlayViews.rounded(0xFFE2E8F0.toInt(), radiusPx))
                addState(states[2], GoogleTv16OverlayViews.rounded(Color.argb(20, 255, 255, 255), radiusPx))
            }
            setOnClickListener { onClick() }
        }
    }
}
