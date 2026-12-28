// SPDX-License-Identifier: MIT
package de.faserf.common.widgets

/** Pure EN/DE freshness & staleness helpers shared across TV, Phone, and Glance widgets. */
object WidgetFreshnessFormatter {
    fun isStale(
        updatedAtEpochMs: Long,
        nowEpochMs: Long = System.currentTimeMillis(),
        staleAfterMs: Long = WidgetDesignSpec.STALE_THRESHOLD_MS,
    ): Boolean = updatedAtEpochMs > 0L && (nowEpochMs - updatedAtEpochMs) > staleAfterMs

    fun formatRelativeAge(
        updatedAtEpochMs: Long,
        german: Boolean,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): String {
        if (updatedAtEpochMs <= 0L) return ""
        val deltaSec = ((nowEpochMs - updatedAtEpochMs).coerceAtLeast(0L)) / 1_000L
        return when {
            deltaSec < 45L -> if (german) "Gerade eben" else "Just now"
            deltaSec < 3_600L -> {
                val mins = (deltaSec / 60L).coerceAtLeast(1L)
                if (german) "vor $mins Min." else "${mins}m ago"
            }
            deltaSec < 86_400L -> {
                val hours = (deltaSec / 3_600L).coerceAtLeast(1L)
                if (german) "vor $hours Std." else "${hours}h ago"
            }
            else -> {
                val days = (deltaSec / 86_400L).coerceAtLeast(1L)
                if (german) "vor $days T." else "${days}d ago"
            }
        }
    }

    fun formatUpdatedLabel(
        updatedAtEpochMs: Long,
        german: Boolean,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): String {
        val age = formatRelativeAge(updatedAtEpochMs, german, nowEpochMs)
        if (age.isEmpty()) return ""
        return if (german) "Aktualisiert $age" else "Updated $age"
    }
}
