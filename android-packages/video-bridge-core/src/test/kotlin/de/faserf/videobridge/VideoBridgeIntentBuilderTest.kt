package de.faserf.videobridge

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoBridgeIntentBuilderTest {

    private val smartTube = InstalledVideoBackend(
        tier = VideoBackendTier.SMARTTUBE,
        packageName = "org.smarttube.stable",
        displayLabel = "SmartTube",
        searchAuthority = "org.smarttube.stable.providers.video",
        supportsFinishOnEnded = true,
        supportsChannelsRefresh = true,
        isTvVariant = true,
    )

    private val morphe = InstalledVideoBackend(
        tier = VideoBackendTier.MORPHE_YOUTUBE,
        packageName = "app.morphe.android.youtube",
        displayLabel = "Morphe YouTube",
        isTvVariant = false,
    )

    private val revanced = InstalledVideoBackend(
        tier = VideoBackendTier.REVANCED_YOUTUBE,
        packageName = "app.revanced.android.youtube",
        displayLabel = "ReVanced YouTube",
        isTvVariant = false,
    )

    private val officialTv = InstalledVideoBackend(
        tier = VideoBackendTier.OFFICIAL_YOUTUBE,
        packageName = "com.google.android.youtube.tv",
        displayLabel = "YouTube TV",
        isTvVariant = true,
    )

    @Test
    fun smartTubePlaySpecSetsFinishOnEndedTimestampIncognitoAndQueue() {
        val spec = VideoBridgeIntentBuilder.buildVideoPlaySpec(
            backend = smartTube,
            urlOrId = "https://youtu.be/dQw4w9WgXcQ",
            startSeconds = 95L,
            finishOnEnded = true,
            incognito = true,
            addToQueue = true,
        )
        assertEquals(Intent.ACTION_VIEW, spec.action)
        assertEquals("org.smarttube.stable", spec.packageName)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=95s", spec.dataUri)
        assertEquals(true, spec.booleanExtras[VideoBridgeIntentBuilder.EXTRA_FINISH_ON_ENDED])
        assertEquals(true, spec.booleanExtras[VideoBridgeIntentBuilder.EXTRA_INCOGNITO_INTENT])
        assertEquals(true, spec.booleanExtras[VideoBridgeIntentBuilder.EXTRA_INCOGNITO])
        assertEquals(true, spec.booleanExtras[VideoBridgeIntentBuilder.EXTRA_ADD_TO_QUEUE])
        assertEquals("dQw4w9WgXcQ", spec.stringExtras[VideoBridgeIntentBuilder.EXTRA_VIDEO_ID])
    }

    @Test
    fun smartTubePlaySpecOmitsOptionalExtrasWhenDisabled() {
        val spec = VideoBridgeIntentBuilder.buildVideoPlaySpec(
            backend = smartTube,
            urlOrId = "dQw4w9WgXcQ",
            startSeconds = 0L,
            finishOnEnded = false,
            incognito = false,
            addToQueue = false,
        )
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", spec.dataUri)
        assertTrue(spec.booleanExtras.isEmpty())
    }

    @Test
    fun morpheAndReVancedDefaultToVndSchemeWithoutSeekAndHttpsWithSeek() {
        val morpheDirect = VideoBridgeIntentBuilder.buildVideoPlaySpec(
            backend = morphe,
            urlOrId = "dQw4w9WgXcQ",
        )
        assertEquals("app.morphe.android.youtube", morpheDirect.packageName)
        assertEquals("vnd.youtube:dQw4w9WgXcQ", morpheDirect.dataUri)
        assertFalse(morpheDirect.booleanExtras.containsKey(VideoBridgeIntentBuilder.EXTRA_FINISH_ON_ENDED))

        val revancedSeek = VideoBridgeIntentBuilder.buildVideoPlaySpec(
            backend = revanced,
            urlOrId = "dQw4w9WgXcQ",
            startSeconds = 30L,
        )
        assertEquals("app.revanced.android.youtube", revancedSeek.packageName)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=30s", revancedSeek.dataUri)
    }

    @Test
    fun officialTvUsesHttpsWatchUrlAndPackagePinning() {
        val spec = VideoBridgeIntentBuilder.buildVideoPlaySpec(
            backend = officialTv,
            urlOrId = "https://www.youtube.com/shorts/dQw4w9WgXcQ",
        )
        assertEquals("com.google.android.youtube.tv", spec.packageName)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", spec.dataUri)
        assertTrue(spec.booleanExtras.isEmpty())
    }

    @Test
    fun sectionAndBrowseSpecsRouteCleanly() {
        val subActivity = VideoBridgeIntentBuilder.buildSectionSpec(
            backend = smartTube,
            kind = VideoFeedKind.SUBSCRIPTIONS,
            resolvedActivityClass = "com.liskovsoft.smartyoutubetv2.tv.ui.main.SubscriptionsLauncherActivity",
        )
        assertEquals("org.smarttube.stable", subActivity.packageName)
        assertEquals(
            "com.liskovsoft.smartyoutubetv2.tv.ui.main.SubscriptionsLauncherActivity",
            subActivity.componentClassName,
        )
        assertNull(subActivity.dataUri)

        val fallback = VideoBridgeIntentBuilder.buildSectionSpec(
            backend = morphe,
            kind = VideoFeedKind.HISTORY,
        )
        assertEquals("https://www.youtube.com/feed/history", fallback.dataUri)
        assertEquals("app.morphe.android.youtube", fallback.packageName)

        val playlist = VideoBridgeIntentBuilder.buildPlaylistSpec(smartTube, "PL12345")
        assertEquals("https://www.youtube.com/playlist?list=PL12345", playlist.dataUri)

        val channel = VideoBridgeIntentBuilder.buildChannelSpec(smartTube, "@example")
        assertEquals("https://www.youtube.com/@example", channel.dataUri)

        val search = VideoBridgeIntentBuilder.buildSearchSpec(officialTv, "kotlin android tv")
        assertEquals("https://www.youtube.com/results?search_query=kotlin+android+tv", search.dataUri)
    }
}
