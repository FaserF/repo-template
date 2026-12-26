// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.continuity

import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.vault.MediaServerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeContinuityEngineTest {
    private fun ep(id: String, season: Int, number: Int, title: String = "Ep $number") = MediaItem(
        id = id,
        serverId = "srv1",
        serverKind = MediaServerKind.JELLYFIN,
        name = title,
        type = "Episode",
        parentIndexNumber = season,
        indexNumber = number,
    )

    private val seriesEpisodes = listOf(
        ep("sp1", 0, 1, "Special Behind the Scenes"),
        ep("s1e1", 1, 1, "Pilot"),
        ep("s1e2", 1, 2, "Second"),
        ep("s1e3", 1, 3, "Third"),
        ep("s1e4", 1, 4, "Fourth"),
        ep("s1e5", 1, 5, "Finale"),
        ep("s2e1", 2, 1, "Premiere"),
        ep("s2e2", 2, 2, "Closing"),
    )

    @Test
    fun `mid season with 3 or more remaining returns NONE`() {
        val info = EpisodeContinuityEngine.analyze(ep("s1e1", 1, 1), seriesEpisodes)
        assertNotNull(info)
        assertEquals(ContinuityMilestone.NONE, info!!.milestone)
        assertEquals(4, info.episodesRemainingInSeason)
        assertEquals("", info.badgeLabel)
    }

    @Test
    fun `two episodes remaining returns FEW_LEFT_IN_SEASON`() {
        val info = EpisodeContinuityEngine.analyze(ep("s1e3", 1, 3), seriesEpisodes)!!
        assertEquals(ContinuityMilestone.FEW_LEFT_IN_SEASON, info.milestone)
        assertEquals("2 left in S1", info.badgeLabel)
        assertTrue(info.playerBannerHint.contains("2 episodes left"))
    }

    @Test
    fun `one episode remaining uses singular wording`() {
        val info = EpisodeContinuityEngine.analyze(ep("s1e4", 1, 4), seriesEpisodes)!!
        assertEquals(ContinuityMilestone.FEW_LEFT_IN_SEASON, info.milestone)
        assertEquals("1 left in S1", info.badgeLabel)
        assertTrue(info.playerBannerHint.contains("1 episode left"))
    }

    @Test
    fun `season finale followed by new season returns NEXT_IS_NEW_SEASON`() {
        val (next, info) = EpisodeContinuityEngine.resolveNextEpisodeWithContinuity(ep("s1e5", 1, 5), seriesEpisodes)
        assertEquals("s2e1", next?.id)
        assertNotNull(info)
        assertEquals(ContinuityMilestone.NEXT_IS_NEW_SEASON, info!!.milestone)
        assertEquals("Season Finale · Next S2", info.badgeLabel)
        assertTrue(info.playerBannerHint.contains("S02E01"))
    }

    @Test
    fun `last available episode distinguishes ended series vs library end`() {
        val (next, openEnded) = EpisodeContinuityEngine.resolveNextEpisodeWithContinuity(ep("s2e2", 2, 2), seriesEpisodes, seriesEnded = false)
        assertNull(next)
        assertEquals(ContinuityMilestone.SERIES_FINALE, openEnded!!.milestone)
        assertEquals("Last Episode", openEnded.badgeLabel)
        assertTrue(openEnded.isLastAvailableInSeries)

        val ended = EpisodeContinuityEngine.analyze(ep("s2e2", 2, 2), seriesEpisodes, seriesEnded = true)!!
        assertEquals("Series Finale", ended.badgeLabel)
    }

    @Test
    fun `specials in season 0 are excluded`() {
        assertNull(EpisodeContinuityEngine.analyze(ep("sp1", 0, 1), seriesEpisodes))
    }
}
