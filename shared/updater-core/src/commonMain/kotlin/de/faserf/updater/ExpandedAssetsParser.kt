// SPDX-License-Identifier: MIT
package de.faserf.updater

/**
 * Pure-Kotlin parsers for GitHub Releases Atom feeds, `expanded_assets` HTML fragments,
 * and conventional `CHANGELOG.md` fallback sources.
 */
object ExpandedAssetsParser {
    private val ATOM_ENTRY = Regex("""<entry>([\s\S]*?)</entry>""")
    private val TAG_LINK = Regex("""/releases/tag/([^"/?#]+)""")
    private val PRE_RE = Regex("""-(alpha|a|beta|b|rc|dev)([-.]?\d+)?""", RegexOption.IGNORE_CASE)
    private val MD_HEADING = Regex(
        """^##\s+\[?v?([0-9][0-9A-Za-z._-]*)\]?(?:\s*[-–—]\s*(\d{4}-\d{2}-\d{2}))?.*$""",
        RegexOption.MULTILINE,
    )

    fun parseAtomReleases(xml: String): List<ReleaseInfo> = ATOM_ENTRY.findAll(xml).mapNotNull { m ->
        val block = m.groupValues[1]
        val href = Regex("""<link[^>]*href="([^"]+)"""").find(block)?.groupValues?.get(1).orEmpty()
        val tag = TAG_LINK.find(href)?.groupValues?.get(1) ?: return@mapNotNull null
        val title = Regex("""<title>([^<]*)</title>""").find(block)?.groupValues?.get(1) ?: tag
        val updated = Regex("""<updated>([^<]*)</updated>""").find(block)?.groupValues?.get(1).orEmpty()
        ReleaseInfo(
            tagName = tag,
            name = title,
            prerelease = PRE_RE.containsMatchIn(tag),
            draft = false,
            publishedAt = updated,
            htmlUrl = href,
            body = "",
            assets = emptyList(),
        )
    }.toList()

    fun parseExpandedAssetsHtml(html: String, ownerRepo: String): List<ReleaseAsset> {
        val escaped = Regex.escape(ownerRepo)
        val re = Regex("""href="(/$escaped/releases/download/[^"/]+/([^"?#]+))"""")
        val seen = LinkedHashSet<String>()
        return re.findAll(html).mapNotNull { m ->
            val relPath = m.groupValues[1]
            val name = m.groupValues[2]
            if (!seen.add(relPath) || name.isBlank()) return@mapNotNull null
            ReleaseAsset(
                name = name,
                size = 0L,
                digest = null,
                browserDownloadUrl = "https://github.com$relPath",
            )
        }.toList()
    }

    fun parseChangelogReleases(md: String, ownerRepo: String): List<ReleaseInfo> {
        val matches = MD_HEADING.findAll(md).toList()
        return matches.mapIndexedNotNull { idx, match ->
            val ver = VersionPrecedence.normalize(match.groupValues[1])
            if (ver.isEmpty()) return@mapIndexedNotNull null
            val date = match.groupValues[2]
            val end = if (idx + 1 < matches.size) matches[idx + 1].range.first else md.length
            val body = md.substring(match.range.last + 1, end).trim()
            val tag = "v$ver"
            ReleaseInfo(
                tagName = tag,
                name = tag,
                prerelease = PRE_RE.containsMatchIn(ver),
                draft = false,
                publishedAt = if (date.isNotEmpty()) "${date}T00:00:00Z" else "",
                htmlUrl = "https://github.com/$ownerRepo/releases/tag/$tag",
                body = body,
                assets = emptyList(),
            )
        }
    }
}
