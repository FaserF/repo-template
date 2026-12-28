// SPDX-License-Identifier: MIT
package de.faserf.updater.desktop

import de.faserf.updater.AppUpdateCheck
import de.faserf.updater.AssetSelector
import de.faserf.updater.ChannelSelector
import de.faserf.updater.ExpandedAssetsParser
import de.faserf.updater.ReleaseAsset
import de.faserf.updater.ReleaseInfo
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdateSource
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Shared Desktop GitHub Releases checker reusing `shared/updater-core` (`ChannelSelector`,
 * `VersionPrecedence`, `AssetSelector`, `ExpandedAssetsParser`).
 *
 * Guarantees fallback safety: never reports `UpToDate` when a newer release exists on the
 * selected channel without asset metadata from Atom/CHANGELOG fallbacks.
 */
class DesktopGitHubUpdateSource(
    private val http: OkHttpClient,
    private val defaultBranch: String = "main",
) {
    private data class CachedRepo(val etag: String?, val source: UpdateSource, val releases: List<ReleaseInfo>)
    private val cache = mutableMapOf<String, CachedRepo>()

    fun check(
        ownerRepo: String,
        installedVersion: String,
        channel: UpdateChannel,
        patterns: List<String> = listOf("*.exe", "*.msi", "*.deb", "*.zip"),
        os: String? = null,
        arch: String? = null,
        skipVersion: String? = null,
        requireAsset: Boolean = true,
    ): AppUpdateCheck {
        val nowMs = System.currentTimeMillis()
        val prev = cache[ownerRepo]
        val req = Request.Builder()
            .url("https://api.github.com/repos/$ownerRepo/releases?per_page=30")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .apply { if (!prev?.etag.isNullOrBlank()) header("If-None-Match", prev!!.etag!!) }
            .build()

        var entry: CachedRepo? = null
        var lastError = "network_error"
        runCatching {
            http.newCall(req).execute().use { resp ->
                when (resp.code) {
                    200 -> {
                        val releases = parseReleases(resp.body?.string().orEmpty())
                        entry = CachedRepo(resp.header("ETag"), UpdateSource.API, releases)
                        cache[ownerRepo] = entry!!
                    }
                    304 -> if (prev != null) {
                        entry = prev
                    }
                    else -> lastError = "http_${resp.code}"
                }
            }
        }.onFailure { lastError = it.message ?: "network_error" }

        val resolved = entry ?: run {
            if (prev != null && prev.releases.any { it.assets.isNotEmpty() }) {
                prev.copy(source = UpdateSource.CACHE)
            } else {
                tryFallback(ownerRepo, channel)?.also { cache[ownerRepo] = it }
            }
        } ?: return AppUpdateCheck.Failed(lastError, true, nowMs + 60_000L, null, nowMs)

        val sel = ChannelSelector.selectCandidate(
            releases = resolved.releases,
            channel = channel,
            installedVersion = installedVersion,
            requireAsset = requireAsset,
            skipVersion = skipVersion,
        )
        val target = sel.target ?: run {
            if (requireAsset && sel.skippedVersion == null) {
                val nonAsset = ChannelSelector.selectCandidate(
                    releases = resolved.releases,
                    channel = channel,
                    installedVersion = installedVersion,
                    requireAsset = false,
                    skipVersion = skipVersion,
                )
                if (nonAsset.target != null) {
                    val reason = if (resolved.source == UpdateSource.ATOM || resolved.source == UpdateSource.RAW) {
                        "fallback_missing_assets"
                    } else {
                        "no_matching_asset"
                    }
                    return AppUpdateCheck.Failed(reason, true, nowMs + 60_000L, nonAsset.target, nowMs)
                }
            }
            return AppUpdateCheck.UpToDate(installedVersion, resolved.source, resolved.source == UpdateSource.CACHE, nowMs, sel.skippedVersion)
        }

        var assetSel = AssetSelector.selectAsset(target, patterns = patterns, os = os, arch = arch)
        val asset = assetSel.asset
        if (asset != null && assetSel.sha256 == null && assetSel.checksumUrl != null) {
            val sha = fetchText(assetSel.checksumUrl!!)?.let { AssetSelector.parseSha256Sums(it, asset.name) }
            if (sha != null) assetSel = assetSel.copy(sha256 = sha)
        }
        if (requireAsset && asset == null) {
            return AppUpdateCheck.Failed("no_matching_asset", true, nowMs + 60_000L, target, nowMs)
        }
        return AppUpdateCheck.Available(
            installedVersion = installedVersion,
            target = target,
            between = sel.between,
            asset = assetSel.asset,
            sha256 = assetSel.sha256,
            source = resolved.source,
            stale = resolved.source == UpdateSource.CACHE,
            checkedAtMs = nowMs,
        )
    }

    fun fetchReleaseForTag(ownerRepo: String, version: String): ReleaseInfo? {
        val clean = version.trim().removePrefix("v").removePrefix("V")
        if (clean.isEmpty()) return null
        val cached = cache[ownerRepo]?.releases?.firstOrNull {
            it.tagName.trim().removePrefix("v").removePrefix("V").equals(clean, ignoreCase = true)
        }
        if (cached != null && cached.body.isNotBlank()) return cached
        for (tag in listOf("v$clean", clean)) {
            val raw = fetchText("https://api.github.com/repos/$ownerRepo/releases/tags/$tag") ?: continue
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: continue
            return parseSingleRelease(obj)
        }
        return cached
    }

    private fun tryFallback(ownerRepo: String, channel: UpdateChannel): CachedRepo? {
        val atomXml = fetchText("https://github.com/$ownerRepo/releases.atom")
        val atomReleases = atomXml?.let(ExpandedAssetsParser::parseAtomReleases).orEmpty()
        if (atomReleases.isNotEmpty()) {
            var fetched = 0
            val enriched = atomReleases.map { rel ->
                if (rel.draft || rel.assets.isNotEmpty() || fetched >= 5) return@map rel
                if (!ChannelSelector.allows(channel, ChannelSelector.classify(rel))) return@map rel
                fetched += 1
                val html = fetchText("https://github.com/$ownerRepo/releases/expanded_assets/${rel.tagName}") ?: return@map rel
                val assets = ExpandedAssetsParser.parseExpandedAssetsHtml(html, ownerRepo)
                if (assets.isNotEmpty()) rel.copy(assets = assets) else rel
            }
            return CachedRepo(null, UpdateSource.ATOM, enriched)
        }
        val md = fetchText("https://raw.githubusercontent.com/$ownerRepo/$defaultBranch/CHANGELOG.md")
        val rawReleases = md?.let { ExpandedAssetsParser.parseChangelogReleases(it, ownerRepo) }.orEmpty()
        return if (rawReleases.isNotEmpty()) CachedRepo(null, UpdateSource.RAW, rawReleases) else null
    }

    private fun fetchText(url: String): String? = runCatching {
        val req = Request.Builder().url(url).build()
        http.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null }
    }.getOrNull()

    private fun parseReleases(raw: String): List<ReleaseInfo> {
        val arr = JSONArray(raw)
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(parseSingleRelease(o))
            }
        }
    }

    private fun parseSingleRelease(o: JSONObject): ReleaseInfo {
        val aa = o.optJSONArray("assets") ?: JSONArray()
        val assets = buildList {
            for (j in 0 until aa.length()) {
                val a = aa.optJSONObject(j) ?: continue
                add(ReleaseAsset(a.optString("name"), a.optLong("size"), a.optString("digest").ifEmpty { null }, a.optString("browser_download_url")))
            }
        }
        return ReleaseInfo(
            tagName = o.optString("tag_name"),
            name = o.optString("name"),
            prerelease = o.optBoolean("prerelease"),
            draft = o.optBoolean("draft"),
            publishedAt = o.optString("published_at"),
            htmlUrl = o.optString("html_url"),
            body = o.optString("body"),
            assets = assets,
        )
    }
}
