package de.faserf.updater

import de.faserf.network.FaserfHttpPool

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.min

/** Single-flight GitHub Releases repository implementing ETag, backoff, and fallbacks. */
class UpdateRepository(
    private val cache: UpdateCacheStore,
    private val client: OkHttpClient = defaultClient(),
    private val appName: String = "android-app",
    private val appVersion: String = "0.0.0",
    private val ttlSeconds: Long = 86_400L,
    private val manualCooldownSeconds: Long = 900L,
    private val defaultBranch: String = "main",
    private val clockSec: () -> Long = { System.currentTimeMillis() / 1000L },
    private val reuseWindowMs: Long = 15_000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val mutexes = ConcurrentHashMap<String, Mutex>()
    private val recentResults = ConcurrentHashMap<String, Pair<Long, AppUpdateCheck>>()

    private fun headers(etag: String = ""): Request.Builder.() -> Unit = {
        header("Accept", "application/vnd.github+json")
        header("X-GitHub-Api-Version", "2022-11-28")
        header("User-Agent", "faserf-update/8.4.0 ($appName/$appVersion)")
        if (etag.isNotEmpty()) header("If-None-Match", etag)
    }

    suspend fun check(
        ownerRepo: String,
        installedVersion: String,
        channel: UpdateChannel = UpdateChannel.STABLE,
        force: Boolean = false,
        abi: String? = null,
        flavor: String? = null,
        requireAsset: Boolean = true,
        skipVersion: String? = null,
        isTv: Boolean? = null,
        bypassCooldown: Boolean = false,
    ): AppUpdateCheck = withContext(Dispatchers.IO) {
        val key = "$ownerRepo:${channel.wire}"
        val mutex = mutexes.getOrPut(key) { Mutex() }
        mutex.withLock {
            val nowMs = clockMs()
            if (!force && reuseWindowMs > 0L) {
                val cached = recentResults[key]
                if (cached != null && (nowMs - cached.first) in 0L until reuseWindowMs) {
                    return@withLock cached.second
                }
            }
            val now = clockSec()
            var entry = cache.get(ownerRepo)
            val age = if (entry.fetchedAtSec > 0L) now - entry.fetchedAtSec else Long.MAX_VALUE
            val cooldown = when {
                force && bypassCooldown -> 0L
                force -> manualCooldownSeconds
                else -> ttlSeconds
            }
            val blocked = entry.nextAllowedAtSec > now ||
                (entry.releases.isNotEmpty() && age < cooldown)

            if (blocked) {
                return@withLock toResult(entry, installedVersion, channel, abi, flavor, requireAsset, skipVersion, isTv, age >= ttlSeconds, now)
            }

            val req = Request.Builder()
                .url("https://api.github.com/repos/$ownerRepo/releases?per_page=30")
                .apply(headers(entry.etag))
                .build()

            val resp = runCatching { client.newCall(req).execute() }.getOrNull()
            var status = 0
            var body = ""
            var newEtag = entry.etag
            var retryAfter: Long? = null
            var reset: Long? = null
            var rem: String? = null
            resp?.use { r ->
                status = r.code
                newEtag = r.header("ETag") ?: entry.etag
                when (status) {
                    200 -> body = r.body?.string().orEmpty()
                    304 -> Unit
                    else -> {
                        retryAfter = r.header("Retry-After")?.toLongOrNull()
                        reset = r.header("X-RateLimit-Reset")?.toLongOrNull()
                        rem = r.header("X-RateLimit-Remaining")
                    }
                }
            }
            if (status == 304 && entry.releases.isNotEmpty()) {
                entry = entry.copy(fetchedAtSec = now, nextAllowedAtSec = 0L, backoffStep = 0, source = UpdateSource.API, lastError = null)
                cache.set(ownerRepo, entry)
                return@withLock toResult(entry, installedVersion, channel, abi, flavor, requireAsset, skipVersion, isTv, false, now)
                    .also { recentResults[key] = nowMs to it }
            }
            if (status == 200) {
                val releases = runCatching { parseReleasesJson(body) }.getOrNull()
                if (releases != null) {
                    entry = RepoCacheEntry(newEtag, now, 0L, 0, UpdateSource.API, null, releases)
                    cache.set(ownerRepo, entry)
                    return@withLock toResult(entry, installedVersion, channel, abi, flavor, requireAsset, skipVersion, isTv, false, now)
                        .also { recentResults[key] = nowMs to it }
                }
            }

            val isRateLimited = status == 429 || (status == 403 && (rem == null || rem == "0"))
            val (nextAllowed, step, reason) = if (isRateLimited) {
                val wait = when {
                    retryAfter != null -> retryAfter.coerceIn(60L, 86_400L)
                    reset != null -> (reset - now).coerceIn(60L, 86_400L)
                    else -> 3600L
                }
                Triple(now + wait, entry.backoffStep, "rate_limited_$status")
            } else {
                val nextStep = entry.backoffStep + 1
                val wait = min(300L shl (nextStep - 1).coerceAtMost(8), 21_600L)
                Triple(now + wait, nextStep, if (status > 0) "http_$status" else "network_error")
            }

            val fb = tryFallbacks(ownerRepo)
            if (fb != null) {
                entry = entry.copy(
                    fetchedAtSec = now,
                    nextAllowedAtSec = nextAllowed,
                    backoffStep = step,
                    source = fb.second,
                    lastError = reason,
                    releases = fb.first,
                )
                cache.set(ownerRepo, entry)
                return@withLock toResult(entry, installedVersion, channel, abi, flavor, requireAsset, skipVersion, isTv, false, now)
            }

            entry = entry.copy(nextAllowedAtSec = nextAllowed, backoffStep = step, lastError = reason)
            cache.set(ownerRepo, entry)
            if (entry.releases.isNotEmpty()) {
                return@withLock toResult(entry.copy(source = UpdateSource.CACHE), installedVersion, channel, abi, flavor, requireAsset, skipVersion, isTv, true, now)
            }
            AppUpdateCheck.Failed(reason, true, nextAllowed * 1000L, null, now * 1000L)
        }
    }

    /**
     * Fetches release metadata (`publishedAt`, `body`, `htmlUrl`) for an installed [versionName].
     * Checks local cache first for zero-latency hits right after an OTA update, then falls back
     * to GitHub's `/releases/tags/v<version>` endpoint. Returns `null` on network failure.
     */
    suspend fun fetchReleaseForVersion(ownerRepo: String, versionName: String): ReleaseInfo? =
        withContext(Dispatchers.IO) {
            val normalized = versionName.trim().removePrefix("v").removePrefix("V")
            if (normalized.isEmpty()) return@withContext null
            val cached = cache.get(ownerRepo).releases.firstOrNull { rel ->
                rel.tagName.trim().removePrefix("v").removePrefix("V").equals(normalized, ignoreCase = true)
            }
            if (cached != null && (cached.body.isNotBlank() || cached.publishedAt.isNotBlank())) {
                return@withContext cached
            }
            val tagsToTry = listOf("v$normalized", normalized)
            for (tag in tagsToTry) {
                val url = "https://api.github.com/repos/$ownerRepo/releases/tags/$tag"
                val raw = fetchText(url) ?: continue
                val parsed = runCatching { parseSingleReleaseJson(JSONObject(raw)) }.getOrNull()
                if (parsed != null) return@withContext parsed
            }
            cached
        }

    private fun tryFallbacks(ownerRepo: String): Pair<List<ReleaseInfo>, UpdateSource>? {
        val atomXml = fetchText("https://github.com/$ownerRepo/releases.atom")
        val atomReleases = atomXml?.let(::parseAtomReleases).orEmpty()
        if (atomReleases.isNotEmpty()) {
            val enriched = enrichAtomAssets(ownerRepo, atomReleases, maxReleases = 3)
            return enriched to UpdateSource.ATOM
        }
        val rawMd = fetchText("https://raw.githubusercontent.com/$ownerRepo/$defaultBranch/CHANGELOG.md")
        val rawReleases = rawMd?.let { parseChangelogReleases(it, ownerRepo) }.orEmpty()
        if (rawReleases.isNotEmpty()) return rawReleases to UpdateSource.RAW
        return null
    }

    private fun enrichAtomAssets(ownerRepo: String, releases: List<ReleaseInfo>, maxReleases: Int): List<ReleaseInfo> {
        var fetched = 0
        return releases.map { rel ->
            if (rel.draft || rel.assets.isNotEmpty() || fetched >= maxReleases) return@map rel
            fetched += 1
            val html = fetchText("https://github.com/$ownerRepo/releases/expanded_assets/${rel.tagName}") ?: return@map rel
            val assets = parseExpandedAssetsHtml(html, ownerRepo)
            if (assets.isNotEmpty()) rel.copy(assets = assets) else rel
        }
    }

    private fun fetchText(url: String): String? = runCatching {
        val req = Request.Builder().url(url).apply(headers()).build()
        client.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null }
    }.getOrNull()

    private fun toResult(
        entry: RepoCacheEntry,
        installed: String,
        channel: UpdateChannel,
        abi: String?,
        flavor: String?,
        requireAsset: Boolean,
        skipVersion: String?,
        isTv: Boolean?,
        stale: Boolean,
        now: Long,
    ): AppUpdateCheck {
        val sel = ChannelSelector.selectCandidate(entry.releases, channel, installed, null, requireAsset, skipVersion)
        val target = sel.target ?: return AppUpdateCheck.UpToDate(installed, entry.source, stale, entry.fetchedAtSec * 1000L, sel.skippedVersion)
        var assetSel = if (isTv != null) {
            AssetSelector.selectAssetForDevice(
                target,
                isTv = isTv,
                supportedAbis = abi?.let(::listOf).orEmpty(),
                flavor = flavor,
            )
        } else {
            AssetSelector.selectAsset(target, patterns = listOf("*.apk"), abi = abi, flavor = flavor)
        }
        val selectedAsset = assetSel.asset
        if (selectedAsset != null && assetSel.sha256 == null && assetSel.checksumUrl != null) {
            val sha = fetchText(assetSel.checksumUrl)?.let { AssetSelector.parseSha256Sums(it, selectedAsset.name) }
            if (sha != null) assetSel = assetSel.copy(sha256 = sha)
        }
        if (requireAsset && assetSel.asset == null) {
            return AppUpdateCheck.Failed("no_matching_asset", true, entry.nextAllowedAtSec * 1000L, target, now * 1000L)
        }
        return AppUpdateCheck.Available(installed, target, sel.between, assetSel.asset, assetSel.sha256, entry.source, stale, entry.fetchedAtSec * 1000L)
    }

    companion object {
        fun defaultClient(): OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 10_000L, readTimeoutMs = 10_000L)

        internal fun parseSingleReleaseJson(o: JSONObject): ReleaseInfo {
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

        internal fun parseReleasesJson(raw: String): List<ReleaseInfo> {
            val arr = JSONArray(raw)
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(parseSingleReleaseJson(o))
                }
            }
        }

        private val ATOM_ENTRY = Regex("""<entry>([\s\S]*?)</entry>""")
        private val TAG_LINK = Regex("""/releases/tag/([^"/?#]+)""")
        private val PRE_RE = Regex("""-(alpha|a|beta|b|rc|dev)([-.]?\d+)?""", RegexOption.IGNORE_CASE)

        internal fun parseAtomReleases(xml: String): List<ReleaseInfo> = ATOM_ENTRY.findAll(xml).mapNotNull { m ->
            val block = m.groupValues[1]
            val href = Regex("""<link[^>]*href="([^"]+)"""").find(block)?.groupValues?.get(1).orEmpty()
            val tag = TAG_LINK.find(href)?.groupValues?.get(1) ?: return@mapNotNull null
            val title = Regex("""<title>([^<]*)</title>""").find(block)?.groupValues?.get(1) ?: tag
            val updated = Regex("""<updated>([^<]*)</updated>""").find(block)?.groupValues?.get(1).orEmpty()
            ReleaseInfo(tag, title, PRE_RE.containsMatchIn(tag), false, updated, href, "", emptyList())
        }.toList()

        internal fun parseExpandedAssetsHtml(html: String, ownerRepo: String): List<ReleaseAsset> {
            val escaped = Regex.escape(ownerRepo)
            val re = Regex("""href="(/$escaped/releases/download/[^"/]+/([^"?#]+))"""")
            val seen = LinkedHashSet<String>()
            return re.findAll(html).mapNotNull { m ->
                val relPath = m.groupValues[1]
                val name = m.groupValues[2]
                if (!seen.add(relPath) || name.isBlank()) return@mapNotNull null
                ReleaseAsset(name = name, size = 0L, digest = null, browserDownloadUrl = "https://github.com$relPath")
            }.toList()
        }

        private val MD_HEADING = Regex("""^##\s+\[?v?([0-9][0-9A-Za-z._-]*)\]?(?:\s*[-–—]\s*(\d{4}-\d{2}-\d{2}))?.*$""", RegexOption.MULTILINE)

        internal fun parseChangelogReleases(md: String, ownerRepo: String): List<ReleaseInfo> {
            val matches = MD_HEADING.findAll(md).toList()
            return matches.mapIndexedNotNull { idx, match ->
                val ver = VersionPrecedence.normalize(match.groupValues[1])
                if (ver.isEmpty()) return@mapIndexedNotNull null
                val date = match.groupValues[2]
                val end = if (idx + 1 < matches.size) matches[idx + 1].range.first else md.length
                val body = md.substring(match.range.last + 1, end).trim()
                val tag = "v$ver"
                ReleaseInfo(tag, tag, PRE_RE.containsMatchIn(ver), false, if (date.isNotEmpty()) "${date}T00:00:00Z" else "", "https://github.com/$ownerRepo/releases/tag/$tag", body, emptyList())
            }
        }
    }
}
