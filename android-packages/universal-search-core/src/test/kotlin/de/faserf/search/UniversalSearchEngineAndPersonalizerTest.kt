// SPDX-License-Identifier: MIT
package de.faserf.search

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalSearchEngineAndPersonalizerTest {
    @Test
    fun personalizerBoostsPreviouslyChosenItemForSamePrefix() {
        val now = 1_700_000_000_000L
        val personalizer = UniversalSearchPersonalizer(clockMs = { now })
        val itemA = UniversalSearchItem("ha:a", SearchResultKind.HA_DEVICE, SearchScope.SMART_HOME, "LED Strip", baseScore = 80.0)
        val itemB = UniversalSearchItem("ha:b", SearchResultKind.HA_DEVICE, SearchScope.SMART_HOME, "Fernseher LEDs", baseScore = 80.0)

        repeat(3) { personalizer.recordSelection(itemB, "le", hourOfDay = 20) }

        assertTrue(personalizer.boostFor(itemB, "le", 20) > personalizer.boostFor(itemA, "le", 20))
        assertEquals(listOf("le"), personalizer.recentQueries())

        val reloaded = UniversalSearchPersonalizer(clockMs = { now })
        reloaded.importJson(personalizer.exportJson())
        assertTrue(reloaded.boostFor(itemB, "le", 20) > reloaded.boostFor(itemA, "le", 20))
        assertEquals(listOf("le"), reloaded.recentQueries())
    }

    @Test
    fun engineStreamsLocalBeforeAsyncAndPromotesTopHit() = runTest {
        val personalizer = UniversalSearchPersonalizer()
        val local = object : UniversalSearchProvider {
            override val id = "local"
            override val scope = SearchScope.SMART_HOME
            override val isAsync = false
            override suspend fun search(query: ParsedSearchQuery) = listOf(
                UniversalSearchItem("ha:tv", SearchResultKind.HA_DEVICE, SearchScope.SMART_HOME, "Fernseher LEDs", baseScore = 120.0),
            )
        }
        val remote = object : UniversalSearchProvider {
            override val id = "remote"
            override val scope = SearchScope.PAPERLESS
            override val isAsync = true
            override suspend fun search(query: ParsedSearchQuery) = listOf(
                UniversalSearchItem("doc:1", SearchResultKind.PAPERLESS_DOC, SearchScope.PAPERLESS, "LED Rechnung", baseScore = 85.0),
            )
        }
        val engine = UniversalSearchEngine(
            providers = listOf(local, remote),
            personalizer = personalizer,
            germanLabels = true,
            asyncDebounceMs = 5L,
            asyncTimeoutMs = 500L,
            hourProvider = { 20 },
        )

        val states = engine.searchStream("leds").toList()
        assertEquals(2, states.size)
        assertTrue(states[0].isLoadingLive)
        assertNotNull(states[0].topHit)
        assertEquals("ha:tv", states[0].topHit?.id)

        assertTrue(!states[1].isLoadingLive)
        assertTrue(states[1].sections.any { it.scope == SearchScope.PAPERLESS })
    }
}
