package de.faserf.mediacore.cache

enum class PrefetchTier(val priority: Int) {
    NEXT(0),
    QUEUE_HEAD(1),
    RECENT_FAV(2),
    PLAYLIST_TOP(3),
    HOME_SHELF(4),
    RELATED(5),
    DEEP(6),
}

data class PrefetchRequest(
    val trackId: String,
    val tier: PrefetchTier,
    val estimatedBytes: Long,
)

data class BackgroundBudget(
    val wifiMaxBytes: Long = 512L * 1024L * 1024L,
    val cellularMaxBytes: Long = 32L * 1024L * 1024L,
    val isMetered: Boolean = false,
    val usedBytes: Long = 0L,
) {
    fun remainingBytes(): Long {
        val cap = if (isMetered) cellularMaxBytes else wifiMaxBytes
        return (cap - usedBytes).coerceAtLeast(0L)
    }
}

/**
 * 7-tier predictive cache planner with `2_000ms` context coalescing, cellular/Wi-Fi budget,
 * and thermal throttling (`THERMAL_STATUS_MODERATE = 2` pauses prefetch).
 */
class PredictiveCachePlanner(
    private val coalesceWindowMs: Long = 2_000L,
) {
    private var lastContextChangeMs: Long = 0L

    fun onContextChanged(nowMs: Long) {
        lastContextChangeMs = nowMs
    }

    fun isThermalThrottled(thermalStatus: Int): Boolean = thermalStatus >= THERMAL_STATUS_MODERATE

    fun plan(
        candidates: List<PrefetchRequest>,
        budget: BackgroundBudget,
        thermalStatus: Int,
        nowMs: Long,
        alreadyCachedIds: Set<String> = emptySet(),
    ): List<PrefetchRequest> {
        if (isThermalThrottled(thermalStatus)) return emptyList()
        if (lastContextChangeMs > 0L && nowMs - lastContextChangeMs < coalesceWindowMs) return emptyList()

        var remaining = budget.remainingBytes()
        val chosen = mutableListOf<PrefetchRequest>()
        for (req in candidates.sortedBy { it.tier.priority }) {
            if (req.trackId in alreadyCachedIds) continue
            if (budget.isMetered && req.tier.priority > PrefetchTier.QUEUE_HEAD.priority) continue
            if (req.estimatedBytes > remaining) continue
            chosen.add(req)
            remaining -= req.estimatedBytes
        }
        return chosen
    }

    companion object {
        const val THERMAL_STATUS_MODERATE = 2
    }
}
