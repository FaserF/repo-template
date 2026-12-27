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

    @Test
    fun parsesReleaseAlertsDetailsCiMaintenanceAndStatsTables() {
        val release = ReleaseInfo(
            tagName = "v0.9.0",
            name = "Cevlon v0.9.0",
            body = """
                # Cevlon v0.9.0 ![Stable](https://img.shields.io/badge/channel-stable-brightgreen)

                > [!WARNING]
                > **Release Risk: High**
                > Contains substantial core codebase changes — verify backups before updating.

                > [!CAUTION]
                > **This release contains breaking changes. Please review before updating.**
                >
                > - ****plugins:** Migrate to v12 & add install_repo deep links** ([aaf11095](https://github.com/org/repo/commit/aaf11095))

                ### ✨ New Features

                - **docker:** Add sanitized stacks ([39f1f8bc](https://github.com/org/repo/commit/39f1f8bc))

                <details>
                <summary>Show 2 more changes…</summary>

                - **tv:** Fix focus lock ([db49bd7a](https://github.com/org/repo/commit/db49bd7a), [d9756f42](https://github.com/org/repo/commit/d9756f42))

                </details>

                #### 🔄 CI / CD

                - **ci:** Bump template-sync ref to v12 ([8dca9064](https://github.com/org/repo/commit/8dca9064))

                #### 🔧 Maintenance

                - **v12:** Update workflow template_ref inputs to v12 ([07a3bb6b](https://github.com/org/repo/commit/07a3bb6b))

                ---
                *186 significant changes from 196 commits since `v0.8.0`.*

                | Detail | Value |
                |---|---|
                | **Version** | `0.9.0` |
                | **Full Changelog** | [`v0.8.0...v0.9.0`](https://github.com/org/repo/compare/v0.8.0...v0.9.0) |

                ### 📊 Release & Download Statistics
                | Metric | Value |
                |---|---|
                | **Published Releases (recent)** | `18` |
                | **Total Asset Downloads** | `159` |
                | **Previous Release Downloads** | `15` |
            """.trimIndent(),
            publishedAt = "2026-12-27T21:13:00Z",
            htmlUrl = "https://github.com/org/repo/releases/tag/v0.9.0",
        )

        val entries = ChangelogParser.fromReleases(listOf(release))
        assertEquals(1, entries.size)
        val entry = entries.single()

        // Alerts extracted cleanly
        assertEquals(2, entry.alerts.size)
        assertEquals(ChangelogAlert.Kind.WARNING, entry.alerts[0].kind)
        assertEquals("Release Risk: High", entry.alerts[0].title)
        assertEquals(ChangelogAlert.Kind.CAUTION, entry.alerts[1].kind)
        assertTrue(entry.alerts[1].lines.first().contains("plugins:"))

        // Sections properly categorized with zero raw table/pipe/summary artifacts
        assertEquals(2, entry.countOf(ChangelogSection.Kind.FEATURES))
        assertEquals(1, entry.countOf(ChangelogSection.Kind.CI_CD))
        assertEquals(1, entry.countOf(ChangelogSection.Kind.MAINTENANCE))
        assertEquals(0, entry.countOf(ChangelogSection.Kind.OTHER))
        val allText = entry.sections.flatMap { it.items }.joinToString(" ") { it.text }
        assertFalse(allText.contains("|---|"))
        assertFalse(allText.contains("Metric"))
        assertFalse(allText.contains("Show 2 more"))
        assertFalse(allText.contains("db49bd7a"))
        assertFalse(allText.contains("significant changes from"))

        // Stats & Release Info tables extracted cleanly
        assertEquals(2, entry.stats.size)
        assertEquals("Release Info", entry.stats[0].title)
        assertEquals(ChangelogMetric("Version", "0.9.0"), entry.stats[0].rows[0])
        assertEquals(ChangelogMetric("Full Changelog", "v0.8.0...v0.9.0"), entry.stats[0].rows[1])
        assertEquals("Release & Download Statistics", entry.stats[1].title)
        assertEquals(3, entry.stats[1].rows.size)
        assertEquals(ChangelogMetric("Published Releases (recent)", "18"), entry.stats[1].rows[0])
        assertEquals(ChangelogMetric("Total Asset Downloads", "159"), entry.stats[1].rows[1])
    }
}
