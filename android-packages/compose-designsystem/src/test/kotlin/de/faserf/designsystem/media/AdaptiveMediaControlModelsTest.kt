// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

import org.junit.Assert.assertEquals
import org.junit.Test

class AdaptiveMediaControlModelsTest {
    @Test
    fun classifiesKnownAppsAndMediaTypes() {
        assertEquals(
            MediaControlKind.MUSIC,
            classifyMediaControlKind("com.spotify.tv.android", NowPlayingSource.REMOTE_DEVICE, "Song A"),
        )
        assertEquals(
            MediaControlKind.PODCAST,
            classifyMediaControlKind("com.spotify.music", NowPlayingSource.SYSTEM_MEDIA, "Tech Podcast #42"),
        )
        assertEquals(
            MediaControlKind.VIDEO_YT,
            classifyMediaControlKind("org.smarttube.stable", NowPlayingSource.REMOTE_DEVICE, "Demo Video", durationMs = 600_000L),
        )
        assertEquals(
            MediaControlKind.MOVIE_SERIES,
            classifyMediaControlKind("org.smarttube.stable", NowPlayingSource.REMOTE_DEVICE, "Long Doc", durationMs = 45L * 60_000L),
        )
        assertEquals(
            MediaControlKind.MOVIE_SERIES,
            classifyMediaControlKind("com.edde746.plezy", NowPlayingSource.REMOTE_DEVICE, "Inception"),
        )
        assertEquals(
            MediaControlKind.MOVIE_SERIES,
            classifyMediaControlKind("com.netflix.ninja", NowPlayingSource.REMOTE_DEVICE, ""),
        )
        assertEquals(
            MediaControlKind.TV_REMOTE_GENERIC,
            classifyMediaControlKind("com.unknown.tvapp", NowPlayingSource.REMOTE_DEVICE, ""),
        )
        assertEquals(
            MediaControlKind.LIVE_TV,
            classifyMediaControlKind("de.waipu.tv", NowPlayingSource.REMOTE_DEVICE, "ARD HD"),
        )
        assertEquals(
            MediaControlKind.LIVE_TV,
            classifyMediaControlKind("org.jellyfin.androidtv", NowPlayingSource.CINEMA, "News", isLive = true),
        )
        assertEquals(true, MediaControlKind.VIDEO_YT.isWidescreenArtwork())
        assertEquals(true, MediaControlKind.MOVIE_SERIES.isWidescreenArtwork())
        assertEquals(true, MediaControlKind.LIVE_TV.isWidescreenArtwork())
        assertEquals(false, MediaControlKind.MUSIC.isWidescreenArtwork())
        assertEquals(false, MediaControlKind.PODCAST.isWidescreenArtwork())
    }

    @Test
    fun formatsFriendlyAppLabelsAndSpeeds() {
        assertEquals("Plezy", friendlyAppLabel("com.edde746.plezy"))
        assertEquals("SmartTube", friendlyAppLabel("org.smarttube.stable"))
        assertEquals("Netflix", friendlyAppLabel("com.netflix.ninja"))
        assertEquals("YT Music", friendlyAppLabel("com.google.android.youtube.tvmusic"))
        assertEquals("Spotify", friendlyAppLabel("com.spotify.tv.android"))
        assertEquals("1x", formatPlaybackSpeed(1.0f))
        assertEquals("1.25x", formatPlaybackSpeed(1.25f))
        assertEquals("2x", formatPlaybackSpeed(2.0f))
        assertEquals("-24m", formatRemainingDuration(30L * 60_000L, 6L * 60_000L))
        assertEquals("-1h 10m", formatRemainingDuration(90L * 60_000L, 20L * 60_000L))
        assertEquals("-45s", formatRemainingDuration(60_000L, 15_000L))
        assertEquals("", formatRemainingDuration(0L, 0L))
    }
}
