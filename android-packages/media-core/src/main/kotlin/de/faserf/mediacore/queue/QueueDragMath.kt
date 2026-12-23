package de.faserf.mediacore.queue

/**
 * Partition-safe queue drag reconciliation & quadratic edge auto-scroll math (Wave 6A spec 01).
 * Absorbs out-of-order intermediate server reports during drag settle (`GRACE_MS = 1500`, `MAX_MS = 10000`).
 */
object QueueDragMath {
    const val GRACE_MS: Long = 1_500L
    const val MAX_MS: Long = 10_000L

    data class PendingMove(
        val expectedOrder: List<String>,
        val createdAtMs: Long,
        val lastReportAtMs: Long = createdAtMs,
    )

    fun moveItem(order: List<String>, fromIndex: Int, toIndex: Int): List<String> {
        if (fromIndex !in order.indices || toIndex !in order.indices || fromIndex == toIndex) return order
        val copy = order.toMutableList()
        val item = copy.removeAt(fromIndex)
        copy.add(toIndex, item)
        return copy
    }

    /**
     * Returns the display order given a server report and an optional optimistic [pending] move.
     * Drops [pending] once the server confirms [expectedOrder] or the max window expires.
     */
    fun reconcile(
        serverOrder: List<String>,
        pending: PendingMove?,
        nowMs: Long,
    ): Pair<List<String>, PendingMove?> {
        if (pending == null) return serverOrder to null
        if (serverOrder == pending.expectedOrder) return serverOrder to null
        val ageMs = nowMs - pending.createdAtMs
        if (ageMs >= MAX_MS) return serverOrder to null
        if (ageMs >= GRACE_MS && nowMs - pending.lastReportAtMs >= GRACE_MS) {
            return serverOrder to null
        }
        return pending.expectedOrder to pending.copy(lastReportAtMs = nowMs)
    }

    /** Quadratic edge auto-scroll speed: `maxSpeed * (0.20 + 0.80 * t^2)`. */
    fun edgeAutoScrollSpeed(normalizedProximity: Float, maxSpeedPxPerSec: Float): Float {
        val t = normalizedProximity.coerceIn(0f, 1f)
        if (t <= 0f) return 0f
        return maxSpeedPxPerSec * (0.20f + 0.80f * t * t)
    }
}
