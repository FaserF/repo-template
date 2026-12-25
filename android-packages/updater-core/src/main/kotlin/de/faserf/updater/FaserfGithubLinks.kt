// SPDX-License-Identifier: MIT
package de.faserf.updater

import java.net.URI

/**
 * Single source of truth for GitHub repository, docs, release, API, Atom feed,
 * raw file, plugin manifest URLs, and owner/repo download asset verification.
 */
object FaserfGithubLinks {
    const val DEFAULT_WEB_BASE_URL = "https://github.com"
    const val DEFAULT_API_BASE_URL = "https://api.github.com"
    const val DEFAULT_RAW_BASE_URL = "https://raw.githubusercontent.com"

    private val OWNER_REPO_RE = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
    private val TRUSTED_ASSET_HOSTS = setOf(
        "github.com",
        "api.github.com",
        "raw.githubusercontent.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "codeload.github.com",
    )

    fun normalizeOwnerRepo(ownerRepo: String): String {
        val clean = ownerRepo.trim().trim('/')
        require(OWNER_REPO_RE.matches(clean)) { "Invalid GitHub owner/repo: '$ownerRepo'" }
        return clean
    }

    fun repoUrl(ownerRepo: String, webBaseUrl: String = DEFAULT_WEB_BASE_URL): String =
        "${webBaseUrl.trimEnd('/')}/${normalizeOwnerRepo(ownerRepo)}"

    fun docsUrl(
        ownerRepo: String,
        path: String = "",
        defaultBranch: String = "main",
        webBaseUrl: String = DEFAULT_WEB_BASE_URL,
    ): String {
        val repo = repoUrl(ownerRepo, webBaseUrl)
        val cleanPath = path.trim().trimStart('/')
        return if (cleanPath.isEmpty()) "$repo#readme" else "$repo/blob/${defaultBranch.trim('/')}/$cleanPath"
    }

    fun releasesUrl(ownerRepo: String, webBaseUrl: String = DEFAULT_WEB_BASE_URL): String =
        "${repoUrl(ownerRepo, webBaseUrl)}/releases"

    fun releaseTagUrl(
        ownerRepo: String,
        tag: String,
        webBaseUrl: String = DEFAULT_WEB_BASE_URL,
    ): String = "${releasesUrl(ownerRepo, webBaseUrl)}/tag/${tag.trim()}"

    fun latestReleaseApiUrl(
        ownerRepo: String,
        apiBaseUrl: String = DEFAULT_API_BASE_URL,
    ): String = "${apiBaseUrl.trimEnd('/')}/repos/${normalizeOwnerRepo(ownerRepo)}/releases/latest"

    fun repoIdLatestReleaseApiUrl(
        repoId: Long,
        apiBaseUrl: String = DEFAULT_API_BASE_URL,
    ): String {
        require(repoId > 0L) { "GitHub repoId must be positive: $repoId" }
        return "${apiBaseUrl.trimEnd('/')}/repositories/$repoId/releases/latest"
    }

    fun releasesApiUrl(
        ownerRepo: String,
        perPage: Int = 30,
        apiBaseUrl: String = DEFAULT_API_BASE_URL,
    ): String {
        val clamped = perPage.coerceIn(1, 100)
        return "${apiBaseUrl.trimEnd('/')}/repos/${normalizeOwnerRepo(ownerRepo)}/releases?per_page=$clamped"
    }

    fun atomFeedUrl(ownerRepo: String, webBaseUrl: String = DEFAULT_WEB_BASE_URL): String =
        "${repoUrl(ownerRepo, webBaseUrl)}/releases.atom"

    fun rawFileUrl(
        ownerRepo: String,
        path: String,
        branch: String = "main",
        rawBaseUrl: String = DEFAULT_RAW_BASE_URL,
    ): String {
        val cleanPath = path.trim().trimStart('/')
        require(cleanPath.isNotEmpty() && !cleanPath.contains("..")) { "Invalid raw file path: '$path'" }
        return "${rawBaseUrl.trimEnd('/')}/${normalizeOwnerRepo(ownerRepo)}/${branch.trim('/')}/$cleanPath"
    }

    fun pluginManifestUrl(
        ownerRepo: String,
        path: String = "manifest.json",
        branch: String = "main",
        rawBaseUrl: String = DEFAULT_RAW_BASE_URL,
    ): String = rawFileUrl(ownerRepo, path, branch, rawBaseUrl)

    /**
     * Verifies that [url] is an HTTPS URL hosted by GitHub and, for path-scoped GitHub
     * hosts (`github.com`, `api.github.com`, `raw.githubusercontent.com`, `codeload.github.com`),
     * belongs to [expectedOwnerRepo] (case-insensitive).
     */
    fun verifyTrustedAssetUrl(url: String, expectedOwnerRepo: String): Boolean {
        val expected = runCatching { normalizeOwnerRepo(expectedOwnerRepo).lowercase() }.getOrNull() ?: return false
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase() ?: return false
        if (host !in TRUSTED_ASSET_HOSTS) return false
        if (!uri.userInfo.isNullOrEmpty()) return false
        val path = uri.rawPath.orEmpty().lowercase()
        if (path.contains("..")) return false
        return when (host) {
            "github.com", "raw.githubusercontent.com", "codeload.github.com" ->
                path.startsWith("/$expected/")
            "api.github.com" ->
                path.startsWith("/repos/$expected/") || path.startsWith("/repositories/")
            "objects.githubusercontent.com", "release-assets.githubusercontent.com" -> true
            else -> false
        }
    }
}
