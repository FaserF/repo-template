// SPDX-License-Identifier: MIT
package de.faserf.designsystem.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GamePrimitivesTest {
    @Test
    fun `qr encoder produces deterministic square matrix with valid finder patterns`() {
        val url = "https://hub.example.org/?nexscore_room=AB234"
        val m1 = QrMatrixEncoder.encode(url)
        val m2 = QrMatrixEncoder.encode(url)
        assertTrue(m1.size >= 21)
        assertEquals(m1.size, m1[0].size)
        for (r in m1.indices) {
            assertTrue(m1[r].contentEquals(m2[r]))
        }
        // Top-left, top-right, bottom-left finder corners
        assertTrue(m1[0][0] && m1[0][6] && m1[6][0] && m1[3][3])
        assertTrue(m1[0][m1.size - 1] && m1[0][m1.size - 7])
        assertTrue(m1[m1.size - 1][0] && m1[m1.size - 7][0])
    }
}
