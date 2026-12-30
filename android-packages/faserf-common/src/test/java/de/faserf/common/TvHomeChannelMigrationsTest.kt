// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvHomeChannelMigrationsTest {
    @Test
    fun `repairs stale generic Cevlon title hides own preview duplicates and prunes streaming hub`() {
        val saved = listOf(
            TvHomeChannelConfig(id = "your_apps", kind = TvChannelKind.BUILTIN, visible = true),
            TvHomeChannelConfig(id = "jellyfin_recs", kind = TvChannelKind.BUILTIN, visible = true),
            TvHomeChannelConfig(
                id = "preview:10",
                kind = TvChannelKind.PREVIEW_CHANNEL,
                customTitle = "Cevlon",
                visible = true,
                previewChannelId = 10L,
                previewPackageName = "app.flick.tv",
                previewInternalProviderId = "",
            ),
            TvHomeChannelConfig(
                id = "plugin:streaming-hub:trending_all",
                kind = TvChannelKind.PLUGIN_SHELF,
                customTitle = "Trending Across Services",
                visible = true,
                pluginShelfId = "streaming-hub:trending_all",
            ),
            TvHomeChannelConfig(
                id = "plugin:streaming-hub:disney_plus_picks",
                kind = TvChannelKind.PLUGIN_SHELF,
                customTitle = "Disney+",
                visible = true,
                pluginShelfId = "streaming-hub:disney_plus_picks",
            ),
        )
        val out = TvHomeChannelsCodec.resolveEffectiveChannels(
            savedJson = TvHomeChannelsCodec.encode(saved),
            legacyRowOrder = emptyList(),
            legacyHiddenRows = emptySet(),
            previewChannels = listOf(Triple(10L, "Cevlon · Jellyfin", "app.flick.tv")),
            internalProviderIdsByChannelId = mapOf(10L to "faserf_jellyfin_recs"),
            ownPackageName = "app.flick.tv",
            pluginShelves = listOf("streaming-hub:continue_watching" to "Continue Watching", "nexscore:home" to "NexScore"),
        )
        assertFalse(out.any { it.id.startsWith("plugin:streaming-hub:") })
        val ownPreview = out.first { it.id == "preview:10" }
        assertEquals("Cevlon · Jellyfin", ownPreview.customTitle)
        assertEquals("faserf_jellyfin_recs", ownPreview.previewInternalProviderId)
        assertFalse(ownPreview.visible)
        assertTrue(out.any { it.id == "plugin:nexscore:home" && it.visible })
    }
}
