// SPDX-License-Identifier: MIT
package de.faserf.wallpaperstyle

/**
 * Media playback sources ranked by priority for adaptive screensaver & lockscreen wallpapers.
 * Higher [priority] always overrides lower-priority sources when active.
 */
enum class MediaWallpaperSource(val priority: Int) {
    INTEGRATED_MUSIC(100),
    INTEGRATED_CINEMA(95),
    INTEGRATED_VIDEO(90),
    LOCAL_MEDIA_SESSION(70),
    HA_REMOTE_MEDIA(40),
}

/** Normalized playback status used for grace-period evaluation across all media sources. */
enum class MediaPlaybackStatus {
    PLAYING,
    PAUSED,
    STOPPED,
    IDLE,
}

/** Visual rendering mode selected based on target orientation and source image dimensions. */
enum class WallpaperCompositionMode {
    FULL_BLEED_FANART,
    AMBIENT_BLUR_COMPOSITE,
    NORMAL_AMBIENT,
}

/** Snapshot of an active or recently stopped media item competing for wallpaper control. */
data class MediaWallpaperCandidate(
    val title: String,
    val artist: String,
    val album: String = "",
    val source: MediaWallpaperSource,
    val packageName: String = "",
    val backdropUrl: String = "",
    val artworkUrl: String = "",
    val accentArgb: Int? = null,
    val status: MediaPlaybackStatus = MediaPlaybackStatus.PLAYING,
    val updatedAtMs: Long = 0L,
) {
    val identityKey: String
        get() = listOf(
            source.name,
            packageName.trim().lowercase(),
            artist.trim().lowercase(),
            title.trim().lowercase(),
            album.trim().lowercase(),
        ).joinToString("|")
}

/** Opt-out policy parameters governing source selection, grace periods, and skip throttling. */
data class MediaWallpaperPolicyConfig(
    val enabled: Boolean = true,
    val includeHaRemote: Boolean = true,
    val stopGraceMs: Long = 15_000L,
    val pauseGraceMs: Long = 300_000L,
    val skipDebounceMs: Long = 3_000L,
    val excludedPackages: Set<String> = DEFAULT_EXCLUDED_PACKAGES,
) {
    companion object {
        val DEFAULT_EXCLUDED_PACKAGES: Set<String> = setOf(
            "com.android.chrome",
            "org.mozilla.firefox",
            "com.brave.browser",
            "com.google.android.dialer",
            "com.google.android.apps.recorder",
            "com.whatsapp",
            "com.whatsapp.w4b",
            "org.telegram.messenger",
            "org.telegram.messenger.web",
            "org.telegram.messenger.beta",
            "org.telegram.plus",
            "org.thunderdog.challegram",
            "tw.nekomimi.nekogram",
        )

        val DEFAULT_EXCLUDED_CSV: String = DEFAULT_EXCLUDED_PACKAGES.sorted().joinToString(",")

        fun parseExcludedPackages(csv: String): Set<String> =
            csv.split(',', ';', '\n')
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .toSet()
    }
}

/** Opt-out configuration for progressive screensaver power-saving auto-dimming. */
data class ScreensaverDimmingConfig(
    val enabled: Boolean = true,
    val startAfterMinutes: Int = 10,
    val rampDurationMinutes: Int = 20,
    val minBrightnessPercent: Int = 30,
) {
    val normalizedMinBrightness: Float
        get() = ((minBrightnessPercent.coerceIn(5, 100) - 15).coerceIn(5, 100) / 100f)

    val normalizedStartMs: Long
        get() = startAfterMinutes.coerceIn(0, 120) * 60_000L

    val normalizedRampMs: Long
        get() = rampDurationMinutes.coerceIn(1, 120) * 60_000L
}
