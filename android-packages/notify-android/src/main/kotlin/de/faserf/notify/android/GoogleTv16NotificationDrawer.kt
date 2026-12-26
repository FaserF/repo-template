// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotificationSource
import de.faserf.notify.NotifyAction
import java.util.Locale

enum class NotificationCenterTab(val wireName: String, val labelEn: String, val labelDe: String) {
    ACTIVE("active", "Active", "Aktiv"),
    DIGEST("digest", "AI Drafts & Digest", "KI-Entwürfe & Digest"),
    SNOOZED("snoozed", "Snoozed", "Zurückgestellt"),
    DISMISSED("dismissed", "Dismissed 7d", "Verworfen (7 T.)"),
}

data class DrawerCallbacks(
    val onSelectTab: (NotificationCenterTab) -> Unit = {},
    val onSelectSource: (NotificationSource?) -> Unit = {},
    val onAction: (NotificationEnvelope, NotifyAction) -> Unit = { _, _ -> },
    val onDismiss: (NotificationEnvelope) -> Unit = {},
    val onRestore: (NotificationEnvelope) -> Unit = {},
    val onApproveReflex: (NotificationEnvelope, Boolean) -> Unit = { _, _ -> },
    val onClose: () -> Unit = {},
)

/**
 * Authentic Google TV 16 right-side Slide-Over Notification Center Drawer replacing the stock TV
 * Notification Center. Supports 4 unified tabs (`Active`, `AI Drafts & Digest`, `Snoozed`,
 * `Dismissed 7d`), cross-device source filters, D-Pad navigation, Draft Reply preview,
 * Reflex Approval (`Allow next time?`), and 1-tap Restore.
 */
object GoogleTv16NotificationDrawer {
    fun buildView(
        context: Context,
        activeTab: NotificationCenterTab,
        activeSource: NotificationSource?,
        items: List<NotificationEnvelope>,
        callbacks: DrawerCallbacks = DrawerCallbacks(),
    ): LinearLayout {
        val density = context.resources.displayMetrics.density.takeIf { it > 0f } ?: 1f
        val dp: (Int) -> Int = { v -> (v * density + 0.5f).toInt() }
        val de = Locale.getDefault().language.equals("de", ignoreCase = true)
        val surface = 0xF50A0F1A.toInt()
        val cardBg = 0xCC161F30.toInt()
        val fg = 0xFFF1F5F9.toInt()
        val muted = 0xFF94A3B8.toInt()
        val accent = 0xFF38BDF8.toInt()

        val root = object : LinearLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                    callbacks.onClose()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(16))
            background = GoogleTv16OverlayViews.rounded(surface, dp(24), 2, 0x33FFFFFF)
        }

        // Header
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                GoogleTv16OverlayViews.text(context, if (de) "Benachrichtigungen" else "Notifications", 20f, fg, 1),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(
                chipButton(context, if (de) "Schließen" else "Close", accent, surface, fg, dp) { callbacks.onClose() },
            )
        }
        root.addView(header)

        // 4 Tabs
        val tabRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            NotificationCenterTab.entries.forEachIndexed { idx, tab ->
                val selected = tab == activeTab
                val label = if (de) tab.labelDe else tab.labelEn
                addView(
                    chipButton(context, label, if (selected) accent else muted, if (selected) surface else cardBg, if (selected) fg else muted, dp) {
                        callbacks.onSelectTab(tab)
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply {
                        if (idx > 0) marginStart = dp(6)
                    },
                )
            }
        }
        root.addView(tabRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

        // Source filter chips
        val filterRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            val sources: List<Pair<NotificationSource?, String>> = listOf(
                null to (if (de) "Alle" else "All"),
                NotificationSource.NATIVE to "Phone",
                NotificationSource.HA to "HA",
                NotificationSource.WINDOWS to "Windows",
                NotificationSource.REDROID to "Redroid",
            )
            sources.forEachIndexed { idx, (src, lbl) ->
                val selected = src == activeSource
                addView(
                    chipButton(context, lbl, if (selected) accent else 0xFF64748B.toInt(), cardBg, if (selected) fg else muted, dp) {
                        callbacks.onSelectSource(src)
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)).apply {
                        if (idx > 0) marginStart = dp(6)
                    },
                )
            }
        }
        root.addView(filterRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        // Items
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val filtered = if (activeSource == null) items else items.filter { it.source == activeSource }
        if (filtered.isEmpty()) {
            list.addView(
                GoogleTv16OverlayViews.text(context, if (de) "Keine Einträge in diesem Reiter." else "No notifications in this tab.", 14f, muted, 2),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(24) },
            )
        } else {
            filtered.forEach { env ->
                list.addView(buildCard(context, env, activeTab, cardBg, fg, muted, surface, accent, de, dp, callbacks))
            }
        }
        val scroll = ScrollView(context).apply { addView(list) }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(12) })
        return root
    }

    private fun buildCard(
        context: Context,
        env: NotificationEnvelope,
        tab: NotificationCenterTab,
        cardBg: Int,
        fg: Int,
        muted: Int,
        surface: Int,
        accent: Int,
        de: Boolean,
        dp: (Int) -> Int,
        callbacks: DrawerCallbacks,
    ): LinearLayout {
        val envAccent = runCatching { Color.parseColor(env.resolvedAccentHex) }.getOrDefault(accent)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GoogleTv16OverlayViews.rounded(cardBg, dp(16), 1, Color.argb(110, Color.red(envAccent), Color.green(envAccent), Color.blue(envAccent)))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
            val meta = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(GoogleTv16OverlayViews.pill(context, env.source.wireName.uppercase(), envAccent, dp(6)))
                if (env.badge.isNotBlank()) addView(GoogleTv16OverlayViews.pill(context, env.badge.uppercase(), muted, dp(6)))
            }
            addView(meta)
            addView(GoogleTv16OverlayViews.text(context, env.title.ifBlank { env.message }, 15f, fg, 2), wrapTop(dp(6)))
            if (env.title.isNotBlank() && env.message.isNotBlank()) {
                addView(GoogleTv16OverlayViews.text(context, env.message, 13f, 0xFFCBD5E1.toInt(), 3), wrapTop(dp(3)))
            }
            env.aiDraftReply?.let { draft ->
                addView(GoogleTv16OverlayViews.text(context, (if (de) "Entwurf: " else "Draft: ") + draft.text, 12f, 0xFFA78BFA.toInt(), 3), wrapTop(dp(6)))
            }
            env.aiReflexPrompt?.let { reflex ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(GoogleTv16OverlayViews.text(context, reflex.question, 12f, 0xFFFBBF24.toInt(), 2), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(chipButton(context, if (de) "Erlauben" else "Allow", 0xFF10B981.toInt(), surface, fg, dp) { callbacks.onApproveReflex(env, true) })
                }
                addView(row, wrapTop(dp(6)))
            }
            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                if (tab == NotificationCenterTab.DISMISSED) {
                    addView(chipButton(context, if (de) "Wiederherstellen" else "Restore", envAccent, surface, fg, dp) { callbacks.onRestore(env) })
                } else {
                    env.actions.take(2).forEachIndexed { idx, act ->
                        addView(
                            chipButton(context, act.label, GoogleTv16OverlayViews.actionAccent(act, envAccent), surface, fg, dp) {
                                callbacks.onAction(env, act)
                            },
                            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply { if (idx > 0) marginStart = dp(6) },
                        )
                    }
                    addView(
                        chipButton(context, if (de) "Verwerfen" else "Dismiss", muted, surface, fg, dp) { callbacks.onDismiss(env) },
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply { marginStart = dp(6) },
                    )
                }
            }
            addView(btnRow, wrapTop(dp(8)))
        }
    }

    private fun wrapTop(px: Int) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px }

    private fun chipButton(context: Context, label: String, accent: Int, surface: Int, fg: Int, dp: (Int) -> Int, onClick: () -> Unit): TextView {
        val states = arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_pressed), intArrayOf())
        return TextView(context).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            setPadding(dp(12), dp(4), dp(12), dp(4))
            setTextColor(android.content.res.ColorStateList(states, intArrayOf(surface, surface, fg)))
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(states[0], GoogleTv16OverlayViews.rounded(fg, dp(10), 2, accent))
                addState(states[1], GoogleTv16OverlayViews.rounded(fg, dp(10), 2, accent))
                addState(states[2], GoogleTv16OverlayViews.rounded(Color.argb(40, Color.red(accent), Color.green(accent), Color.blue(accent)), dp(10), 1, accent))
            }
            setOnClickListener { onClick() }
        }
    }
}
