// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.browse

import de.faserf.cinemaproto.api.LibraryView
import org.junit.Assert.assertEquals
import org.junit.Test

class CinemaLibraryViewFilterTest {
    @Test
    fun `filters virtual and non-video libraries while keeping movies and series`() {
        val raw = listOf(
            LibraryView(id = "1", serverId = "s1", name = "Filme", collectionType = "movies"),
            LibraryView(id = "2", serverId = "s1", name = "Serien", collectionType = "tvshows"),
            LibraryView(id = "3", serverId = "s1", name = "Playlists", collectionType = "playlists"),
            LibraryView(id = "4", serverId = "s1", name = "Sammlungen", collectionType = "boxsets"),
            LibraryView(id = "5", serverId = "s1", name = "Bücher und Mangas", collectionType = "books"),
            LibraryView(id = "6", serverId = "s1", name = "Musik", collectionType = "music"),
            LibraryView(id = "7", serverId = "s1", name = "Live TV", collectionType = "livetv"),
            LibraryView(id = "1", serverId = "s1", name = "Filme Duplicate", collectionType = "movies"),
            LibraryView(id = "8", serverId = "s1", name = "Anime", collectionType = null),
        )
        val filtered = CinemaLibraryViewFilter.filterVideoLibraries(raw)
        assertEquals(listOf("Filme", "Serien", "Anime"), filtered.map { it.name })
    }
}
