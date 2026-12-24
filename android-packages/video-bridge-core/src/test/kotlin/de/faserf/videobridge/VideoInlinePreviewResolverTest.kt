package de.faserf.videobridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoInlinePreviewResolverTest {
    @Test
    fun resolvesStoryboardFramesWhenNoProxyConfigured() {
        val spec = VideoInlinePreviewResolver.resolve("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        assertNotNull(spec)
        assertEquals(VideoPreviewKind.STORYBOARD_FRAMES, spec!!.kind)
        assertEquals(4, spec.fallbackFrameUrls.size)
        assertTrue(spec.primaryUrl.contains("dQw4w9WgXcQ"))
    }

    @Test
    fun resolvesDirectStreamWhenProxyConfigured() {
        val spec = VideoInlinePreviewResolver.resolve(
            urlOrId = "dQw4w9WgXcQ",
            proxyPreviewBaseUrl = "http://localhost:8090/",
        )!!
        assertEquals(VideoPreviewKind.DIRECT_STREAM, spec.kind)
        assertEquals("http://localhost:8090/api/v1/video/preview?id=dQw4w9WgXcQ", spec.primaryUrl)
    }
}
