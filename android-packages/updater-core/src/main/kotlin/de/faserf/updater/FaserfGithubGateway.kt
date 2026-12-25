// SPDX-License-Identifier: MIT
package de.faserf.updater

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Logger

data class InstalledVersionChangelog(
    val versionName: String,
    val releaseDate: String?,
    val markdown: String,
    val source: UpdateSource,
    val releaseUrl: String?,
)

data class GatewayTextResponse(
    val body: String,
    val source: UpdateSource,
    val fromCache: Boolean,
    val etag: String?,
    val httpCode: Int,
)

private data class HttpTextCacheEntry(
    val body: String,
    val etag: String,
    val fetchedAtSec: Long,
    val nextAllowedAtSec: Long,
)

/**
 * Unified ETag + TTL memory/disk cached GitHub client wrapping [UpdateRepository].
 * Provides zero-quota `304 Not Modified` reuse, rate-limit Atom/raw fallback, and
 * installed-version changelog extraction.
 */
class FaserfGithubGateway(
    val updateRepository: UpdateRepository,
    private val cacheFile: File? = null,
    private val client: OkHttpClient = UpdateRepository.defaultClient(),
    private val appName: String = "android-app",
    private val appVersion: String = "0.0.0",
    private val defaultTtlSeconds: Long = 3_600L,
    private val apiBaseUrl: String = FaserfGithubLinks.DEFAULT_API_BASE_URL,
    private val webBaseUrl: String = FaserfGithubLinks.DEFAULT_WEB_BASE_URL,
    private val rawBaseUrl: String = FaserfGithubLinks.DEFAULT_RAW_BASE_URL,
    private val clockSec: () -> Long = { System.currentTimeMillis() / 1000L },
) {
    private val diskLock = Any()
    private val memoryCache = ConcurrentHashMap<String, HttpTextCacheEntry>()
    private val urlMutexes = ConcurrentHashMap<String, Mutex>()
    private val releasesCache = ConcurrentHashMap<String, Pair<Long, List<ReleaseInfo>>>()
    private val releasesEtags = ConcurrentHashMap<String, String>()

    init {
        loadDiskCache()
    }

    private fun Request.Builder.applyHeaders(etag: String = ""): Request.Builder = apply {
        header("User-Agent", "faserf-github-gateway/1.0 ($appName/$appVersion)")
        header("X-GitHub-Api-Version", "2022-11-28")
        if (etag.isNotEmpty()) header("If-None-Match", etag)
    }

    suspend fun fetchLatestRelease(
        ownerRepo: String,
        force: Boolean = false,
    ): ReleaseInfo? = fetchReleases(ownerRepo, force = force, perPage = 10)
        .firstOrNull { !it.draft && !it.prerelease }
        ?: fetchReleases(ownerRepo, force = false, perPage = 10).firstOrNull { !it.draft }

    suspend fun fetchReleases(
        ownerRepo: String,
        force: Boolean = false,
        perPage: Int = 30,
    ): List<ReleaseInfo> = withContext(Dispatchers.IO) {
        val repo = FaserfGithubLinks.normalizeOwnerRepo(ownerRepo)
        val url = FaserfGithubLinks.releasesApiUrl(repo, perPage, apiBaseUrl)
        val now = clockSec()
        val existing = releasesCache[repo]
        if (!force && existing != null && (now - existing.first) in 0L until defaultTtlSeconds) {
            return@withContext existing.second
        }

        val resp = fetchRawText(
            url = url,
            ttlSeconds = if (force) 0L else defaultTtlSeconds,
            force = force,
            accept = "application/vnd.github+json",
        )
        if (resp != null && (resp.httpCode == 200 || resp.httpCode == 304)) {
            val parsed = runCatching { UpdateRepository.parseReleasesJson(resp.body) }.getOrNull()
            if (!parsed.isNullOrEmpty()) {
                releasesCache[repo] = now to parsed
                resp.etag?.let { releasesEtags[repo] = it }
                return@withContext parsed
            }
        }

        val atom = fetchRawText(FaserfGithubLinks.atomFeedUrl(repo, webBaseUrl), defaultTtlSeconds, force = force)
        val atomReleases = atom?.body?.let(UpdateRepository::parseAtomReleases).orEmpty()
        if (atomReleases.isNotEmpty()) {
            releasesCache[repo] = now to atomReleases
            return@withContext atomReleases
        }

        val rawMd = fetchRawText(FaserfGithubLinks.rawFileUrl(repo, "CHANGELOG.md", "main", rawBaseUrl), defaultTtlSeconds, force = force)
        val rawReleases = rawMd?.body?.let { UpdateRepository.parseChangelogReleases(it, repo) }.orEmpty()
        if (rawReleases.isNotEmpty()) {
            releasesCache[repo] = now to rawReleases
            return@withContext rawReleases
        }
        existing?.second.orEmpty()
    }

    /**
     * Resolves release notes + release date for the currently installed [versionName]
     * using fallback order: GitHub Releases API -> Atom feed -> raw `CHANGELOG.md` -> bundled markdown.
     */
    suspend fun fetchInstalledVersionChangelog(
        ownerRepo: String,
        versionName: String,
        bundledChangelogMarkdown: String? = null,
        defaultBranch: String = "main",
        force: Boolean = false,
    ): InstalledVersionChangelog = withContext(Dispatchers.IO) {
        val repo = FaserfGithubLinks.normalizeOwnerRepo(ownerRepo)
        val targetNorm = VersionPrecedence.normalize(versionName).ifEmpty { versionName.trim().removePrefix("v") }

        val apiResp = fetchRawText(
            url = FaserfGithubLinks.releasesApiUrl(repo, 30, apiBaseUrl),
            ttlSeconds = defaultTtlSeconds,
            force = force,
            accept = "application/vnd.github+json",
        )
        if (apiResp != null && (apiResp.httpCode == 200 || apiResp.httpCode == 304)) {
            val releases = runCatching { UpdateRepository.parseReleasesJson(apiResp.body) }.getOrDefault(emptyList())
            val matched = releases.firstOrNull { matchesVersion(it.tagName, targetNorm) }
            if (matched != null && matched.body.isNotBlank()) {
                return@withContext InstalledVersionChangelog(
                    versionName = versionName,
                    releaseDate = extractIsoDate(matched.publishedAt),
                    markdown = ChangelogParser.cleanMarkdown(matched.body),
                    source = UpdateSource.API,
                    releaseUrl = matched.htmlUrl.ifBlank { FaserfGithubLinks.releaseTagUrl(repo, matched.tagName, webBaseUrl) },
                )
            }
        }

        val atomResp = fetchRawText(FaserfGithubLinks.atomFeedUrl(repo, webBaseUrl), defaultTtlSeconds, force = force)
        val atomMatch = atomResp?.body
            ?.let(UpdateRepository::parseAtomReleases)
            ?.firstOrNull { matchesVersion(it.tagName, targetNorm) }

        val rawResp = fetchRawText(
            url = FaserfGithubLinks.rawFileUrl(repo, "CHANGELOG.md", defaultBranch, rawBaseUrl),
            ttlSeconds = defaultTtlSeconds,
            force = force,
        )
        val rawEntry = rawResp?.body
            ?.let { ChangelogParser.parseMarkdown(it) }
            ?.firstOrNull { matchesVersion(it.version, targetNorm) }
        if (rawEntry != null) {
            return@withContext InstalledVersionChangelog(
                versionName = versionName,
                releaseDate = rawEntry.date ?: atomMatch?.publishedAt?.let(::extractIsoDate),
                markdown = rawEntry.rawContent,
                source = if (atomMatch != null && apiResp?.httpCode != 200) UpdateSource.ATOM else UpdateSource.RAW,
                releaseUrl = atomMatch?.htmlUrl?.ifBlank { null } ?: FaserfGithubLinks.releaseTagUrl(repo, "v$targetNorm", webBaseUrl),
            )
        }

        if (atomMatch != null) {
            return@withContext InstalledVersionChangelog(
                versionName = versionName,
                releaseDate = extractIsoDate(atomMatch.publishedAt),
                markdown = atomMatch.name,
                source = UpdateSource.ATOM,
                releaseUrl = atomMatch.htmlUrl.ifBlank { FaserfGithubLinks.releaseTagUrl(repo, atomMatch.tagName, webBaseUrl) },
            )
        }

        val bundled = bundledChangelogMarkdown?.takeIf { it.isNotBlank() }
        val bundledEntry = bundled?.let { ChangelogParser.parseMarkdown(it) }
            ?.firstOrNull { matchesVersion(it.version, targetNorm) }
        InstalledVersionChangelog(
            versionName = versionName,
            releaseDate = bundledEntry?.date,
            markdown = bundledEntry?.rawContent ?: bundled?.let(ChangelogParser::cleanMarkdown).orEmpty(),
            source = UpdateSource.CACHE,
            releaseUrl = FaserfGithubLinks.releaseTagUrl(repo, "v$targetNorm", webBaseUrl),
        )
    }

    suspend fun fetchRawText(
        url: String,
        ttlSeconds: Long = defaultTtlSeconds,
        force: Boolean = false,
        accept: String? = null,
    ): GatewayTextResponse? = withContext(Dispatchers.IO) {
        val mutex = urlMutexes.getOrPut(url) { Mutex() }
        mutex.withLock {
            val now = clockSec()
            val cached = memoryCache[url]
            if (!force && cached != null && (now - cached.fetchedAtSec) in 0L until ttlSeconds) {
                return@withLock GatewayTextResponse(cached.body, UpdateSource.CACHE, true, cached.etag.ifEmpty { null }, 304)
            }
            if (!force && cached != null && cached.nextAllowedAtSec > now) {
                return@withLock GatewayTextResponse(cached.body, UpdateSource.CACHE, true, cached.etag.ifEmpty { null }, 429)
            }
            val req = Request.Builder()
                .url(url)
                .applyHeaders(cached?.etag.orEmpty())
                .apply { if (!accept.isNullOrBlank()) header("Accept", accept) }
                .build()
            val resp = runCatching { client.newCall(req).execute() }.getOrNull() ?: return@withLock cached?.let {
                GatewayTextResponse(it.body, UpdateSource.CACHE, true, it.etag.ifEmpty { null }, 0)
            }
            resp.use { r ->
                val newEtag = r.header("ETag") ?: cached?.etag.orEmpty()
                when (r.code) {
                    304 -> if (cached != null) {
                        val refreshed = cached.copy(fetchedAtSec = now, nextAllowedAtSec = 0L, etag = newEtag)
                        saveEntry(url, refreshed)
                        GatewayTextResponse(refreshed.body, UpdateSource.API, true, newEtag.ifEmpty { null }, 304)
                    } else null
                    in 200..299 -> {
                        val text = r.body?.string().orEmpty()
                        val entry = HttpTextCacheEntry(text, newEtag, now, 0L)
                        saveEntry(url, entry)
                        GatewayTextResponse(text, UpdateSource.API, false, newEtag.ifEmpty { null }, r.code)
                    }
                    403, 429 -> {
                        val retryAfter = r.header("Retry-After")?.toLongOrNull()?.coerceIn(60L, 86_400L) ?: 900L
                        if (cached != null) {
                            saveEntry(url, cached.copy(nextAllowedAtSec = now + retryAfter))
                            GatewayTextResponse(cached.body, UpdateSource.CACHE, true, cached.etag.ifEmpty { null }, r.code)
                        } else null
                    }
                    else -> cached?.let { GatewayTextResponse(it.body, UpdateSource.CACHE, true, it.etag.ifEmpty { null }, r.code) }
                }
            }
        }
    }

    suspend fun fetchRawJson(url: String, ttlSeconds: Long = defaultTtlSeconds, force: Boolean = false): JSONObject? {
        val text = fetchRawText(url, ttlSeconds, force, accept = "application/json")?.body ?: return null
        return runCatching { JSONObject(text) }.getOrNull()
    }

    private fun matchesVersion(candidate: String, targetNorm: String): Boolean {
        val norm = VersionPrecedence.normalize(candidate).ifEmpty { candidate.trim().removePrefix("v") }
        return norm.equals(targetNorm, ignoreCase = true)
    }

    private fun extractIsoDate(value: String): String? =
        value.take(10).takeIf { it.matches(ISO_DATE_RE) }

    private fun saveEntry(url: String, entry: HttpTextCacheEntry) {
        memoryCache[url] = entry
        persistDiskCache()
    }

    private fun loadDiskCache() = synchronized(diskLock) {
        val file = cacheFile ?: return@synchronized
        if (!file.isFile) return@synchronized
        try {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val entries = root.optJSONObject("entries") ?: return@synchronized
            for (url in entries.keys()) {
                val obj = entries.optJSONObject(url) ?: continue
                memoryCache[url] = HttpTextCacheEntry(
                    body = obj.optString("body"),
                    etag = obj.optString("etag"),
                    fetchedAtSec = obj.optLong("fetched_at"),
                    nextAllowedAtSec = obj.optLong("next_allowed_at"),
                )
            }
        } catch (err: Exception) {
            logger.warning("Failed to load GitHub gateway disk cache: ${err.message}")
        }
    }

    private fun persistDiskCache() = synchronized(diskLock) {
        val file = cacheFile ?: return@synchronized
        try {
            val entries = JSONObject()
            memoryCache.forEach { (url, e) ->
                entries.put(
                    url,
                    JSONObject()
                        .put("body", e.body)
                        .put("etag", e.etag)
                        .put("fetched_at", e.fetchedAtSec)
                        .put("next_allowed_at", e.nextAllowedAtSec),
                )
            }
            val root = JSONObject().put("schema_version", 1).put("entries", entries)
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            tmp.renameTo(file)
        } catch (err: Exception) {
            logger.warning("Failed to persist GitHub gateway disk cache: ${err.message}")
        }
    }

    companion object {
        private val logger = Logger.getLogger("FaserfGithubGateway")
        private val ISO_DATE_RE = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
