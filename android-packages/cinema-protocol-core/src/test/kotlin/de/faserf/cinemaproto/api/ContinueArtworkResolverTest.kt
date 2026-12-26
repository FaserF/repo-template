// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.vault.MediaServerKind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinueArtworkResolverTest {
    private fun episode(
        thumb: String? = null,
        parentThumb: String? = null,
        parentBackdrop: String? = null,
        seriesPrimary: String? = null,
        primary: String? = null,
    ) = MediaItem(
        id = "ep1",
        serverId = "s1",
        serverKind = MediaServerKind.JELLYFIN,
        name = "Pilot",
        type = "Episode",
        seriesId = "ser1",
        seriesName = "Example Show",
        thumbImageUrl = thumb,
        parentThumbImageUrl = parentThumb,
        parentBackdropImageUrl = parentBackdrop,
        seriesPrimaryImageUrl = seriesPrimary,
        primaryImageUrl = primary,
    )

    @Test
    fun episodePrefersOfficialEpisodeCoverThenSeriesCoverThenEpisodeStill() {
        val prio1 = ContinueArtworkResolver.resolve(
            episode(
                thumb = "https://img/ep-cover.jpg",
                parentThumb = "https://img/series-thumb.jpg",
                seriesPrimary = "https://img/series-poster.jpg",
                primary = "https://img/ep-still.jpg",
            ),
        )
        assertEquals("https://img/ep-cover.jpg", prio1.landscapeUrl)
        assertEquals("https://img/series-poster.jpg", prio1.posterUrl)

        val prio2 = ContinueArtworkResolver.resolve(
            episode(
                parentThumb = "https://img/series-thumb.jpg",
                seriesPrimary = "https://img/series-poster.jpg",
                primary = "https://img/ep-still.jpg",
            ),
        )
        assertEquals("https://img/series-thumb.jpg", prio2.landscapeUrl)
        assertEquals("https://img/series-poster.jpg", prio2.posterUrl)
        assertEquals("https://img/series-poster.jpg", prio2.fallbackUrl)

        val prio2PosterFallback = ContinueArtworkResolver.resolve(
            episode(
                seriesPrimary = "https://img/series-poster.jpg",
                primary = "https://img/ep-still.jpg",
            ),
        )
        assertEquals("https://img/series-poster.jpg", prio2PosterFallback.landscapeUrl)
        assertEquals("https://img/ep-still.jpg", prio2PosterFallback.fallbackUrl)

        val prio3 = ContinueArtworkResolver.resolve(episode(primary = "https://img/ep-still.jpg"))
        assertEquals("https://img/ep-still.jpg", prio3.landscapeUrl)
        assertEquals("https://img/ep-still.jpg", prio3.posterUrl)
    }

    @Test
    fun mediaItemParserExtractsParentAndSeriesArtworkTags() {
        val json = JSONObject(
            """
            {
              "Id": "ep-42",
              "Name": "Finale",
              "Type": "Episode",
              "SeriesId": "series-7",
              "SeriesName": "Orbit",
              "SeriesPrimaryImageTag": "stag1",
              "ParentThumbItemId": "series-7",
              "ParentThumbImageTag": "ptag1",
              "ParentBackdropItemId": "series-7",
              "ParentBackdropImageTags": ["btag1"],
              "ImageTags": { "Primary": "epstill1" }
            }
            """.trimIndent(),
        )
        val parsed = MediaItemParser.parseItem(json, "srv1", MediaServerKind.JELLYFIN, "https://jf.example")!!
        assertTrue(parsed.seriesPrimaryImageUrl!!.contains("/Items/series-7/Images/Primary"))
        assertTrue(parsed.parentThumbImageUrl!!.contains("/Items/series-7/Images/Thumb"))
        assertTrue(parsed.parentBackdropImageUrl!!.contains("/Items/series-7/Images/Backdrop"))
        val resolved = ContinueArtworkResolver.resolve(parsed)
        assertEquals(parsed.parentThumbImageUrl, resolved.landscapeUrl)
        assertEquals(parsed.seriesPrimaryImageUrl, resolved.posterUrl)
    }

    @Test
    fun pickForAspectRatioSwitchesBetweenPosterAndLandscape() {
        val (land, landFb) = ContinueArtworkResolver.pickForAspectRatio("p.jpg", "l.jpg", preferPoster = false)
        assertEquals("l.jpg", land)
        assertEquals("p.jpg", landFb)

        val (post, postFb) = ContinueArtworkResolver.pickForAspectRatio("p.jpg", "l.jpg", preferPoster = true)
        assertEquals("p.jpg", post)
        assertEquals("l.jpg", postFb)
    }
}
