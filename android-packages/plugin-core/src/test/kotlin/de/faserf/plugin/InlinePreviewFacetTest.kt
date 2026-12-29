// SPDX-License-Identifier: MIT
package de.faserf.plugin

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InlinePreviewFacetTest {
    @Test
    fun `registry prefers sourcePlugin and falls back while isolating failures`() = runBlocking {
        val registry = InlinePreviewRegistry()
        registry.register(
            object : InlinePreviewProvider {
                override val providerSlug: String = "broken"
                override fun canHandle(request: InlinePreviewRequest): Boolean = true
                override suspend fun resolvePreview(request: InlinePreviewRequest): InlinePreviewSpec? {
                    error("boom")
                }
            },
        )
        registry.register(
            object : InlinePreviewProvider {
                override val providerSlug: String = "alpha"
                override fun canHandle(request: InlinePreviewRequest): Boolean = request.mediaKind == "movie"
                override suspend fun resolvePreview(request: InlinePreviewRequest): InlinePreviewSpec =
                    InlinePreviewSpec(streamUrl = "https://cdn.example.com/alpha.m3u8")
            },
        )
        registry.register(
            object : InlinePreviewProvider {
                override val providerSlug: String = "jellyfin"
                override fun canHandle(request: InlinePreviewRequest): Boolean = true
                override suspend fun resolvePreview(request: InlinePreviewRequest): InlinePreviewSpec =
                    InlinePreviewSpec(
                        streamUrl = "https://media.example.com/preview.m3u8",
                        startPositionMs = request.resumePositionMs,
                        suppressProgressReporting = true,
                    )
            },
        )

        val preferred = registry.resolve(
            InlinePreviewRequest(itemId = "m1", sourcePlugin = "jellyfin", resumePositionMs = 12_000L),
        )
        assertNotNull(preferred)
        assertEquals("jellyfin", preferred!!.providerSlug)
        assertEquals("https://media.example.com/preview.m3u8", preferred.streamUrl)
        assertEquals(12_000L, preferred.startPositionMs)
        assertTrue(preferred.suppressProgressReporting)

        val fallback = registry.resolve(
            InlinePreviewRequest(itemId = "m2", sourcePlugin = "broken", mediaKind = "movie"),
        )
        assertNotNull(fallback)
        assertEquals("alpha", fallback!!.providerSlug)

        registry.unregister("alpha")
        registry.unregister("jellyfin")
        val none = registry.resolve(InlinePreviewRequest(itemId = "m3"))
        assertNull(none)
    }

    @Test
    fun `sandboxed plugin resolves inline preview via JS resolvePreview hook`() = runBlocking {
        val manifest = PluginManifest(
            slug = "trailer-demo",
            name = "Trailer Demo",
            version = "1.0.0",
            capabilities = listOf(PluginCapability.INLINE_PREVIEW),
        )
        val js = """
            function resolvePreview(request) {
              return {
                stream_url: "https://cdn.example.com/trailer/" + request.item_id + ".mp4",
                is_trailer: true,
                suppress_progress_reporting: true,
                start_position_ms: 5000,
                fullscreen_deep_link: "faserf-app://cinema/" + request.item_id
              };
            }
        """.trimIndent()

        val plugin = SandboxedLauncherPlugin(manifest = manifest, source = js)
        val facet = plugin.inlinePreviewFacet()
        assertNotNull(facet)
        assertTrue(facet!!.canHandle(InlinePreviewRequest(itemId = "42", sourcePlugin = "trailer-demo")))

        val spec = facet.resolvePreview(InlinePreviewRequest(itemId = "42", sourcePlugin = "trailer-demo"))
        assertNotNull(spec)
        assertEquals("https://cdn.example.com/trailer/42.mp4", spec!!.streamUrl)
        assertTrue(spec.isTrailer)
        assertTrue(spec.suppressProgressReporting)
        assertEquals(5000L, spec.startPositionMs)
        assertEquals("faserf-app://cinema/42", spec.fullscreenDeepLink)
        assertEquals("trailer-demo", spec.providerSlug)
    }
}
