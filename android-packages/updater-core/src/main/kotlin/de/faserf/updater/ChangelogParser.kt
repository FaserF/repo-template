// SPDX-License-Identifier: MIT
package de.faserf.updater

/** Structured release entry parsed from a conventional `CHANGELOG.md` or GitHub Release body. */
data class ChangelogEntry(
    val version: String,
    val date: String? = null,
    val sections: List<ChangelogSection> = emptyList(),
    val rawContent: String = "",
    val htmlUrl: String = "",
) {
    val isPrerelease: Boolean get() = version.contains('-')

    val totalChanges: Int get() = sections.sumOf { section -> section.changeCount }

    fun countOf(kind: ChangelogSection.Kind): Int =
        sections.sumOf { section -> if (section.kind == kind) section.changeCount else 0 }
}

data class ChangelogSection(
    val kind: Kind,
    val title: String?,
    val items: List<ChangelogItem>,
) {
    enum class Kind { FEATURES, FIXES, IMPROVEMENTS, PERFORMANCE, APP_SUPPORT, OTHER }

    val changeCount: Int get() = items.count { it.isBullet }
}

data class ChangelogItem(
    val scope: String?,
    val text: String,
    val isBullet: Boolean = true,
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
    private val SECTION_HEADING_RE = Regex("""^\s*#{1,6}\s+(.+?)\s*$""")
    private val HEADING_DECORATION_RE = Regex("""^[^\p{L}\p{N}]+""")
    private val BULLET_RE = Regex("""^\s*(?:[*+-]|\d+[.)])\s+(.+?)\s*$""")
    private val SCOPED_BODY_RE = Regex("""^\*\*(.+?):\*\*\s*(.*)$""")
    private val COMMIT_LINK_RE = Regex("""\s*\(\[([0-9a-f]{7,})]\([^)]+/commit/[^)]+\)\)""")
    private val IMAGE_RE = Regex("""!\[[^]]*]\([^)]*\)""")
    private val NOISE_LINE_RE = Regex(
        """^\s*(?:[-=_*~]{3,}|[<=>]{7}.*|```.*|<[^>]+>|(?:signed-off-by|co-authored-by):.*)\s*$""",
        RegexOption.IGNORE_CASE,
    )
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
            ChangelogEntry(
                version = version,
                date = date,
                sections = parseSections(cleaned),
                rawContent = cleaned,
                htmlUrl = rel.htmlUrl,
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
            entries.add(
                ChangelogEntry(
                    version = ver,
                    date = currentDate,
                    sections = parseSections(cleaned),
                    rawContent = cleaned,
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
                .replace(COMMIT_LINK_RE, "")
                .replace(IMAGE_RE, "")
                .trim(),
        )

    fun parseSections(cleanedBody: String): List<ChangelogSection> {
        if (cleanedBody.isBlank()) return emptyList()
        val buckets = linkedMapOf<Pair<ChangelogSection.Kind, String?>, MutableList<ChangelogItem>>()
        var activeKey: Pair<ChangelogSection.Kind, String?> = ChangelogSection.Kind.OTHER to null

        for (rawLine in cleanedBody.split('\n')) {
            val line = rawLine.trimEnd()
            if (line.isBlank() || NOISE_LINE_RE.matches(line)) continue

            val headingMatch = SECTION_HEADING_RE.find(line)
            if (headingMatch != null) {
                val rawTitle = headingMatch.groupValues[1].replace(HEADING_DECORATION_RE, "").trim()
                if (rawTitle.isNotBlank()) {
                    val kind = classifyHeading(rawTitle)
                    activeKey = kind to rawTitle
                }
                continue
            }

            val bulletMatch = BULLET_RE.find(line)
            if (bulletMatch != null) {
                val body = bulletMatch.groupValues[1].trim()
                val scoped = SCOPED_BODY_RE.find(body)
                val scope = scoped?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                val text = (scoped?.groupValues?.get(2) ?: body).trim()
                if (text.isEmpty() || EXPERIMENTAL_ADD_RE.containsMatchIn(text)) continue
                buckets.getOrPut(activeKey) { mutableListOf() }.add(ChangelogItem(scope, text, isBullet = true))
            } else {
                val prose = line.removePrefix(">").trim()
                if (prose.isNotBlank()) {
                    buckets.getOrPut(activeKey) { mutableListOf() }.add(ChangelogItem(null, prose, isBullet = false))
                }
            }
        }

        return buckets
            .filterValues { it.isNotEmpty() }
            .entries
            .map { (key, items) -> ChangelogSection(kind = key.first, title = key.second, items = items) }
            .sortedBy { it.kind.ordinal }
    }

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
            else -> ChangelogSection.Kind.OTHER
        }
    }
}
