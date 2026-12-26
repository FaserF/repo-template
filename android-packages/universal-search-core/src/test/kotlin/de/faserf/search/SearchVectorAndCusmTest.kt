// SPDX-License-Identifier: MIT
package de.faserf.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchVectorAndCusmTest {
    @Test
    fun embedAndCosineSimilarity_ranksRelatedQueriesHigher() {
        val v1 = SearchVectorRanker.embed("wohnzimmer licht an")
        val vRelated = SearchVectorRanker.embed("wohnzimmer lichter")
        val vUnrelated = SearchVectorRanker.embed("steuererklärung pdf rechnung")
        val simRelated = SearchVectorRanker.cosineSimilarity(v1, vRelated)
        val simUnrelated = SearchVectorRanker.cosineSimilarity(v1, vUnrelated)
        assertTrue("Expected related ($simRelated) > unrelated ($simUnrelated)", simRelated > simUnrelated)
    }

    @Test
    fun updateCentroid_movesTowardNewQuery() {
        val a = SearchVectorRanker.embed("jellyfin film")
        val b = SearchVectorRanker.embed("anime streaming")
        val centroid = SearchVectorRanker.updateCentroid(a, b, weight = 0.5f)
        assertTrue(SearchVectorRanker.cosineSimilarity(centroid, b) > SearchVectorRanker.cosineSimilarity(a, b))
    }

    @Test
    fun cusmScorer_prioritizesExactOverPrefixOverAlias() {
        val exact = CusmSearchScorer.scoreMatch("settings", "Settings")
        val prefix = CusmSearchScorer.scoreMatch("set", "Settings")
        val alias = CusmSearchScorer.scoreMatch("prefs", "Settings", aliases = listOf("preferences", "prefs"))
        val miss = CusmSearchScorer.scoreMatch("banana", "Settings")
        assertTrue(exact > prefix && prefix > alias && alias > 0)
        assertEquals(0, miss)
    }

    @Test
    fun cusmScorer_commandModeFiltersNonCommands() {
        assertEquals(0, CusmSearchScorer.scoreMatch("sync", "Dashboard", isCommandMode = true, itemIsCommand = false))
        assertTrue(CusmSearchScorer.scoreMatch("sync", "Run Sync", isCommandMode = true, itemIsCommand = true) >= 500)
        assertFalse(CusmSearchScorer.isSmartModeActive(5))
        assertTrue(CusmSearchScorer.isSmartModeActive(CusmSearchScorer.LEARNING_THRESHOLD))
    }
}
