// SPDX-License-Identifier: MIT
package de.faserf.common

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SeerrWallpaperDiskCacheTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun encodeDecodePreservesAllHeroFields() = runTest {
        val items = listOf(
            SeerrWallpaperItem(
                id = "jf_42",
                title = "Dune: Part Two",
                year = "2024",
                rating = "8.8",
                genres = listOf("Sci-Fi", "Adventure"),
                overview = "Desert epic.",
                backdropUrl = "https://image.tmdb.org/t/p/w1280/dune.jpg",
                recommendedFor = "Alex",
                mediaType = "movie",
                tmdbId = 693134,
                reason = "Top Pick",
                source = "jellyfin",
                libraryName = "4K Movies",
                jellyfinItemId = "42",
                logoUrl = "https://example.invalid/logo.png",
                trailerUrl = "https://example.invalid/trailer.mp4",
                previewStreamUrl = "https://example.invalid/preview.m3u8",
            ),
        )
        val store = SeerrWallpaperDiskCache.storeForDir(temp.root)
        store.write(items)
        val loaded = store.read(allowStale = true)?.value
        assertNotNull(loaded)
        assertEquals(items, loaded)
    }
}
