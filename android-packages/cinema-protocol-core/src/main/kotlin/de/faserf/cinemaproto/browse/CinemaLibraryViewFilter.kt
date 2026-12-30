// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.browse

import de.faserf.cinemaproto.api.LibraryView

/**
 * Pure Plezy-V3 Jellyfin/Emby `/Views` filter removing virtual/non-video views
 * (`playlists`, `boxsets`, `music`, `books`, `livetv`, `folders`) so the Cinema library selector
 * never duplicates virtual modes (`Collections`, `Playlists`, `Folders`).
 */
object CinemaLibraryViewFilter {
    private val EXCLUDED_TYPES = setOf(
        "books",
        "music",
        "playlists",
        "boxsets",
        "livetv",
        "folders",
        "audiobooks",
        "photos",
    )
    private val EXCLUDED_NAMES = setOf(
        "playlists",
        "collections",
        "sammlungen",
        "books",
        "bücher und mangas",
        "buecher und mangas",
        "music",
        "musik",
        "live tv",
        "livetv",
        "folders",
        "ordner",
    )
    private val NON_VIDEO_SUBSTRINGS = listOf("buch", "bücher", "book", "manga", "music", "musik", "audio", "podcast", "radio")

    fun filterVideoLibraries(views: List<LibraryView>): List<LibraryView> {
        if (views.isEmpty()) return emptyList()
        val seenIds = mutableSetOf<String>()
        return views.filter { view ->
            if (!seenIds.add(view.id)) return@filter false
            val typeLow = view.collectionType?.trim()?.lowercase().orEmpty()
            val nameLow = view.name.trim().lowercase()
            if (typeLow in EXCLUDED_TYPES) return@filter false
            if (nameLow in EXCLUDED_NAMES) return@filter false
            if (NON_VIDEO_SUBSTRINGS.any { it in nameLow } && typeLow !in setOf("movies", "tvshows")) {
                return@filter false
            }
            true
        }
    }
}
