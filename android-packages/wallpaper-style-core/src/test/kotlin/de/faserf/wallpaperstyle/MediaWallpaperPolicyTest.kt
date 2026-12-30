// SPDX-License-Identifier: MIT
package de.faserf.wallpaperstyle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaWallpaperPolicyTest {

    private val defaultPolicy = MediaWallpaperPolicyConfig()

    @Test
    fun selectsHighestPriorityActiveCandidate() {
        val now = 1_000_000L
        val ha = MediaWallpaperCandidate(
            title = "Living Room Song",
            artist = "HA Artist",
            source = MediaWallpaperSource.HA_REMOTE_MEDIA,
            status = MediaPlaybackStatus.PLAYING,
            updatedAtMs = now,
        )
        val local = MediaWallpaperCandidate(
            title = "Spotify Track",
            artist = "Local Artist",
            source = MediaWallpaperSource.LOCAL_MEDIA_SESSION,
            packageName = "com.spotify.music",
            status = MediaPlaybackStatus.PLAYING,
            updatedAtMs = now - 5_000L,
        )
        val cinema = MediaWallpaperCandidate(
            title = "Inception",
            artist = "Jellyfin",
            source = MediaWallpaperSource.INTEGRATED_CINEMA,
            status = MediaPlaybackStatus.PLAYING,
            updatedAtMs = now - 10_000L,
        )
        assertEquals(cinema, MediaWallpaperPolicy.selectActiveCandidate(listOf(ha, local, cinema), defaultPolicy, now))
        assertEquals(local, MediaWallpaperPolicy.selectActiveCandidate(listOf(ha, local), defaultPolicy, now))
    }

    @Test
    fun filtersOptOutAndExcludedPackagesAndHaToggle() {
        val now = 1_000_000L
        val chrome = MediaWallpaperCandidate(
            title = "Random Video",
            artist = "Web",
            source = MediaWallpaperSource.LOCAL_MEDIA_SESSION,
            packageName = "com.android.chrome",
            status = MediaPlaybackStatus.PLAYING,
            updatedAtMs = now,
        )
        val ha = MediaWallpaperCandidate(
            title = "Kitchen Radio",
            artist = "Radio",
            source = MediaWallpaperSource.HA_REMOTE_MEDIA,
            status = MediaPlaybackStatus.PLAYING,
            updatedAtMs = now,
        )
        assertNull(MediaWallpaperPolicy.selectActiveCandidate(listOf(chrome), defaultPolicy, now))
        assertNull(MediaWallpaperPolicy.selectActiveCandidate(listOf(ha), defaultPolicy.copy(enabled = false), now))
        assertNull(MediaWallpaperPolicy.selectActiveCandidate(listOf(ha), defaultPolicy.copy(includeHaRemote = false), now))
        assertEquals(ha, MediaWallpaperPolicy.selectActiveCandidate(listOf(chrome, ha), defaultPolicy, now))
        val messengerPackages = listOf(
            "com.whatsapp",
            "com.whatsapp.w4b",
            "org.telegram.messenger",
            "org.telegram.messenger.web",
            "org.telegram.messenger.beta",
            "org.telegram.plus",
            "org.thunderdog.challegram",
            "tw.nekomimi.nekogram",
        )
        for (pkg in messengerPackages) {
            val messenger = chrome.copy(packageName = pkg, title = "Voice message")
            assertNull("Expected excluded: $pkg", MediaWallpaperPolicy.selectActiveCandidate(listOf(messenger), defaultPolicy, now))
        }
    }

    @Test
    fun enforcesStopAndPauseGracePeriods() {
        val now = 500_000L
        val pausedFresh = MediaWallpaperCandidate(
            title = "Track",
            artist = "Artist",
            source = MediaWallpaperSource.INTEGRATED_MUSIC,
            status = MediaPlaybackStatus.PAUSED,
            updatedAtMs = now - 240_000L, // 4 min < 5 min
        )
        val pausedExpired = pausedFresh.copy(updatedAtMs = now - 301_000L)
        val stoppedFresh = pausedFresh.copy(status = MediaPlaybackStatus.STOPPED, updatedAtMs = now - 10_000L)
        val stoppedExpired = pausedFresh.copy(status = MediaPlaybackStatus.STOPPED, updatedAtMs = now - 20_000L)

        assertEquals(pausedFresh, MediaWallpaperPolicy.selectActiveCandidate(listOf(pausedFresh), defaultPolicy, now))
        assertNull(MediaWallpaperPolicy.selectActiveCandidate(listOf(pausedExpired), defaultPolicy, now))
        assertEquals(stoppedFresh, MediaWallpaperPolicy.selectActiveCandidate(listOf(stoppedFresh), defaultPolicy, now))
        assertNull(MediaWallpaperPolicy.selectActiveCandidate(listOf(stoppedExpired), defaultPolicy, now))
    }

    @Test
    fun resolvesCompositionModeForSquareVsWidescreen() {
        assertEquals(
            WallpaperCompositionMode.FULL_BLEED_FANART,
            MediaWallpaperPolicy.resolveCompositionMode(1920, 1080, isPortraitTarget = false, hasDedicatedBackdrop = true),
        )
        assertEquals(
            WallpaperCompositionMode.AMBIENT_BLUR_COMPOSITE,
            MediaWallpaperPolicy.resolveCompositionMode(1200, 1200, isPortraitTarget = false, hasDedicatedBackdrop = false),
        )
        assertEquals(
            WallpaperCompositionMode.AMBIENT_BLUR_COMPOSITE,
            MediaWallpaperPolicy.resolveCompositionMode(1920, 1080, isPortraitTarget = true, hasDedicatedBackdrop = true),
        )
        assertEquals(
            WallpaperCompositionMode.AMBIENT_BLUR_COMPOSITE,
            MediaWallpaperPolicy.resolveCompositionMode(400, 225, isPortraitTarget = false, hasDedicatedBackdrop = false),
        )
        assertEquals(
            WallpaperCompositionMode.NORMAL_AMBIENT,
            MediaWallpaperPolicy.resolveCompositionMode(0, 0, isPortraitTarget = false, hasDedicatedBackdrop = false),
        )
    }

    @Test
    fun buildsBackdropUrlsAndThrottlesWrites() {
        assertEquals(
            "https://jf.example/Items/abc123/Images/Backdrop/0?maxWidth=1920&quality=88",
            MediaWallpaperPolicy.buildJellyfinBackdropUrl("https://jf.example/", "abc123"),
        )
        val yt = MediaWallpaperPolicy.buildYouTubeBackdropUrls("dQw4w9WgXcQ")
        assertEquals(3, yt.size)
        assertTrue(yt[0].endsWith("maxresdefault.jpg"))
        assertTrue(MediaWallpaperPolicy.shouldThrottleWrite(10_000L, 12_500L, 3_000L))
        assertFalse(MediaWallpaperPolicy.shouldThrottleWrite(10_000L, 13_500L, 3_000L))
    }

    @Test
    fun computesProgressiveAutoDimmingWithOptOutAndCustomFloor() {
        val defaults = ScreensaverDimmingConfig()
        assertEquals(1.0f, MediaWallpaperPolicy.computeAutoDimmingFactor(5 * 60_000L, defaults), 0.001f)
        assertEquals(1.0f, MediaWallpaperPolicy.computeAutoDimmingFactor(10 * 60_000L, defaults), 0.001f)
        // With -15% deep-idle offset: default 30% -> 15% effective floor, midpoint = 0.575f.
        assertEquals(0.575f, MediaWallpaperPolicy.computeAutoDimmingFactor(20 * 60_000L, defaults), 0.001f)
        assertEquals(0.15f, MediaWallpaperPolicy.computeAutoDimmingFactor(30 * 60_000L, defaults), 0.001f)
        assertEquals(0.15f, MediaWallpaperPolicy.computeAutoDimmingFactor(90 * 60_000L, defaults), 0.001f)
        assertTrue(MediaWallpaperPolicy.isDeepPowerSave(30 * 60_000L, defaults))
        assertFalse(MediaWallpaperPolicy.isDeepPowerSave(15 * 60_000L, defaults))

        val disabled = defaults.copy(enabled = false)
        assertEquals(1.0f, MediaWallpaperPolicy.computeAutoDimmingFactor(60 * 60_000L, disabled), 0.001f)
        assertFalse(MediaWallpaperPolicy.isDeepPowerSave(60 * 60_000L, disabled))

        val custom = ScreensaverDimmingConfig(enabled = true, startAfterMinutes = 5, rampDurationMinutes = 10, minBrightnessPercent = 40)
        // With -15% deep-idle offset: configured 40% -> 25% effective floor, midpoint = 0.625f.
        assertEquals(0.625f, MediaWallpaperPolicy.computeAutoDimmingFactor(10 * 60_000L, custom), 0.001f)
        assertEquals(0.25f, MediaWallpaperPolicy.computeAutoDimmingFactor(20 * 60_000L, custom), 0.001f)
    }

    @Test
    fun musicOnlyRejectsCinemaSeriesAndVideoAppsAndHomeBackdropBlocksPhone() {
        val now = 1_000_000L
        val anime = MediaWallpaperCandidate(
            title = "Sample Series",
            artist = "Jellyfin",
            source = MediaWallpaperSource.INTEGRATED_CINEMA,
            packageName = "org.jellyfin.androidtv",
            status = MediaPlaybackStatus.PLAYING,
            updatedAtMs = now,
        )
        val youtubeVideo = MediaWallpaperCandidate(
            title = "Episode 1",
            artist = "Channel",
            source = MediaWallpaperSource.INTEGRATED_VIDEO,
            packageName = "com.google.android.youtube",
            status = MediaPlaybackStatus.PLAYING,
            updatedAtMs = now,
        )
        val jellyfinApp = MediaWallpaperCandidate(
            title = "Sample Anime",
            artist = "Jellyfin",
            source = MediaWallpaperSource.LOCAL_MEDIA_SESSION,
            packageName = "org.jellyfin.mobile",
            status = MediaPlaybackStatus.PLAYING,
            updatedAtMs = now,
        )
        val spotify = MediaWallpaperCandidate(
            title = "Track A",
            artist = "Artist A",
            source = MediaWallpaperSource.LOCAL_MEDIA_SESSION,
            packageName = "com.spotify.music",
            status = MediaPlaybackStatus.PLAYING,
            updatedAtMs = now - 5_000L,
        )
        val finamp = MediaWallpaperCandidate(
            title = "Track B",
            artist = "Artist B",
            source = MediaWallpaperSource.LOCAL_MEDIA_SESSION,
            packageName = "com.unicornsonlsd.finamp",
            status = MediaPlaybackStatus.PLAYING,
            updatedAtMs = now - 2_000L,
        )

        assertFalse(MediaWallpaperPolicy.isMusicCandidate(anime))
        assertFalse(MediaWallpaperPolicy.isMusicCandidate(youtubeVideo))
        assertFalse(MediaWallpaperPolicy.isMusicCandidate(jellyfinApp))
        assertTrue(MediaWallpaperPolicy.isMusicCandidate(spotify))
        assertTrue(MediaWallpaperPolicy.isMusicCandidate(finamp))

        assertNull(
            MediaWallpaperPolicy.selectActiveCandidate(listOf(anime, youtubeVideo, jellyfinApp), defaultPolicy, now, musicOnly = true),
        )
        assertEquals(
            finamp,
            MediaWallpaperPolicy.selectActiveCandidate(listOf(anime, spotify, finamp), defaultPolicy, now, musicOnly = true),
        )
        assertFalse(MediaWallpaperPolicy.shouldShowMediaBackdropOnHome(isPhoneMode = true))
        assertTrue(MediaWallpaperPolicy.shouldShowMediaBackdropOnHome(isPhoneMode = false))
    }
}
