// SPDX-License-Identifier: MIT
package de.faserf.updater

/** Structured release entry parsed from a conventional `CHANGELOG.md` or GitHub Release body. */
data class ChangelogEntry(
    val version: String,
    val date: String? = null,
    val sections: List<ChangelogSection> = emptyList(),
    val rawContent: String = "",
    val htmlUrl: String = "",
    val alerts: List<ChangelogAlert> = emptyList(),
    val stats: List<ChangelogTableGroup> = emptyList(),
) {
    val isPrerelease: Boolean get() = version.contains('-')

    val totalChanges: Int get() = sections.sumOf { section -> section.changeCount }

    fun countOf(kind: ChangelogSection.Kind): Int =
        sections.sumOf { section -> if (section.kind == kind) section.changeCount else 0 }
}

data class ChangelogAlert(
    val kind: Kind,
    val title: String,
    val lines: List<String>,
) {
    enum class Kind { WARNING, CAUTION, IMPORTANT, NOTE }
}

data class ChangelogMetric(
    val label: String,
    val value: String,
)

data class ChangelogTableGroup(
    val title: String,
    val rows: List<ChangelogMetric>,
)

data class ChangelogSection(
    val kind: Kind,
    val title: String?,
    val items: List<ChangelogItem>,
) {
    enum class Kind { FEATURES, FIXES, IMPROVEMENTS, PERFORMANCE, APP_SUPPORT, CI_CD, MAINTENANCE, OTHER }

    val changeCount: Int get() = items.count { it.isBullet }
}

data class ChangelogItem(
    val scope: String?,
    val text: String,
    val isBullet: Boolean = true,
)

data class ParsedChangelogBody(
    val sections: List<ChangelogSection>,
    val alerts: List<ChangelogAlert>,
    val stats: List<ChangelogTableGroup>,
)

/**
 * Clean-room parser turning GitHub Release bodies and conventional-changelog markdown into
 * structured timeline entries, stripping commit-hash clutter, images, and boilerplate bullets.
 */
object ChangelogParser {
    private val VERSION_HEADING_RE = Regex(
        """^#{1,3}\s+(?:(?!\[?v?\d)\S+\s+)?(?:\[v?([^\]\s]+)](?:\([^)]*\))?|v?([^\s\[(]+))\s*(?:\((\d{4}-\d{2}-\d{2})\)|[-–—]\s*(\d{4}-\d{2}-\d{2}))?""",
        RegexOption.IGNORE_CASE,
    )
    private val RELEASE_TOP_TITLE_RE = Regex("""^#\s+.+?\bv?\d+\.\d+""", RegexOption.IGNORE_CASE)
    private val SECTION_HEADING_RE = Regex("""^\s*#{1,6}\s+(.+?)\s*$""")
    private val HEADING_DECORATION_RE = Regex("""^[^\p{L}\p{N}]+""")
    private val BULLET_RE = Regex("""^\s*(?:[*+-]|\d+[.)])\s+(.+?)\s*$""")
    private val SCOPED_BODY_RE = Regex("""^\*{2,4}(.+?):\*{1,4}\s*(.*)$""")
    private val COMMIT_LINK_RE = Regex("""\s*\(\[([0-9a-f]{7,})]\([^)]+/commit/[^)]+\)\)""")
    private val MULTI_COMMIT_PAREN_RE = Regex("""\s*\((?:\[([0-9a-f]{7,})]\([^)]+/commit/[^)]+\)(?:,\s*)?)+\)""")
    private val IMAGE_RE = Regex("""!\[[^]]*]\([^)]*\)""")
    private val DETAILS_SUMMARY_RE = Regex("""^\s*</?(?:details|summary)(?:\s[^>]*)?>.*$""", RegexOption.IGNORE_CASE)
    private val NOISE_LINE_RE = Regex(
        """^\s*(?:[-=_*~]{3,}|[<=>]{7}.*|```.*|<[^>]+>|(?:signed-off-by|co-authored-by):.*)\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val ALERT_MARKER_RE = Regex("""^>\s*\[!(WARNING|CAUTION|IMPORTANT|NOTE)]\s*(.*)$""", RegexOption.IGNORE_CASE)
    private val TABLE_ROW_RE = Regex("""^\s*\|(.+)\|\s*$""")
    private val TABLE_SEP_RE = Regex("""^\s*\|(?:\s*:?-{2,}:?\s*\|)+\s*$""")
    private val FOOTER_SUMMARY_RE = Regex("""^\*[^*]+\b(?:significant\s+changes|commits?\s+since)\b[^*]*\*$""", RegexOption.IGNORE_CASE)
    private val MD_LINK_RE = Regex("""\[([^]]+)]\([^)\s]+\)""")
    private val EXPERIMENTAL_ADD_RE = Regex("""^Add(?:ed)?\s+experimental\s+support\s+for\b""", RegexOption.IGNORE_CASE)
    private val GITHUB_REF_URL_RE = Regex("""https?://github\.com/[^/]+/[^/]+/(?:pull|issues)/(\d+)/?""", RegexOption.IGNORE_CASE)
    private val GITHUB_COMPARE_URL_RE = Regex("""https?://github\.com/[^/]+/[^/]+/compare/([^\s)?#]+)""", RegexOption.IGNORE_CASE)
    private val BARE_URL_RE = Regex("""(?<![(\[])(https?://github\.com/[^\s<>)]+)""", RegexOption.IGNORE_CASE)

    /** Parses a list of GitHub [ReleaseInfo] objects into structured [ChangelogEntry] items. */
    fun fromReleases(releases: List<ReleaseInfo>): List<ChangelogEntry> =
        releases.mapNotNull { rel ->
            val version = rel.tagName.removePrefix("v").trim()
            if (version.isEmpty()) return@mapNotNull null
            val date = rel.publishedAt.take(10).takeIf { it.matches(Regex("""\d{4}-\d{2}-\d{2}""")) }
            val cleaned = cleanMarkdown(rel.body)
            val parsed = parseStructured(cleaned)
            ChangelogEntry(
                version = version,
                date = date,
                sections = parsed.sections,
                rawContent = cleaned,
                htmlUrl = rel.htmlUrl,
                alerts = parsed.alerts,
                stats = parsed.stats,
            )
        }

    /** Parses a multi-version conventional `CHANGELOG.md` string. */
    fun parseMarkdown(markdown: String, maxEntries: Int = 50): List<ChangelogEntry> {
        val lines = markdown.replace("\r\n", "\n").split('\n')
        val entries = mutableListOf<ChangelogEntry>()
        var currentVer: String? = null
        var currentDate: String? = null
        val buffer = StringBuilder()

        fun flush() {
            val ver = currentVer ?: return
            val cleaned = cleanMarkdown(buffer.toString())
            val parsed = parseStructured(cleaned)
            entries.add(
                ChangelogEntry(
                    version = ver,
                    date = currentDate,
                    sections = parsed.sections,
                    rawContent = cleaned,
                    alerts = parsed.alerts,
                    stats = parsed.stats,
                ),
            )
            buffer.setLength(0)
        }

        for (line in lines) {
            val match = if (line.startsWith("# ") || line.startsWith("## ")) VERSION_HEADING_RE.find(line) else null
            val rawVer = match?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }.orEmpty()
            val looksLikeVersion = rawVer.isNotEmpty() && rawVer[0].isDigit()
            if (match != null && looksLikeVersion) {
                if (entries.size >= maxEntries) break
                flush()
                currentVer = rawVer
                currentDate = match.groupValues[3].ifEmpty { match.groupValues[4] }.ifEmpty { null }
            } else if (currentVer != null) {
                buffer.appendLine(line)
            }
        }
        if (entries.size < maxEntries) flush()
        return entries
    }

    /** Shortens raw GitHub PR/issue/compare URLs to compact readable labels (`#123`, `v1...v2`). */
    fun shortenGithubLinks(text: String): String = BARE_URL_RE.replace(text) { match ->
        val url = match.value
        val label = shortGithubLabel(url)
        if (label != url) "[$label]($url)" else url
    }

    fun shortGithubLabel(url: String): String {
        GITHUB_REF_URL_RE.find(url)?.let { return "#${it.groupValues[1]}" }
        GITHUB_COMPARE_URL_RE.find(url)?.let { return it.groupValues[1] }
        return url
    }

    fun cleanMarkdown(raw: String): String =
        shortenGithubLinks(
            raw.replace("\r\n", "\n")
                .replace(MULTI_COMMIT_PAREN_RE, "")
                .replace(COMMIT_LINK_RE, "")
                .replace(IMAGE_RE, "")
                .trim(),
        )

    fun parseSections(cleanedBody: String): List<ChangelogSection> = parseStructured(cleanedBody).sections

    fun parseStructured(cleanedBody: String): ParsedChangelogBody {
        if (cleanedBody.isBlank()) return ParsedChangelogBody(emptyList(), emptyList(), emptyList())
        val buckets = linkedMapOf<Pair<ChangelogSection.Kind, String?>, MutableList<ChangelogItem>>()
        val alerts = mutableListOf<ChangelogAlert>()
        val stats = mutableListOf<ChangelogTableGroup>()
        var activeKey: Pair<ChangelogSection.Kind, String?> = ChangelogSection.Kind.OTHER to null
        var activeStatsTitle: String? = null

        val lines = cleanedBody.split('\n')
        var idx = 0
        while (idx < lines.size) {
            val line = lines[idx].trimEnd()
            val trimmed = line.trim()
            if (trimmed.isBlank() || NOISE_LINE_RE.matches(line) || DETAILS_SUMMARY_RE.matches(line)) {
                idx++
                continue
            }
            if (RELEASE_TOP_TITLE_RE.matches(trimmed) && idx == 0) {
                idx++
                continue
            }

            // GitHub Alert block (> [!WARNING] / [!CAUTION] / [!IMPORTANT] / [!NOTE])
            val alertMatch = ALERT_MARKER_RE.find(trimmed)
            if (alertMatch != null) {
                val kind = runCatching { ChangelogAlert.Kind.valueOf(alertMatch.groupValues[1].uppercase()) }
                    .getOrDefault(ChangelogAlert.Kind.NOTE)
                val firstRemainder = alertMatch.groupValues[2].trim()
                val collected = mutableListOf<String>()
                if (firstRemainder.isNotBlank()) collected.add(firstRemainder)
                idx++
                while (idx < lines.size) {
                    val nextTrim = lines[idx].trim()
                    if (!nextTrim.startsWith(">")) break
                    val inner = nextTrim.removePrefix(">").trim()
                    if (inner.isNotBlank()) collected.add(inner)
                    idx++
                }
                val title = stripOuterEmphasis(collected.firstOrNull().orEmpty().ifBlank { kind.name.lowercase().replaceFirstChar { it.uppercase() } })
                val bodyLines = collected.drop(1).map { rawAlertLine ->
                    val cleanedLine = rawAlertLine.replace(Regex("""^\s*[-*]\s+"""), "")
                        .replace("****", "**")
                    stripOuterEmphasis(cleanedLine)
                }
                alerts.add(ChangelogAlert(kind = kind, title = title, lines = bodyLines))
                continue
            }

            // Markdown table block (| Col | Val |)
            if (TABLE_ROW_RE.matches(trimmed)) {
                val tableLines = mutableListOf<String>()
                while (idx < lines.size && TABLE_ROW_RE.matches(lines[idx].trim())) {
                    tableLines.add(lines[idx].trim())
                    idx++
                }
                val rows = parseMarkdownTableRows(tableLines)
                if (rows.isNotEmpty()) {
                    val title = activeStatsTitle ?: "Release Info"
                    stats.add(ChangelogTableGroup(title = title, rows = rows))
                }
                continue
            }

            if (FOOTER_SUMMARY_RE.matches(trimmed)) {
                idx++
                continue
            }

            val headingMatch = SECTION_HEADING_RE.find(line)
            if (headingMatch != null) {
                val rawTitle = headingMatch.groupValues[1].replace(HEADING_DECORATION_RE, "").trim()
                if (rawTitle.isNotBlank()) {
                    if (isStatsHeading(rawTitle)) {
                        activeStatsTitle = rawTitle
                    } else {
                        activeStatsTitle = null
                        val kind = classifyHeading(rawTitle)
                        activeKey = kind to rawTitle
                    }
                }
                idx++
                continue
            }

            val bulletMatch = BULLET_RE.find(line)
            if (bulletMatch != null) {
                val rawBody = bulletMatch.groupValues[1].trim()
                val scoped = SCOPED_BODY_RE.find(rawBody)
                val scope = scoped?.groupValues?.get(1)?.trim('*')?.trim()?.takeIf { it.isNotEmpty() }
                val rawText = (scoped?.groupValues?.get(2) ?: rawBody).trim()
                val text = normalizeBulletText(rawText)
                if (text.isNotEmpty() && !EXPERIMENTAL_ADD_RE.containsMatchIn(text)) {
                    buckets.getOrPut(activeKey) { mutableListOf() }.add(ChangelogItem(scope, text, isBullet = true))
                }
            } else {
                val prose = trimmed.removePrefix(">").trim()
                if (prose.isNotBlank() && !isStatsOnlyPlaceholder(prose)) {
                    buckets.getOrPut(activeKey) { mutableListOf() }.add(ChangelogItem(null, prose, isBullet = false))
                }
            }
            idx++
        }

        val sections = buckets
            .filterValues { it.isNotEmpty() }
            .entries
            .map { (key, items) -> ChangelogSection(kind = key.first, title = key.second, items = items) }
            .sortedBy { it.kind.ordinal }
        return ParsedChangelogBody(sections = sections, alerts = alerts, stats = stats)
    }

    private fun parseMarkdownTableRows(tableLines: List<String>): List<ChangelogMetric> {
        val hasSep = tableLines.size >= 2 && TABLE_SEP_RE.matches(tableLines[1])
        val dataLines = if (hasSep) tableLines.drop(2) else tableLines.filterNot { TABLE_SEP_RE.matches(it) }
        return dataLines.mapNotNull { row ->
            val cells = splitTableRow(row)
            if (cells.size < 2) return@mapNotNull null
            val label = cleanTableCell(cells[0])
            val value = cleanTableCell(cells.drop(1).joinToString(" · "))
            if (label.isBlank() || value.isBlank()) null else ChangelogMetric(label, value)
        }
    }

    private fun splitTableRow(row: String): List<String> =
        row.trim().removePrefix("|").removeSuffix("|").split(Regex("""(?<!\\)\|""")).map { it.trim().replace("\\|", "|") }

    private fun cleanTableCell(raw: String): String {
        val unlinked = MD_LINK_RE.replace(raw.trim()) { it.groupValues[1] }
        return stripOuterEmphasis(unlinked).replace("`", "").trim()
    }

    private fun stripOuterEmphasis(raw: String): String {
        var s = raw.trim()
        while (s.length >= 4 && s.startsWith("**") && s.endsWith("**")) {
            s = s.substring(2, s.length - 2).trim()
        }
        return s
    }

    private fun normalizeBulletText(raw: String): String {
        var s = raw.trim()
        if (s.endsWith("**") && !s.startsWith("**") && s.count { it == '*' } % 4 == 2) {
            s = s.removeSuffix("**").trim()
        }
        return stripOuterEmphasis(s)
    }

    private fun isStatsHeading(title: String): Boolean {
        val lower = title.lowercase()
        return lower.contains("stat") || lower.contains("download") || lower.contains("release info") || lower.contains("metric")
    }

    private fun isStatsOnlyPlaceholder(prose: String): Boolean =
        prose.startsWith("|") || TABLE_SEP_RE.matches(prose)

    internal fun classifyHeading(title: String): ChangelogSection.Kind {
        val lower = title.lowercase()
        return when {
            lower.contains("feat") || lower.contains("added") || lower.contains("new") || lower.contains("neu") ->
                ChangelogSection.Kind.FEATURES
            lower.contains("fix") || lower.contains("bug") || lower.contains("beheb") ->
                ChangelogSection.Kind.FIXES
            lower.contains("perf") || lower.contains("speed") || lower.contains("optim") ->
                ChangelogSection.Kind.PERFORMANCE
            lower.contains("improv") || lower.contains("chang") || lower.contains("refactor") || lower.contains("verbesser") ->
                ChangelogSection.Kind.IMPROVEMENTS
            lower.contains("app") || lower.contains("support") || lower.contains("compat") ->
                ChangelogSection.Kind.APP_SUPPORT
            lower.contains("ci") || lower.contains("cd") || lower.contains("workflow") || lower.contains("pipeline") || lower.contains("build") ->
                ChangelogSection.Kind.CI_CD
            lower.contains("maint") || lower.contains("chore") || lower.contains("depend") || lower.contains("docs") || lower.contains("test") || lower.contains("misc") ->
                ChangelogSection.Kind.MAINTENANCE
            else -> ChangelogSection.Kind.OTHER
        }
    }
}
