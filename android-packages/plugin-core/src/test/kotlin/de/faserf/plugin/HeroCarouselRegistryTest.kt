// SPDX-License-Identifier: MIT
package de.faserf.plugin

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeroCarouselRegistryTest {
    private class FakeProvider(
        override val providerId: String,
        override val displayName: String,
        override val defaultPriority: Int,
        private val items: List<HeroSlide>,
    ) : HeroCarouselProvider {
        override suspend fun fetchSlides(limit: Int): List<HeroSlide> = items.take(limit)
    }

    @Test
    fun `merges by priority, deduplicates titles, and respects disable and filter`() = runTest {
        val registry = HeroCarouselRegistry()
        registry.register(
            FakeProvider(
                "jellyfin", "Jellyfin", 80,
                listOf(HeroSlide(id = "jf1", providerId = "jellyfin", sourceLabel = "Anime", title = "Frieren", backdropUrl = "https://img/1.jpg", priority = 90)),
            ),
        )
        registry.register(
            FakeProvider(
                "seerr", "Seerr", 60,
                listOf(
                    HeroSlide(id = "sr1", providerId = "seerr", sourceLabel = "SEERR", title = "frieren", backdropUrl = "https://img/dup.jpg", priority = 70),
                    HeroSlide(id = "sr2", providerId = "seerr", sourceLabel = "SEERR", title = "Dune 2", backdropUrl = "https://img/2.jpg", priority = 95),
                ),
            ),
        )
        val merged = registry.collectSlides()
        assertEquals(listOf("sr2", "jf1"), merged.map { it.id })

        registry.setEnabled("seerr", false)
        assertEquals(listOf("jf1"), registry.collectSlides().map { it.id })

        registry.setEnabled("seerr", true)
        assertEquals(listOf("sr2", "sr1"), registry.collectSlides(activeProviderFilter = "seerr").map { it.id })
        assertTrue(registry.collectSlides(activeProviderFilter = "missing").isEmpty())
    }
}
