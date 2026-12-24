// SPDX-License-Identifier: MIT
package de.faserf.agy.quota

import de.faserf.agy.model.AgyAccountQuota
import java.time.Instant
import kotlin.math.max

/**
 * Ranks Antigravity accounts by health, plan tier (`Ultra > Pro > Pro Trial > Plus > Free`),
 * and binding effective remaining quota (`min(5h, weekly)`).
 */
object AgyQuotaSmartRanker {
    fun tierPriority(planTier: String): Int = when (planTier.trim().lowercase()) {
        "ultra" -> 5
        "pro" -> 4
        "pro_trial", "trial" -> 3
        "plus" -> 2
        "free" -> 1
        else -> 0
    }

    fun effectiveRemaining(
        gemini5hPct: Double?,
        geminiWeeklyPct: Double?,
    ): Double? = when {
        gemini5hPct != null && geminiWeeklyPct != null -> minOf(gemini5hPct, geminiWeeklyPct)
        gemini5hPct != null -> gemini5hPct
        else -> geminiWeeklyPct
    }

    fun rank(accounts: List<AgyAccountQuota>, allowFree: Boolean = true): List<AgyAccountQuota> {
        return accounts.sortedWith(
            compareByDescending<AgyAccountQuota> { !it.isTosViolation }
                .thenByDescending { it.isHealthy }
                .thenByDescending { allowFree || tierPriority(it.planTier) > 1 }
                .thenByDescending { it.rankTier.takeIf { r -> r > 0 } ?: tierPriority(it.planTier) }
                .thenByDescending { it.effectivePct ?: -1.0 }
                .thenBy { it.email.lowercase() },
        )
    }

    /**
     * Picks the best healthy failover target distinct from [currentEmail], or null if none improves.
     */
    fun recommendBestSwitch(
        accounts: List<AgyAccountQuota>,
        currentEmail: String,
        allowFree: Boolean = true,
    ): AgyAccountQuota? {
        val currentNorm = currentEmail.trim().lowercase()
        val ranked = rank(accounts, allowFree = allowFree)
        return ranked.firstOrNull { acc ->
            acc.email.trim().lowercase() != currentNorm &&
                acc.isHealthy &&
                (allowFree || tierPriority(acc.planTier) > 1)
        }
    }

    /**
     * Formats an ISO-8601 reset timestamp into a concise countdown (`2h 14m`, `3d 4h`, `Ready`).
     */
    fun formatEtaCountdown(isoTimestamp: String?, nowEpochMs: Long = System.currentTimeMillis()): String {
        val clean = isoTimestamp?.trim().orEmpty()
        if (clean.isEmpty()) return ""
        val targetMs = runCatching { Instant.parse(clean).toEpochMilli() }.getOrNull() ?: return ""
        val diffSec = (targetMs - nowEpochMs) / 1000L
        if (diffSec <= 0L) return "Ready"
        val days = diffSec / 86_400L
        val hours = (diffSec % 86_400L) / 3_600L
        val mins = max(1L, (diffSec % 3_600L) / 60L)
        return when {
            days > 0L -> "${days}d ${hours}h"
            hours > 0L -> "${hours}h ${mins}m"
            else -> "${mins}m"
        }
    }
}
