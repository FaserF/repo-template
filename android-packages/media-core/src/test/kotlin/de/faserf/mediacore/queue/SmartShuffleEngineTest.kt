// SPDX-License-Identifier: MIT
package de.faserf.mediacore.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SmartShuffleEngineTest {
    @Test
    fun pinsAnchorAtSlotZeroAndSpacesOutSameArtist() {
        val artists = listOf(
            "Daft Punk",
            "Daft Punk",
            "Daft Punk",
            "Justice",
            "M83",
            "Kavinsky",
        )
        val order = SmartShuffleEngine.create(artists, anchorIndex = 0, random = Random(42))
        val list = order.toOrderList()
        assertEquals(artists.size, list.size)
        assertEquals(0, list.first())
        assertEquals(artists.indices.toSet(), list.toSet())
        val adjacentSameArtist = (0 until list.lastIndex).count { i ->
            artists[list[i]] == artists[list[i + 1]]
        }
        assertTrue("Expected zero adjacent same-artist tracks, got $adjacentSameArtist in $list", adjacentSameArtist == 0)
    }

    @Test
    fun nextAndPreviousWrapCleanly() {
        val order = SmartShuffleEngine.create(listOf("A", "B", "C"), anchorIndex = 1, random = Random(7))
        val list = order.toOrderList()
        assertEquals(list[1], order.nextIndex(list[0]))
        assertEquals(list[0], order.nextIndex(list[2]))
        assertEquals(list[2], order.previousIndex(list[0]))
    }
}
