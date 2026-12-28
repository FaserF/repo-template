// SPDX-License-Identifier: MIT
package de.faserf.wallpaperstyle

import kotlin.math.abs

/**
 * Pure-Kotlin deterministic policy engine for media-adaptive screensaver & lockscreen
 * wallpapers and progressive screensaver power-saving dimming.
 * Shared across Android TV, Android Phone, and Compose Desktop.
 */
object MediaWallpaperPolicy {
    private const val MIN_FULL_BLEED_DIM_PX = 640
    private const val DEEP_POWER_SAVE_MARGIN = 0.05f

    private val MUSIC_PACKAGE_HINTS = setOf(
        "spotify", "music", "tidal", "deezer", "soundcloud", "apple.android.music",
        "bandcamp", "pocketcasts", "antenna", "podcast", "audiobook", "symfonium",
        "finamp", "subsonic", "navidrome", "feishin", "poweramp", "vlc", "foobar",
        "plexamp", "ytmusic", "apps.youtube.music", "amazon.mp3", "qobuz",
    )

    private val VIDEO_PACKAGE_HINTS = setOf(
        "jellyfin", "plex", "netflix", "disney", "primevideo", "amazon.avod",
        "hbo", "max", "crunchyroll", "anime", "twitch", "tiktok", "instagram",
        "kodi", "nova", "mpv", "mxtech", "stremio", "seerr", "cinema",
    )

    /**
     * Returns `true` only when [candidate] represents audio/music playback and never
     * movies, TV series, anime, or general video streams.
     */
    fun isMusicCandidate(candidate: MediaWallpaperCandidate): Boolean {
        return when (candidate.source) {
            MediaWallpaperSource.INTEGRATED_MUSIC -> true
            MediaWallpaperSource.INTEGRATED_CINEMA, MediaWallpaperSource.INTEGRATED_VIDEO -> false
            MediaWallpaperSource.LOCAL_MEDIA_SESSION, MediaWallpaperSource.HA_REMOTE_MEDIA -> {
                val pkg = candidate.packageName.trim().lowercase()
                if (pkg.isEmpty()) return candidate.source == MediaWallpaperSource.HA_REMOTE_MEDIA &&
                    candidate.album.isNotBlank() && candidate.artist.isNotBlank()
                if (VIDEO_PACKAGE_HINTS.any { pkg.contains(it) }) {
                    // Allow explicit music companion apps such as plexamp / youtube music / finamp.
                    MUSIC_PACKAGE_HINTS.any { pkg.contains(it) }
                } else {
                    MUSIC_PACKAGE_HINTS.any { pkg.contains(it) }
                }
            }
        }
    }

    /**
     * Phone home screen must strictly show the OS/user system wallpaper rather than
     * auto-injected media, Jellyfin, or Seerr backdrops.
     */
    fun shouldShowMediaBackdropOnHome(isPhoneMode: Boolean): Boolean = !isPhoneMode

    /**
     * Selects the highest-priority eligible candidate respecting opt-out flags, excluded apps,
     * optional [musicOnly] lockscreen restriction, and STOP (15s) / PAUSED (5m) grace periods.
     * Returns `null` when normal ambient should show.
     */
    fun selectActiveCandidate(
        candidates: Collection<MediaWallpaperCandidate>,
        config: MediaWallpaperPolicyConfig,
        nowMs: Long,
        musicOnly: Boolean = false,
    ): MediaWallpaperCandidate? {
        if (!config.enabled || candidates.isEmpty()) return null

        val excludedLower = config.excludedPackages.mapTo(mutableSetOf()) { it.trim().lowercase() }
        val eligible = candidates.filter { candidate ->
            if (candidate.title.isBlank() && candidate.artist.isBlank()) return@filter false
            if (musicOnly && !isMusicCandidate(candidate)) return@filter false
            if (!config.includeHaRemote && candidate.source == MediaWallpaperSource.HA_REMOTE_MEDIA) return@filter false
            val pkg = candidate.packageName.trim().lowercase()
            if (pkg.isNotEmpty() && pkg in excludedLower) return@filter false

            when (candidate.status) {
                MediaPlaybackStatus.PLAYING -> true
                MediaPlaybackStatus.PAUSED -> isWithinGrace(candidate.updatedAtMs, nowMs, config.pauseGraceMs)
                MediaPlaybackStatus.STOPPED, MediaPlaybackStatus.IDLE ->
                    isWithinGrace(candidate.updatedAtMs, nowMs, config.stopGraceMs)
            }
        }
        if (eligible.isEmpty()) return null

        return eligible.maxWithOrNull(
            compareBy<MediaWallpaperCandidate>(
                { it.source.priority },
                { if (it.status == MediaPlaybackStatus.PLAYING) 1 else 0 },
                { it.updatedAtMs },
            ),
        )
    }

    /** Remaining milliseconds until a paused/stopped candidate expires, or 0 if active/expired. */
    fun remainingGraceMs(
        candidate: MediaWallpaperCandidate,
        config: MediaWallpaperPolicyConfig,
        nowMs: Long,
    ): Long {
        val window = when (candidate.status) {
            MediaPlaybackStatus.PLAYING -> return Long.MAX_VALUE
            MediaPlaybackStatus.PAUSED -> config.pauseGraceMs.coerceAtLeast(0L)
            MediaPlaybackStatus.STOPPED, MediaPlaybackStatus.IDLE -> config.stopGraceMs.coerceAtLeast(0L)
        }
        if (candidate.updatedAtMs <= 0L) return 0L
        return (window - (nowMs - candidate.updatedAtMs).coerceAtLeast(0L)).coerceAtLeast(0L)
    }

    /**
     * Picks full-bleed fanart when the artwork is high-res and matches the screen orientation;
     * otherwise selects an ambient blurred composition suitable for square covers or mismatches.
     */
    fun resolveCompositionMode(
        imageWidth: Int,
        imageHeight: Int,
        isPortraitTarget: Boolean,
        hasDedicatedBackdrop: Boolean,
    ): WallpaperCompositionMode {
        if (imageWidth <= 0 || imageHeight <= 0) return WallpaperCompositionMode.NORMAL_AMBIENT
        if (minOf(imageWidth, imageHeight) < MIN_FULL_BLEED_DIM_PX && !hasDedicatedBackdrop) {
            return WallpaperCompositionMode.AMBIENT_BLUR_COMPOSITE
        }
        val aspect = imageWidth.toFloat() / imageHeight.toFloat()
        val isSquareLike = aspect in 0.78f..1.28f
        if (isSquareLike) return WallpaperCompositionMode.AMBIENT_BLUR_COMPOSITE

        val isLandscapeImage = aspect > 1.28f
        val orientationMatches = (isPortraitTarget && !isLandscapeImage) || (!isPortraitTarget && isLandscapeImage)
        if (hasDedicatedBackdrop && orientationMatches && maxOf(imageWidth, imageHeight) >= MIN_FULL_BLEED_DIM_PX) {
            return WallpaperCompositionMode.FULL_BLEED_FANART
        }
        val targetAspect = if (isPortraitTarget) 9f / 16f else 16f / 9f
        val extremeMismatch = abs(aspect - targetAspect) > 0.75f
        return if (!extremeMismatch && maxOf(imageWidth, imageHeight) >= 960) {
            WallpaperCompositionMode.FULL_BLEED_FANART
        } else {
            WallpaperCompositionMode.AMBIENT_BLUR_COMPOSITE
        }
    }

    /** Guards `WallpaperManager.setBitmap` against thrashing during rapid track skips. */
    fun shouldThrottleWrite(lastWriteMs: Long, nowMs: Long, debounceMs: Long): Boolean {
        if (lastWriteMs <= 0L || debounceMs <= 0L) return false
        return (nowMs - lastWriteMs) in 0L until debounceMs
    }

    /** Builds the HD Jellyfin backdrop URL for a given server base URL and item ID. */
    fun buildJellyfinBackdropUrl(baseUrl: String, itemId: String, maxWidth: Int = 1920): String {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val cleanId = itemId.trim()
        if (cleanBase.isEmpty() || cleanId.isEmpty()) return ""
        return "$cleanBase/Items/$cleanId/Images/Backdrop/0?maxWidth=${maxWidth.coerceIn(640, 3840)}&quality=88"
    }

    /** Builds prioritized YouTube thumbnail URLs from highest resolution to safe fallback. */
    fun buildYouTubeBackdropUrls(videoId: String): List<String> {
        val cleanId = videoId.trim()
        if (cleanId.isEmpty()) return emptyList()
        return listOf(
            "https://i.ytimg.com/vi/$cleanId/maxresdefault.jpg",
            "https://i.ytimg.com/vi/$cleanId/sddefault.jpg",
            "https://i.ytimg.com/vi/$cleanId/hqdefault.jpg",
        )
    }

    /**
     * Computes the brightness multiplier (`minFloor..1.0f`) for progressive screensaver dimming.
     * Returns `1.0f` when opted out (`config.enabled == false`) or before `startAfterMinutes`.
     */
    fun computeAutoDimmingFactor(elapsedMs: Long, config: ScreensaverDimmingConfig): Float {
        if (!config.enabled) return 1.0f
        val safeElapsed = elapsedMs.coerceAtLeast(0L)
        val startMs = config.normalizedStartMs
        if (safeElapsed < startMs) return 1.0f
        val floor = config.normalizedMinBrightness
        val rampMs = config.normalizedRampMs
        val progress = ((safeElapsed - startMs).toFloat() / rampMs.toFloat()).coerceIn(0f, 1f)
        return (1.0f - ((1.0f - floor) * progress)).coerceIn(floor, 1.0f)
    }

    /** True once progressive dimming is enabled and has nearly reached its minimum floor. */
    fun isDeepPowerSave(elapsedMs: Long, config: ScreensaverDimmingConfig): Boolean {
        if (!config.enabled) return false
        return computeAutoDimmingFactor(elapsedMs, config) <= (config.normalizedMinBrightness + DEEP_POWER_SAVE_MARGIN)
    }

    private fun isWithinGrace(updatedAtMs: Long, nowMs: Long, graceMs: Long): Boolean {
        if (updatedAtMs <= 0L || graceMs <= 0L) return false
        val ageMs = (nowMs - updatedAtMs).coerceAtLeast(0L)
        return ageMs <= graceMs
    }
}
