// SPDX-License-Identifier: MIT
package de.faserf.updater

/**
 * Shared 3-tier auto-update policy across Android TV, Android Phone, Compose Desktop, and Web.
 */
enum class UpdateAutoPolicy(val wire: String, val labelEn: String, val labelDe: String) {
    CHECK_NOTIFY("check_notify", "Check & Notify", "Prüfen & Benachrichtigen"),
    BACKGROUND_DOWNLOAD("background_download", "Background Download", "Im Hintergrund laden"),
    AUTO_INSTALL("auto_install", "Full Auto-Update", "Autom. installieren (Silent)");

    companion object {
        fun fromWire(value: String?): UpdateAutoPolicy =
            entries.firstOrNull { it.wire.equals(value?.trim(), ignoreCase = true) } ?: CHECK_NOTIFY
    }
}

/**
 * Shared notification mode across Android, Desktop, and Web.
 */
enum class UpdateNotifyMode(val wire: String, val labelEn: String, val labelDe: String) {
    OS_AND_BADGE("os_and_badge", "OS & Badge", "OS & Badge"),
    IN_APP_ONLY("in_app_only", "In-App Only", "Nur In-App"),
    SILENT("silent", "Silent", "Lautlos");

    companion object {
        fun fromWire(value: String?): UpdateNotifyMode =
            entries.firstOrNull { it.wire.equals(value?.trim(), ignoreCase = true) } ?: OS_AND_BADGE
    }
}

/**
 * Shared, pure-Kotlin policy rules for 3-way channel selection (`stable` / `beta` / `dev`),
 * check cadence normalization (`4h` auto-default when entering `dev`), and snooze/skip checks.
 */
object UpdatePolicyRules {
    const val DEFAULT_CHANNEL_WIRE = "stable"
    const val DEFAULT_INTERVAL_HOURS = 24
    const val DEV_DEFAULT_INTERVAL_HOURS = 4
    val ALLOWED_INTERVAL_HOURS: List<Int> = listOf(0, 4, 6, 12, 24)

    fun normalizeChannel(raw: String?): UpdateChannel = when (raw?.trim()?.lowercase()) {
        "beta", "rc", "prerelease" -> UpdateChannel.BETA
        "dev", "nightly", "alpha" -> UpdateChannel.DEV
        else -> UpdateChannel.STABLE
    }

    /**
     * Migrates a legacy binary `includePrerelease` flag to a 3-way channel without skipping `BETA`.
     */
    fun migrateLegacyPrereleaseFlag(includePrerelease: Boolean): UpdateChannel =
        if (includePrerelease) UpdateChannel.BETA else UpdateChannel.STABLE

    fun normalizeIntervalHours(hours: Int): Int =
        if (hours in ALLOWED_INTERVAL_HOURS) hours else DEFAULT_INTERVAL_HOURS

    /** Switching into `dev` automatically promotes the check interval to `4h` unless overridden. */
    fun effectiveIntervalForChannelChange(
        previous: UpdateChannel,
        next: UpdateChannel,
        currentIntervalHours: Int,
        explicitIntervalHours: Int? = null,
    ): Int {
        if (explicitIntervalHours != null) return normalizeIntervalHours(explicitIntervalHours)
        if (next == UpdateChannel.DEV && previous != UpdateChannel.DEV) return DEV_DEFAULT_INTERVAL_HOURS
        return normalizeIntervalHours(currentIntervalHours)
    }

    fun isSnoozed(snoozedUntilMs: Long, nowMs: Long): Boolean =
        snoozedUntilMs > 0L && nowMs < snoozedUntilMs

    fun shouldSkipVersion(
        candidate: String,
        ignoredVersion: String?,
        snoozedUntilMs: Long,
        nowMs: Long,
    ): Boolean {
        val clean = candidate.trim().removePrefix("v").removePrefix("V")
        if (!ignoredVersion.isNullOrBlank()) {
            val ignoredClean = ignoredVersion.trim().removePrefix("v").removePrefix("V")
            if (ignoredClean.equals(clean, ignoreCase = true)) return true
        }
        return isSnoozed(snoozedUntilMs, nowMs)
    }

    fun channelLabel(channel: UpdateChannel, isGerman: Boolean = false): String = when (channel) {
        UpdateChannel.STABLE -> if (isGerman) "Stabil" else "Stable"
        UpdateChannel.BETA -> "Beta"
        UpdateChannel.DEV -> "Dev"
    }

    fun cadenceLabel(hours: Int, isGerman: Boolean = false): String = when (hours) {
        0 -> if (isGerman) "Manuell" else "Manual"
        else -> if (isGerman) "Alle ${hours}h" else "Every ${hours}h"
    }
}
