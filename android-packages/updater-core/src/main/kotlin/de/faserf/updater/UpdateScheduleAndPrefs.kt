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

        fun isPrereleaseVersion(version: String): Boolean =
            Regex("""-(dev|alpha|beta|rc|canary|nightly)""", RegexOption.IGNORE_CASE).containsMatchIn(version)
    }
}
