// SPDX-License-Identifier: MIT
package de.faserf.designsystem.glass

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class FaserfInstantPlaceholdersTest {
    @Test
    fun accentColorsAreDeterministicPerSeed() {
        val a1 = InstantPlaceholderStyle.accentColorsFor("com.netflix.ninja")
        val a2 = InstantPlaceholderStyle.accentColorsFor("com.netflix.ninja")
        assertEquals(a1, a2)
        val b = InstantPlaceholderStyle.accentColorsFor("org.jellyfin.androidtv")
        // Verify palette indexing stays valid even for negative/empty seeds.
        assertEquals(
            InstantPlaceholderStyle.accentColorsFor("cevlon"),
            InstantPlaceholderStyle.accentColorsFor("   "),
        )
        assertNotEquals(Color.Transparent, b.first)
    }

    @Test
    fun monogramExtractsTwoCharacterBadge() {
        assertEquals("NP", InstantPlaceholderStyle.monogramFor("Netflix Player"))
        assertEquals("JE", InstantPlaceholderStyle.monogramFor("Jellyfin"))
        assertEquals("?", InstantPlaceholderStyle.monogramFor("   "))
        assertEquals("TV", InstantPlaceholderStyle.monogramFor("  tv  "))
    }
}
