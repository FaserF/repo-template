// SPDX-License-Identifier: MIT
package de.faserf.mediacore.providers

import de.faserf.mediacore.sync.MediaHubShelf
import de.faserf.mediacore.sync.MediaHubTrack
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OfflineFeedSnapshotStoreTest {
    @Test
    fun saveLoadAndClearRoundTrip() {
        val tmpFile = File.createTempFile("feed_snapshot_test_", ".json")
        tmpFile.delete()
        val store = OfflineFeedSnapshotStore(tmpFile)
        assertNull(store.load())

        val snapshot = OfflineFeedSnapshot(
            savedAtEpochMs = 123_456L,
            homeShelves = listOf(
                MediaHubShelf(
                    id = "s1",
                    title = "Favorites",
                    items = listOf(
                        MediaHubTrack(
                            id = "t1",
                            title = "Midnight",
                            artist = "Nova",
                            provider = MusicSourceProvider.SPOTIFY,
                        ),
                    ),
                ),
            ),
            libraryTracks = listOf(
                PlaybackTrack(id = "lib1", uri = "https://x/1", title = "Echo", artist = "Aria", source = "youtube_music"),
            ),
            playlists = listOf(DirectPlaylistSummary("pl1", "Chill", "spotify", trackCount = 12)),
            likedTrackIds = setOf("t1", "lib1"),
        )

        assertTrue(store.save(snapshot))
        val loaded = store.load()
        assertNotNull(loaded)
        assertEquals(123_456L, loaded?.savedAtEpochMs)
        assertEquals("Favorites", loaded?.homeShelves?.firstOrNull()?.title)
        assertEquals("Midnight", loaded?.homeShelves?.firstOrNull()?.items?.firstOrNull()?.title)
        assertEquals("lib1", loaded?.libraryTracks?.firstOrNull()?.id)
        assertEquals("Chill", loaded?.playlists?.firstOrNull()?.title)
        assertEquals(setOf("t1", "lib1"), loaded?.likedTrackIds)

        store.clear()
        assertNull(store.load())
    }

    @Test
    fun corruptFileReturnsNullWithoutThrowing() {
        val tmpFile = File.createTempFile("feed_corrupt_", ".json")
        tmpFile.writeText("{not valid json", Charsets.UTF_8)
        try {
            assertNull(OfflineFeedSnapshotStore(tmpFile).load())
        } finally {
            tmpFile.delete()
        }
    }
}
