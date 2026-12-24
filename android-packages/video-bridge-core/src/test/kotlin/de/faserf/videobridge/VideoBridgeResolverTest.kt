package de.faserf.videobridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoBridgeResolverTest {

    @Test
    fun enforcesStrictFourTierPriorityOrder() {
        val candidates = VideoBridgeResolver.buildInstalledCandidates(
            installedVideoPackages = listOf(
                "com.google.android.youtube.tv",
                "org.schabi.newpipe",
                "app.revanced.android.youtube",
                "app.morphe.android.youtube",
                "org.smarttube.beta",
            ),
        )
        assertEquals(
            listOf(
                VideoBackendTier.SMARTTUBE,
                VideoBackendTier.MORPHE_YOUTUBE,
                VideoBackendTier.REVANCED_YOUTUBE,
                VideoBackendTier.NEWPIPE_FAMILY,
                VideoBackendTier.OFFICIAL_YOUTUBE,
            ),
            candidates.map { it.tier },
        )
        assertEquals("org.smarttube.beta", VideoBridgeResolver.rankAndSelect(candidates)?.packageName)
    }

    @Test
    fun prefersStableSmartTubeOverBeta() {
        val candidates = VideoBridgeResolver.buildInstalledCandidates(
            installedVideoPackages = listOf(
                "org.smarttube.beta",
                "org.smarttube.stable",
            ),
        )
        assertEquals("org.smarttube.stable", VideoBridgeResolver.rankAndSelect(candidates)?.packageName)
        assertTrue(candidates.first().supportsFinishOnEnded)
        assertTrue(candidates.first().supportsChannelsRefresh)
        assertTrue(candidates.first().isTvVariant)
    }

    @Test
    fun detectsCustomMorpheAndReVancedPackagesAndIgnoresBrowsers() {
        val candidates = VideoBridgeResolver.buildInstalledCandidates(
            installedVideoPackages = listOf("com.google.android.youtube"),
            dynamicViewHandlers = listOf(
                "com.android.chrome",
                "org.mozilla.firefox",
                "com.custom.morphe.patched.yt",
                "net.example.rvx.extended",
                "app.morphe.android.apps.youtube.music",
            ),
        )
        val packages = candidates.map { it.packageName }
        assertTrue(packages.contains("com.custom.morphe.patched.yt"))
        assertTrue(packages.contains("net.example.rvx.extended"))
        assertFalse(packages.contains("com.android.chrome"))
        assertFalse(packages.contains("org.mozilla.firefox"))
        assertFalse(packages.contains("app.morphe.android.apps.youtube.music"))
        assertEquals(
            VideoBackendTier.MORPHE_YOUTUBE,
            VideoBridgeResolver.rankAndSelect(candidates)?.tier,
        )
    }

    @Test
    fun honorsUserOverrideByTierOrExactPackage() {
        val candidates = VideoBridgeResolver.buildInstalledCandidates(
            installedVideoPackages = listOf(
                "org.smarttube.stable",
                "app.morphe.android.youtube",
                "app.revanced.android.youtube",
                "com.google.android.youtube.tv",
            ),
        )
        assertEquals(
            "app.revanced.android.youtube",
            VideoBridgeResolver.rankAndSelect(candidates, "REVANCED_YOUTUBE")?.packageName,
        )
        assertEquals(
            "app.morphe.android.youtube",
            VideoBridgeResolver.rankAndSelect(candidates, "morphe")?.packageName,
        )
        assertEquals(
            "com.google.android.youtube.tv",
            VideoBridgeResolver.rankAndSelect(candidates, "com.google.android.youtube.tv")?.packageName,
        )
        assertEquals(
            "org.smarttube.stable",
            VideoBridgeResolver.rankAndSelect(candidates, "nonexistent.pkg")?.packageName,
        )
        val newPipeCandidates = VideoBridgeResolver.buildInstalledCandidates(
            listOf("org.schabi.newpipe", "InfinityLoop1309.NewPipeEnhanced", "org.polymorphicshade.tubular", "com.github.libretube"),
        )
        assertEquals(4, newPipeCandidates.size)
        assertTrue(newPipeCandidates.all { it.tier == VideoBackendTier.NEWPIPE_FAMILY })
        assertEquals("LibreTube", newPipeCandidates.first { it.packageName == "com.github.libretube" }.displayLabel)
        assertNull(VideoBridgeResolver.rankAndSelect(emptyList(), "auto"))
    }

    @Test
    fun extractsYouTubeVideoIdsAcrossAllFormats() {
        assertEquals("dQw4w9WgXcQ", VideoBridgeResolver.extractYouTubeVideoId("dQw4w9WgXcQ"))
        assertEquals(
            "dQw4w9WgXcQ",
            VideoBridgeResolver.extractYouTubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s"),
        )
        assertEquals(
            "dQw4w9WgXcQ",
            VideoBridgeResolver.extractYouTubeVideoId("https://youtu.be/dQw4w9WgXcQ?si=abc"),
        )
        assertEquals(
            "dQw4w9WgXcQ",
            VideoBridgeResolver.extractYouTubeVideoId("https://www.youtube.com/shorts/dQw4w9WgXcQ"),
        )
        assertEquals(
            "dQw4w9WgXcQ",
            VideoBridgeResolver.extractYouTubeVideoId("https://www.youtube.com/embed/dQw4w9WgXcQ"),
        )
        assertEquals(
            "dQw4w9WgXcQ",
            VideoBridgeResolver.extractYouTubeVideoId("https://www.youtube.com/live/dQw4w9WgXcQ?feature=share"),
        )
        assertEquals(
            "dQw4w9WgXcQ",
            VideoBridgeResolver.extractYouTubeVideoId("vnd.youtube:dQw4w9WgXcQ"),
        )
        assertEquals(
            "dQw4w9WgXcQ",
            VideoBridgeResolver.extractYouTubeVideoId("vnd.youtube://dQw4w9WgXcQ"),
        )
        assertNull(VideoBridgeResolver.extractYouTubeVideoId("not-a-video-id"))
        assertNull(VideoBridgeResolver.extractYouTubeVideoId("short"))
        assertNull(VideoBridgeResolver.extractYouTubeVideoId("bad id here"))
        assertNull(VideoBridgeResolver.extractYouTubeVideoId("https://example.com/watch?v=short"))
        assertNull(VideoBridgeResolver.extractYouTubeVideoId(""))
        assertNull(VideoBridgeResolver.extractYouTubeVideoId(null))
    }

    @Test
    fun computesManagedPackagesToHideIncludingMusicApps() {
        val installed = setOf(
            "org.smarttube.stable",
            "app.morphe.android.youtube",
            "com.google.android.youtube.tv",
            "com.spotify.tv.android",
            "com.google.android.apps.youtube.music",
            "app.revanced.android.apps.youtube.music",
            "com.example.weather",
        )
        val hideAll = VideoBridgeResolver.managedPackagesToHide(installed, includeMusicApps = true)
        assertTrue(hideAll.contains("org.smarttube.stable"))
        assertTrue(hideAll.contains("app.morphe.android.youtube"))
        assertTrue(hideAll.contains("com.google.android.youtube.tv"))
        assertTrue(hideAll.contains("com.spotify.tv.android"))
        assertTrue(hideAll.contains("com.google.android.apps.youtube.music"))
        assertTrue(hideAll.contains("app.revanced.android.apps.youtube.music"))
        assertFalse(hideAll.contains("com.example.weather"))

        val hideVideoOnly = VideoBridgeResolver.managedPackagesToHide(installed, includeMusicApps = false)
        assertTrue(hideVideoOnly.contains("org.smarttube.stable"))
        assertFalse(hideVideoOnly.contains("com.spotify.tv.android"))
        assertFalse(hideVideoOnly.contains("com.google.android.apps.youtube.music"))
    }

    @Test
    fun classifiesFeedKindsFromDisplayNameAndProviderId() {
        assertEquals(
            VideoFeedKind.SUBSCRIPTIONS,
            VideoBridgeFeedRepository.classifyFeedKind("Subscriptions", null),
        )
        assertEquals(
            VideoFeedKind.HISTORY,
            VideoBridgeFeedRepository.classifyFeedKind("Verlauf", null),
        )
        assertEquals(
            VideoFeedKind.PLAYLISTS,
            VideoBridgeFeedRepository.classifyFeedKind("Saved", "user_playlists"),
        )
        assertEquals(
            VideoFeedKind.CHANNEL,
            VideoBridgeFeedRepository.classifyFeedKind("Favorite Channels", null),
        )
        assertEquals(
            VideoFeedKind.RECOMMENDED,
            VideoBridgeFeedRepository.classifyFeedKind("Home", "recommended_feed"),
        )
        assertNotNull(VideoBridgeSessionController.snapshotFrom("org.smarttube.stable", "Demo", "Ch", null, 50L, 100L, 3))
    }
}
