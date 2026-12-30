// SPDX-License-Identifier: MIT
package de.faserf.notify.android.focus

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import de.faserf.notify.focus.AndroidDndFilterMode
import java.util.concurrent.atomic.AtomicLong

/**
 * Wraps Android's [NotificationManager] interruption filter for Focus / DND sync
 * with a 2-second echo guard to avoid feedback loops on bidirectional OS toggles.
 */
class AndroidOsDndDriver(private val context: Context) {
    private val notificationManager: NotificationManager? =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    private val lastAppliedAtMs = AtomicLong(0L)

    fun isNotificationPolicyAccessGranted(): Boolean =
        notificationManager?.isNotificationPolicyAccessGranted == true

    fun isOsDndActive(): Boolean {
        val filter = notificationManager?.currentInterruptionFilter
            ?: return false
        return filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
            filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }

    /** Marks an external ringer/filter write originating from this app so the OS broadcast is ignored as an echo. */
    fun markExternalSelfWrite(nowMs: Long = System.currentTimeMillis()) {
        lastAppliedAtMs.set(nowMs)
    }

    /** Returns true when a filter-changed broadcast likely originated from our own recent write. */
    fun isEchoEvent(nowMs: Long = System.currentTimeMillis()): Boolean =
        isWithinEchoGuard(lastAppliedAtMs.get(), nowMs)

    /**
     * Applies OS Do Not Disturb state if notification policy access is granted.
     * Returns true if the filter call was issued.
     */
    fun applyDndState(
        active: Boolean,
        mode: AndroidDndFilterMode = AndroidDndFilterMode.PRIORITY,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val nm = notificationManager ?: return false
        if (!nm.isNotificationPolicyAccessGranted) return false
        val target = if (active) toInterruptionFilter(mode) else NotificationManager.INTERRUPTION_FILTER_ALL
        if (nm.currentInterruptionFilter == target) return true
        lastAppliedAtMs.set(nowMs)
        nm.setInterruptionFilter(target)
        return true
    }

    /** Maps [AndroidDndFilterMode] to the corresponding [NotificationManager] interruption filter constant. */
    fun toInterruptionFilter(mode: AndroidDndFilterMode): Int = when (mode) {
        AndroidDndFilterMode.PRIORITY -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
        AndroidDndFilterMode.ALARMS -> NotificationManager.INTERRUPTION_FILTER_ALARMS
        AndroidDndFilterMode.NONE -> NotificationManager.INTERRUPTION_FILTER_NONE
    }

    /** Creates a receiver forwarding genuine user OS DND toggles while ignoring recent self-writes. */
    fun createFilterChangedReceiver(onUserToggle: (Boolean) -> Unit): BroadcastReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED) return
                if (isEchoEvent()) return
                onUserToggle(isOsDndActive())
            }
        }

    fun filterChangedIntentFilter(): IntentFilter =
        IntentFilter(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)

    fun createPolicyAccessSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    companion object {
        const val ECHO_GUARD_MS: Long = 2_000L

        internal fun isWithinEchoGuard(appliedAtMs: Long, nowMs: Long): Boolean =
            appliedAtMs > 0L && (nowMs - appliedAtMs) in 0L..ECHO_GUARD_MS
    }
}
