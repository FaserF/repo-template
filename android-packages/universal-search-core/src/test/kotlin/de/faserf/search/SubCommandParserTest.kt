// SPDX-License-Identifier: MIT
package de.faserf.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubCommandParserTest {
    @Test
    fun parsesSlashCommandsAndArguments() {
        val ha = SubCommandParser.parse("/ha wohnzimmer")
        assertEquals(SearchScope.SMART_HOME, ha.scope)
        assertEquals("wohnzimmer", ha.cleanQuery)
        assertTrue(ha.isExplicitCommand)

        val doc = SubCommandParser.parse("/doc steuerbescheid")
        assertEquals(SearchScope.PAPERLESS, doc.scope)
        assertEquals("steuerbescheid", doc.cleanQuery)

        val fin = SubCommandParser.parse("/fin rechnung")
        assertEquals(SearchScope.FINANCE, fin.scope)
        assertEquals("rechnung", fin.cleanQuery)

        val play = SubCommandParser.parse("/play signal")
        assertEquals(SearchScope.STORE, play.scope)
        assertEquals("signal", play.cleanQuery)
    }

    @Test
    fun detectsQuestionAndCommandPalette() {
        val palette = SubCommandParser.parse("/")
        assertTrue(palette.showCommandPalette)

        val partial = SubCommandParser.parse("/fi")
        assertTrue(partial.showCommandPalette)
        assertTrue(SubCommandParser.matchingHints("/fi").any { it.scope == SearchScope.FINANCE })

        val qMark = SubCommandParser.parse("?was ist ein passkey")
        assertTrue(qMark.isAiQuestion)
        assertEquals(SearchScope.AI, qMark.scope)
        assertEquals("was ist ein passkey", qMark.cleanQuery)

        val natural = SubCommandParser.parse("wie wird das wetter morgen?")
        assertTrue(natural.isAiQuestion)
        assertFalse(natural.isExplicitCommand)
    }
}
