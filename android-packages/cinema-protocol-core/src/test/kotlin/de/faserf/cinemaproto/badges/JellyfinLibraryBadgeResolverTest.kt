// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.badges

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyfinLibraryBadgeResolverTest {
    @Test
    fun `default rules map Serien and Filme to Jellyfin while keeping other libraries exact`() {
        assertEquals("Jellyfin", JellyfinLibraryBadgeResolver.resolveBadge("Serien"))
        assertEquals("Jellyfin", JellyfinLibraryBadgeResolver.resolveBadge("filme"))
        assertEquals("Anime", JellyfinLibraryBadgeResolver.resolveBadge("Anime"))
        assertEquals("4K Filme", JellyfinLibraryBadgeResolver.resolveBadge("4K Filme"))
        assertEquals("Dokus", JellyfinLibraryBadgeResolver.resolveBadge("Dokus"))
    }

    @Test
    fun `blank library uses fallback`() {
        assertEquals("Jellyfin", JellyfinLibraryBadgeResolver.resolveBadge(""))
        assertEquals("CustomFallback", JellyfinLibraryBadgeResolver.resolveBadge(null, fallbackWhenUnknown = "CustomFallback"))
    }

    @Test
    fun `supports arrow operator, custom overrides, and empty spec`() {
        val custom = "Serien -> TV; Anime=Crunchy"
        assertEquals("TV", JellyfinLibraryBadgeResolver.resolveBadge("serien", custom))
        assertEquals("Crunchy", JellyfinLibraryBadgeResolver.resolveBadge("Anime", custom))
        assertEquals("Filme", JellyfinLibraryBadgeResolver.resolveBadge("Filme", custom))
        assertTrue(JellyfinLibraryBadgeResolver.parseRules("").isEmpty())
        assertEquals("Serien", JellyfinLibraryBadgeResolver.resolveBadge("Serien", ""))
    }
}
