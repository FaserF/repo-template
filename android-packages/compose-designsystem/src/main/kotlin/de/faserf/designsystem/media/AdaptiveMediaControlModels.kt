// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

/**
 * Dynamic control profile adapting both the compact Phone bottom Media Control pill
 * and the expanded remote sheet to the active media type and TV app.
 */
enum class MediaControlKind {
    MUSIC,
    VIDEO_YT,
    MOVIE_SERIES,
    PODCAST,
    LIVE_TV,
    TV_REMOTE_GENERIC,
}

/** True when artwork should render in 16:9 widescreen format (Video, Movie/Series, Live TV). */
fun MediaControlKind.isWidescreenArtwork(): Boolean =
    this == MediaControlKind.VIDEO_YT ||
        this == MediaControlKind.MOVIE_SERIES ||
        this == MediaControlKind.LIVE_TV

/**
 * Device class targeted by a [NowPlayingEnvelope].
 */
enum class TargetDeviceKind {
    LOCAL,
    TV,
    DESKTOP,
}

private val PODCAST_PACKAGES = setOf(
    "au.com.shiftyjelly.pocketcasts",
    "com.bambuna.podcastaddict",
    "de.danoeh.antennapod",
    "com.google.android.apps.podcasts",
    "com.pocketcasts.android",
    "fm.player",
    "com.overcast",
)

private val VIDEO_YT_PACKAGES = setOf(
    "org.smarttube.stable",
    "org.smarttube.beta",
    "com.teamsmart.videomanager.tv",
    "com.google.android.youtube",
    "com.google.android.youtube.tv",
    "app.revanced.android.youtube",
    "app.rvx.android.youtube",
    "com.google.android.youtube.tvkids",
)

private val MUSIC_PACKAGES = setOf(
    "com.spotify.music",
    "com.spotify.tv.android",
    "com.google.android.apps.youtube.music",
    "com.google.android.youtube.tvmusic",
    "org.jellyfin.music",
    "com.apple.android.music",
    "deezer.android.app",
    "com.aspiro.tidal",
    "com.soundcloud.android",
)

private val MOVIE_SERIES_PACKAGES = setOf(
    "com.edde746.plezy",
    "org.jellyfin.androidtv",
    "org.jellyfin.mobile",
    "com.netflix.ninja",
    "com.netflix.mediaclient",
    "com.disney.disneyplus",
    "com.amazon.amazonvideo.livingroom",
    "com.amazon.avod.thirdpartyclient",
    "com.plexapp.android",
    "com.hbo.hbonow",
    "com.wbd.stream",
    "com.apple.atve.androidtv.appletv",
    "com.crunchyroll.crunchyroid",
    "de.prosiebensat1digital.seventv",
    "de.sky.online",
    "de.rtl.tvnow",
    "com.zdf.android.mediathek",
    "de.swr.ard.avp.mobile.android.amazon",
    "com.ardmediathek",
    "de.waipu.tv",
    "com.zattoo.player",
)

private val LIVE_TV_PACKAGES = setOf(
    "de.waipu.tv",
    "com.zattoo.player",
    "ar.tvplayer.tv",
    "com.nst.iptvsmarters",
    "com.nst.iptvsmarterstvbox",
    "de.telekom.entertaintv.tv",
)

private const val LONG_FORM_DURATION_MS = 25L * 60_000L

/**
 * Classifies active local or remote playback into a dynamic [MediaControlKind].
 */
fun classifyMediaControlKind(
    packageName: String,
    source: NowPlayingSource,
    title: String = "",
    subtitle: String = "",
    durationMs: Long = 0L,
    isLive: Boolean = false,
): MediaControlKind {
    val pkg = packageName.trim().lowercase()
    val meta = "$title $subtitle".lowercase()

    if (isLive || pkg in LIVE_TV_PACKAGES || (durationMs <= 0L && (meta.contains("live tv") || meta.contains("live-tv") || meta.contains("livestream")))) {
        return MediaControlKind.LIVE_TV
    }
    if (pkg in PODCAST_PACKAGES || meta.contains("podcast") || meta.contains("hörbuch") || meta.contains("audiobook")) {
        return MediaControlKind.PODCAST
    }
    if (pkg in MUSIC_PACKAGES || source == NowPlayingSource.MUSIC) {
        return MediaControlKind.MUSIC
    }
    if (pkg in MOVIE_SERIES_PACKAGES || source == NowPlayingSource.CINEMA) {
        return MediaControlKind.MOVIE_SERIES
    }
    if (
        pkg in VIDEO_YT_PACKAGES ||
        pkg.startsWith("org.smarttube.") ||
        pkg.startsWith("com.google.android.youtube") ||
        source == NowPlayingSource.VIDEO
    ) {
        return if (durationMs >= LONG_FORM_DURATION_MS) MediaControlKind.MOVIE_SERIES else MediaControlKind.VIDEO_YT
    }
    if (pkg.startsWith("com.spotify.")) {
        return MediaControlKind.MUSIC
    }
    if (pkg.startsWith("com.netflix.") || pkg.startsWith("com.disney.") || pkg.startsWith("com.amazon.amazonvideo")) {
        return MediaControlKind.MOVIE_SERIES
    }
    if (durationMs >= LONG_FORM_DURATION_MS && title.isNotBlank()) {
        return MediaControlKind.MOVIE_SERIES
    }
    if (source == NowPlayingSource.REMOTE_DEVICE && title.isBlank()) {
        return MediaControlKind.TV_REMOTE_GENERIC
    }
    if (title.isBlank() && pkg.isNotBlank()) {
        return MediaControlKind.TV_REMOTE_GENERIC
    }
    return when (source) {
        NowPlayingSource.REMOTE_DEVICE -> if (durationMs > 0L) MediaControlKind.VIDEO_YT else MediaControlKind.TV_REMOTE_GENERIC
        NowPlayingSource.SYSTEM_MEDIA -> MediaControlKind.MUSIC
        NowPlayingSource.NONE -> MediaControlKind.TV_REMOTE_GENERIC
        else -> MediaControlKind.MUSIC
    }
}

/**
 * Returns a concise human-readable app label for known TV and phone media packages.
 */
fun friendlyAppLabel(packageName: String, fallback: String = ""): String {
    val pkg = packageName.trim().lowercase()
    return when {
        pkg.startsWith("com.edde746.plezy") -> "Plezy"
        pkg.startsWith("org.jellyfin") -> "Jellyfin"
        pkg.startsWith("org.smarttube") || pkg.startsWith("com.teamsmart.videomanager") -> "SmartTube"
        pkg.startsWith("com.netflix") -> "Netflix"
        pkg.startsWith("com.google.android.youtube.tvmusic") || pkg.startsWith("com.google.android.apps.youtube.music") -> "YT Music"
        pkg.startsWith("com.google.android.youtube") || pkg.startsWith("app.revanced.android.youtube") -> "YouTube"
        pkg.startsWith("com.spotify") -> "Spotify"
        pkg.startsWith("com.disney") -> "Disney+"
        pkg.startsWith("com.amazon.amazonvideo") || pkg.startsWith("com.amazon.avod") -> "Prime Video"
        pkg.startsWith("com.plexapp") -> "Plex"
        pkg.startsWith("com.apple.atve") -> "Apple TV"
        pkg.startsWith("com.hbo") || pkg.startsWith("com.wbd.stream") -> "Max"
        pkg.startsWith("au.com.shiftyjelly.pocketcasts") -> "Pocket Casts"
        pkg.startsWith("de.danoeh.antennapod") -> "AntennaPod"
        pkg.startsWith("de.fabiseitz.launcher") -> "Cevlon"
        fallback.isNotBlank() -> fallback
        else -> ""
    }
}

/**
 * Formats a playback speed multiplier cleanly (e.g. `1x`, `1.25x`, `1.5x`, `2x`).
 */
fun formatPlaybackSpeed(speed: Float): String {
    val rounded = kotlin.math.round(speed * 100f) / 100f
    return when {
        rounded == rounded.toInt().toFloat() -> "${rounded.toInt()}x"
        else -> "${rounded}x"
    }
}

/**
 * Formats remaining duration concisely (e.g. `-24m`, `-1h 12m`, `-45s`).
 */
fun formatRemainingDuration(durationMs: Long, positionMs: Long): String {
    if (durationMs <= 0L) return ""
    val remSec = ((durationMs - positionMs).coerceAtLeast(0L)) / 1000L
    val h = remSec / 3600L
    val m = (remSec % 3600L) / 60L
    return when {
        h > 0L -> "-${h}h ${m}m"
        m > 0L -> "-${m}m"
        else -> "-${remSec}s"
    }
}
