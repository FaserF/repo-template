// SPDX-License-Identifier: MIT
package de.faserf.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangelogParserTest {
    @Test
    fun parsesConventionalHeadingsScopesAndStripsNoise() {
        val md = """
            # [1.4.0](https://github.com/org/repo/compare/v1.3.0...v1.4.0) (2026-12-20)

            ### Features
            * **Updater:** Add wavy progress ring ([abcdef1](https://github.com/org/repo/commit/abcdef123456))
            * Add experimental support for `9.9.9`
            * See https://github.com/org/repo/pull/42

            ### Bug Fixes
            * **UI:** Fix glass blur fallback on OLED

            # 1.3.0 (2026-12-10)
            * Initial timeline release
        """.trimIndent()

        val entries = ChangelogParser.parseMarkdown(md)
        assertEquals(2, entries.size)
        val first = entries[0]
        assertEquals("1.4.0", first.version)
        assertEquals("2026-12-20", first.date)
        assertFalse(first.isPrerelease)
        assertEquals(2, first.countOf(ChangelogSection.Kind.FEATURES))
        assertEquals(1, first.countOf(ChangelogSection.Kind.FIXES))
        assertEquals("Updater", first.sections.first().items.first().scope)
        assertFalse(first.rawContent.contains("abcdef1"))
        assertTrue(first.rawContent.contains("[#42]"))
    }

    @Test
    fun shortensGithubRefAndCompareLinks() {
        assertEquals("#371", ChangelogParser.shortGithubLabel("https://github.com/org/repo/pull/371"))
        assertEquals("#88", ChangelogParser.shortGithubLabel("https://github.com/org/repo/issues/88/"))
        assertEquals("v1.0...v1.1", ChangelogParser.shortGithubLabel("https://github.com/org/repo/compare/v1.0...v1.1"))
    }
}
