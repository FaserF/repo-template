// SPDX-License-Identifier: MIT
package de.faserf.updater

private val GH_REL_DL_RE = Regex(
    "^https?://github\\.com/([^/]+/[^/]+)/releases/download/(.+)/[^/]+$",
    RegexOption.IGNORE_CASE,
)
private val GH_RAW_RE = Regex(
    "^https?://raw\\.githubusercontent\\.com/([^/]+/[^/]+)/",
    RegexOption.IGNORE_CASE,
)

internal fun deriveJellyfinReleaseUrl(
    overview: String,
    repoUrl: String,
    sourceUrl: String,
): String {
    val ov = overview.trim()
    if ((ov.startsWith("http://") || ov.startsWith("https://")) &&
        !ov.lowercase().endsWith("/manifest.json")
    ) {
        return ov
    }
    val src = sourceUrl.trim()
    GH_REL_DL_RE.find(src)?.let { m ->
        return "https://github.com/${m.groupValues[1]}/releases/tag/${m.groupValues[2]}"
    }
    GH_RAW_RE.find(src)?.let { m ->
        return "https://github.com/${m.groupValues[1]}/releases"
    }
    val repo = repoUrl.trim()
    GH_RAW_RE.find(repo)?.let { m ->
        return "https://github.com/${m.groupValues[1]}/releases"
    }
    if (repo.lowercase().endsWith("/manifest.json")) {
        return repo.substringBeforeLast('/')
    }
    return repo.ifBlank { src }
}
