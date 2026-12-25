// SPDX-License-Identifier: MIT
package de.faserf.updater

import android.content.Context

/** User-selectable background update check intervals for WorkManager scheduling. */
enum class UpdateScheduleInterval(val wire: String, val minutes: Long, val labelEn: String, val labelDe: String) {
    HOURLY("hourly", 60L, "Every hour", "Stündlich"),
    SIX_HOURS("6h", 360L, "Every 6 hours", "Alle 6 Stunden"),
    TWELVE_HOURS("12h", 720L, "Every 12 hours", "Alle 12 Stunden"),
    DAILY("daily", 1440L, "Daily", "Täglich"),
    WEEKLY("weekly", 10_080L, "Weekly", "Wöchentlich");

    companion object {
        fun fromWire(value: String?): UpdateScheduleInterval =
            entries.firstOrNull { it.wire.equals(value?.trim(), ignoreCase = true) } ?: DAILY
    }
}

/** Persistent updater settings covering schedule, notifications, metered guard, ignored versions, and channel. */
class UpdatePreferencesStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var scheduleInterval: UpdateScheduleInterval
        get() = UpdateScheduleInterval.fromWire(prefs.getString(KEY_INTERVAL, UpdateScheduleInterval.DAILY.wire))
        set(value) { prefs.edit().putString(KEY_INTERVAL, value.wire).apply() }

    var backgroundNotificationsEnabled: Boolean
        get() = prefs.getBoolean(KEY_BG_NOTIFS, true)
        set(value) { prefs.edit().putBoolean(KEY_BG_NOTIFS, value).apply() }

    var wifiOnlyMeteredGuard: Boolean
        get() = prefs.getBoolean(KEY_METERED_GUARD, true)
        set(value) { prefs.edit().putBoolean(KEY_METERED_GUARD, value).apply() }

    var includePrerelease: Boolean
        get() = prefs.getBoolean(KEY_INCLUDE_PRE, false)
        set(value) { prefs.edit().putBoolean(KEY_INCLUDE_PRE, value).apply() }

    var ignoredVersion: String?
        get() = prefs.getString(KEY_IGNORED_VERSION, null)?.takeIf { it.isNotBlank() }
        set(value) { prefs.edit().putString(KEY_IGNORED_VERSION, value?.trim()?.ifBlank { null }).apply() }

    var lastSeenVersionName: String?
        get() = prefs.getString(KEY_LAST_SEEN_VERSION_NAME, null)?.takeIf { it.isNotBlank() }
        set(value) { prefs.edit().putString(KEY_LAST_SEEN_VERSION_NAME, value?.trim()?.ifBlank { null }).apply() }

    var lastSeenVersionCode: Long
        get() = prefs.getLong(KEY_LAST_SEEN_VERSION_CODE, 0L)
        set(value) { prefs.edit().putLong(KEY_LAST_SEEN_VERSION_CODE, value).apply() }

    var lastSeenReleaseDate: String?
        get() = prefs.getString(KEY_LAST_SEEN_RELEASE_DATE, null)?.takeIf { it.isNotBlank() }
        set(value) { prefs.edit().putString(KEY_LAST_SEEN_RELEASE_DATE, value?.trim()?.ifBlank { null }).apply() }

    var lastUpdateModalDismissedAtMs: Long
        get() = prefs.getLong(KEY_MODAL_DISMISSED_AT, 0L)
        set(value) { prefs.edit().putLong(KEY_MODAL_DISMISSED_AT, value).apply() }

    var lastUpdateModalDismissedVersion: String?
        get() = prefs.getString(KEY_MODAL_DISMISSED_VER, null)?.takeIf { it.isNotBlank() }
        set(value) { prefs.edit().putString(KEY_MODAL_DISMISSED_VER, value?.trim()?.ifBlank { null }).apply() }

    fun recordInstalledVersion(versionName: String, versionCode: Long, releaseDate: String? = null) {
        prefs.edit()
            .putString(KEY_LAST_SEEN_VERSION_NAME, versionName.trim().removePrefix("v").ifBlank { null })
            .putLong(KEY_LAST_SEEN_VERSION_CODE, versionCode)
            .apply {
                if (!releaseDate.isNullOrBlank()) {
                    putString(KEY_LAST_SEEN_RELEASE_DATE, releaseDate.trim())
                }
            }
            .apply()
    }

    fun markUpdateModalDismissed(version: String, nowMs: Long = System.currentTimeMillis()) {
        prefs.edit()
            .putString(KEY_MODAL_DISMISSED_VER, version.trim().removePrefix("v").ifBlank { null })
            .putLong(KEY_MODAL_DISMISSED_AT, nowMs)
            .apply()
    }

    fun shouldShowUpdateModal(
        candidateVersion: String,
        nowMs: Long = System.currentTimeMillis(),
        cooldownMs: Long = DEFAULT_MODAL_COOLDOWN_MS,
    ): Boolean {
        val candidate = candidateVersion.trim().removePrefix("v")
        if (candidate.isEmpty()) return false
        if (isIgnored(candidate)) return false
        val dismissedVer = lastUpdateModalDismissedVersion
        val dismissedAt = lastUpdateModalDismissedAtMs
        if (dismissedVer != null && dismissedAt > 0L) {
            val cmp = VersionPrecedence.compare(candidate, dismissedVer)
            if (cmp != null && cmp > 0) return true
            if (nowMs - dismissedAt in 0L until cooldownMs) return false
        }
        return true
    }

    fun rememberLatestSeen(version: String?, isPrerelease: Boolean) {
        prefs.edit()
            .putString(KEY_LATEST_SEEN, version?.trim()?.ifBlank { null })
            .putBoolean(KEY_LATEST_SEEN_PRE, isPrerelease)
            .apply()
    }

    fun lastSeenLatest(): String? {
        val ver = prefs.getString(KEY_LATEST_SEEN, null)?.takeIf { it.isNotBlank() } ?: return null
        return ver.takeIf { prefs.getBoolean(KEY_LATEST_SEEN_PRE, false) == includePrerelease }
    }

    /**
     * Persists pre-release opt-in once when running a dev/alpha/beta/rc build so upgrading in-place
     * to a later stable build doesn't silently drop the user off the pre-release channel.
     */
    fun persistDevChannelIfNeeded(installedVersion: String) {
        if (prefs.getBoolean(KEY_DEV_PINNED, false)) return
        if (isPrereleaseVersion(installedVersion)) {
            prefs.edit()
                .putBoolean(KEY_INCLUDE_PRE, true)
                .putBoolean(KEY_DEV_PINNED, true)
                .apply()
        }
    }

    fun isIgnored(candidateVersion: String): Boolean {
        val ignored = ignoredVersion ?: return false
        val cmp = VersionPrecedence.compare(candidateVersion, ignored) ?: return false
        return cmp <= 0
    }

    companion object {
        private const val PREFS_NAME = "faserf_updater_prefs"
        private const val KEY_INTERVAL = "schedule_interval"
        private const val KEY_BG_NOTIFS = "bg_notifications"
        private const val KEY_METERED_GUARD = "metered_guard"
        private const val KEY_INCLUDE_PRE = "include_prerelease"
        private const val KEY_IGNORED_VERSION = "ignored_version"
        private const val KEY_LATEST_SEEN = "latest_seen"
        private const val KEY_LATEST_SEEN_PRE = "latest_seen_pre"
        private const val KEY_DEV_PINNED = "dev_channel_pinned"
        private const val KEY_LAST_SEEN_VERSION_NAME = "last_seen_version_name"
        private const val KEY_LAST_SEEN_VERSION_CODE = "last_seen_version_code"
        private const val KEY_LAST_SEEN_RELEASE_DATE = "last_seen_release_date"
        private const val KEY_MODAL_DISMISSED_AT = "modal_dismissed_at_ms"
        private const val KEY_MODAL_DISMISSED_VER = "modal_dismissed_version"
        const val DEFAULT_MODAL_COOLDOWN_MS = 12L * 3_600_000L

        fun isPrereleaseVersion(version: String): Boolean =
            Regex("""-(dev|alpha|beta|rc|canary|nightly)""", RegexOption.IGNORE_CASE).containsMatchIn(version)
    }
}
