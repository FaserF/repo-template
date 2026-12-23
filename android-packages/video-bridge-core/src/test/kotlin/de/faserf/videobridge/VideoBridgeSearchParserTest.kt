package de.faserf.videobridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoBridgeSearchParserTest {

    @Test
    fun buildsEncodedSearchProviderUri() {
        val uri = VideoBridgeSearchClient.buildSearchUriString(
            authority = "org.smarttube.stable.providers.video",
            query = "4K HDR trailer test",
        )
        assertEquals(
            "content://org.smarttube.stable.providers.video/search/search_suggest_query/4K%20HDR%20trailer%20test",
            uri,
        )
    }

    @Test
    fun mapsCompleteSearchCursorRow() {
        val row = SearchCursorRow(
            id = "42",
            title = "Kotlin Coroutines Deep Dive",
            description = "Conference Talk • 120K views",
            cardImage = "https://img.example.com/thumb.jpg",
            videoWidth = 3840,
            videoHeight = 2160,
            isLive = false,
            productionYear = 2026,
            durationMillis = 1_800_000L,
            intentDataId = "dQw4w9WgXcQ",
        )
        val result = VideoBridgeSearchClient.mapRowToSearchResult(row, "org.smarttube.stable")
        assertNotNull(result)
        assertEquals("42", result?.id)
        assertEquals("dQw4w9WgXcQ", result?.videoId)
        assertEquals("Kotlin Coroutines Deep Dive", result?.title)
        assertEquals("Conference Talk • 120K views", result?.description)
        assertEquals("https://img.example.com/thumb.jpg", result?.thumbnailUrl)
        assertEquals(3840, result?.width)
        assertEquals(2160, result?.height)
        assertFalse(result?.isLive ?: true)
        assertEquals(2026, result?.productionYear)
        assertEquals(1_800_000L, result?.durationMillis)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", result?.playbackUrl)
        assertEquals("org.smarttube.stable", result?.sourcePackage)
    }

    @Test
    fun handlesLiveStreamsAndFallbackTargets() {
        val liveRow = SearchCursorRow(
            title = "Live News Stream",
            isLive = true,
            videoWidth = 0,
            videoHeight = -1,
            productionYear = 0,
            durationMillis = -5L,
            intentData = "https://youtu.be/abcDEF12345",
        )
        val result = VideoBridgeSearchClient.mapRowToSearchResult(liveRow, "org.smarttube.beta")
        assertNotNull(result)
        assertEquals("abcDEF12345", result?.id)
        assertEquals("abcDEF12345", result?.videoId)
        assertTrue(result?.isLive == true)
        assertNull(result?.width)
        assertNull(result?.height)
        assertNull(result?.productionYear)
        assertNull(result?.durationMillis)
        assertEquals("https://www.youtube.com/watch?v=abcDEF12345", result?.playbackUrl)
    }

    @Test
    fun rejectsRowsMissingTitleOrTarget() {
        assertNull(
            VideoBridgeSearchClient.mapRowToSearchResult(
                SearchCursorRow(title = "   ", intentDataId = "dQw4w9WgXcQ"),
                "org.smarttube.stable",
            ),
        )
        assertNull(
            VideoBridgeSearchClient.mapRowToSearchResult(
                SearchCursorRow(title = "Untitled target", id = null, intentDataId = null, intentData = null),
                "org.smarttube.stable",
            ),
        )
    }

    @Test
    fun mapsNonYouTubeUrlTargetWithoutDroppingIt() {
        val row = SearchCursorRow(
            id = "ext-1",
            title = "External Stream",
            intentData = "https://cdn.example.com/live/stream.m3u8",
        )
        val result = VideoBridgeSearchClient.mapRowToSearchResult(row, "org.smarttube.stable")
        assertNotNull(result)
        assertNull(result?.videoId)
        assertEquals("https://cdn.example.com/live/stream.m3u8", result?.playbackUrl)
    }
}
