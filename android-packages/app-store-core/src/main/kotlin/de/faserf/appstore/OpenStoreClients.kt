// SPDX-License-Identifier: MIT
package de.faserf.appstore

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Lightweight OkHttp clients for open repositories: F-Droid search API (`search.f-droid.org`)
 * enriched with package metadata (`f-droid.org/api/v1/packages/{pkg}`) and GitHub Releases
 * APK/EXE discovery. Zero hardcoded credentials; optional GitHub token is injected by caller.
 */
class FDroidApiClient(
    private val baseUrl: String = DEFAULT_PACKAGE_BASE_URL,
    private val http: OkHttpClient = defaultHttpClient(),
    private val searchBaseUrl: String = if (baseUrl.trimEnd('/') == DEFAULT_PACKAGE_BASE_URL) {
        DEFAULT_SEARCH_BASE_URL
    } else {
        baseUrl
    },
    private val enrichLimit: Int = 10,
) {
    private val normalizedBase: String = baseUrl.trimEnd('/')
    private val normalizedSearchBase: String = searchBaseUrl.trimEnd('/')

    /**
     * Queries F-Droid search API (`https://search.f-droid.org/api/search_apps?q=...`) and
     * enriches top results with version/APK metadata from `/api/v1/packages/{pkg}`.
     */
    suspend fun search(query: String, limit: Int = 20): Result<List<StoreAppListing>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val clean = query.trim()
                if (clean.isEmpty()) return@runCatching emptyList()
                val encoded = URLEncoder.encode(clean, StandardCharsets.UTF_8)
                val url = "$normalizedSearchBase/api/search_apps?q=$encoded"
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("User-Agent", USER_AGENT)
                    .build()
                val rawListings = http.newCall(req).execute().use { resp ->
                    check(resp.isSuccessful) { "F-Droid search HTTP ${resp.code}" }
                    val body = resp.body?.string().orEmpty()
                    parseSearchResponse(body, normalizedBase).take(limit.coerceAtLeast(1))
                }
                enrichTopListings(rawListings)
            }
        }

    private suspend fun enrichTopListings(listings: List<StoreAppListing>): List<StoreAppListing> {
        val maxEnrich = enrichLimit.coerceAtLeast(0)
        if (maxEnrich == 0 || listings.isEmpty()) return listings
        return listings.mapIndexed { idx, listing ->
            if (idx >= maxEnrich || listing.versionCode > 0L || !PlayMarketUriBuilder.isValidPackageId(listing.id)) {
                return@mapIndexed listing
            }
            val details = packageDetails(listing.id).getOrNull() ?: return@mapIndexed listing
            listing.copy(
                title = listing.title.ifBlank { details.title },
                summary = listing.summary.ifBlank { details.summary },
                iconUrl = listing.iconUrl ?: details.iconUrl,
                versionName = details.versionName.ifBlank { listing.versionName },
                versionCode = if (details.versionCode > 0L) details.versionCode else listing.versionCode,
                downloadUrl = details.downloadUrl ?: listing.downloadUrl,
                sha256 = details.sha256 ?: listing.sha256,
            )
        }
    }

    /**
     * Fetches version metadata for a specific F-Droid package.
     */
    suspend fun packageDetails(packageName: String): Result<StoreAppListing?> =
        withContext(Dispatchers.IO) {
            runCatching {
                val clean = packageName.trim()
                require(PlayMarketUriBuilder.isValidPackageId(clean)) { "Invalid package name: $clean" }
                val url = "$normalizedBase/api/v1/packages/$clean"
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("User-Agent", USER_AGENT)
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (resp.code == 404) return@runCatching null
                    check(resp.isSuccessful) { "F-Droid package HTTP ${resp.code}" }
                    val body = resp.body?.string().orEmpty()
                    parsePackageResponse(clean, body, normalizedBase)
                }
            }
        }

    companion object {
        internal const val USER_AGENT = "SmartHomeLauncher-AppStore/1.0"
        const val DEFAULT_PACKAGE_BASE_URL = "https://f-droid.org"
        const val DEFAULT_SEARCH_BASE_URL = "https://search.f-droid.org"

        internal fun parseSearchResponse(rawJson: String, baseUrl: String): List<StoreAppListing> {
            val root = JSONObject(rawJson)
            val apps = root.optJSONArray("apps") ?: root.optJSONArray("packages") ?: JSONArray()
            return buildList {
                for (i in 0 until apps.length()) {
                    val obj = apps.optJSONObject(i) ?: continue
                    val pkg = extractPackageId(obj)
                    if (pkg.isEmpty()) continue
                    val name = obj.optString("name").ifBlank { pkg }
                    val versionName = obj.optString("versionName").ifBlank {
                        obj.optString("suggestedVersionName")
                    }
                    val versionCode = obj.optLong("versionCode", obj.optLong("suggestedVersionCode", 0L))
                    val rawIcon = obj.optString("iconUrl").ifBlank { obj.optString("icon") }.trim()
                    val iconUrl = when {
                        rawIcon.startsWith("http://") || rawIcon.startsWith("https://") -> rawIcon
                        rawIcon.isNotEmpty() -> "$baseUrl/repo/icons/$rawIcon"
                        else -> null
                    }
                    val dlUrl = if (versionCode > 0L) "$baseUrl/repo/${pkg}_$versionCode.apk" else null
                    add(
                        StoreAppListing(
                            id = pkg,
                            title = name,
                            summary = obj.optString("summary"),
                            description = obj.optString("description"),
                            backend = StoreBackend.FDROID,
                            category = StoreCategory.UTILITIES,
                            iconUrl = iconUrl,
                            versionName = versionName,
                            versionCode = versionCode,
                            downloadUrl = dlUrl,
                            webUrl = obj.optString("url").ifBlank { "$baseUrl/packages/$pkg/" },
                        ),
                    )
                }
            }
        }

        private fun extractPackageId(obj: JSONObject): String {
            val direct = obj.optString("packageName").ifBlank { obj.optString("id") }.trim()
            if (direct.isNotEmpty()) return direct
            val pageUrl = obj.optString("url").trim().trimEnd('/')
            val marker = "/packages/"
            val idx = pageUrl.indexOf(marker)
            return if (idx >= 0) {
                pageUrl.substring(idx + marker.length).substringBefore('/').substringBefore('?').trim()
            } else {
                ""
            }
        }

        internal fun parsePackageResponse(packageName: String, rawJson: String, baseUrl: String): StoreAppListing {
            val obj = JSONObject(rawJson)
            val suggestedCode = obj.optLong("suggestedVersionCode", 0L)
            val pkgs = obj.optJSONArray("packages") ?: JSONArray()
            var bestCode = suggestedCode
            var bestName = ""
            var bestSha: String? = null
            for (i in 0 until pkgs.length()) {
                val p = pkgs.optJSONObject(i) ?: continue
                val code = p.optLong("versionCode", 0L)
                if (code >= bestCode) {
                    bestCode = code
                    bestName = p.optString("versionName").ifBlank { bestName }
                    bestSha = p.optString("hash").ifBlank { null }
                }
            }
            val dlUrl = if (bestCode > 0L) "$baseUrl/repo/${packageName}_$bestCode.apk" else null
            return StoreAppListing(
                id = packageName,
                title = obj.optString("name").ifBlank { packageName },
                summary = obj.optString("summary"),
                backend = StoreBackend.FDROID,
                category = StoreCategory.UTILITIES,
                versionName = bestName,
                versionCode = bestCode,
                downloadUrl = dlUrl,
                webUrl = "$baseUrl/packages/$packageName/",
                sha256 = bestSha,
            )
        }
    }
}

/**
 * Discovers latest APK/EXE assets directly from GitHub Releases REST API.
 */
class GitHubReleasesClient(
    private val apiBaseUrl: String = "https://api.github.com",
    private val githubToken: String? = null,
    private val http: OkHttpClient = defaultHttpClient(),
) {
    private val normalizedBase: String = apiBaseUrl.trimEnd('/')

    suspend fun latestRelease(
        ownerRepo: String,
        targetPlatform: StorePlatform = StorePlatform.ANDROID_TV,
        appId: String = ownerRepo,
    ): Result<StoreAppListing?> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanRepo = ownerRepo.trim().trim('/')
            require(REPO_REGEX.matches(cleanRepo)) { "Invalid GitHub repo slug: '$cleanRepo'" }
            val url = "$normalizedBase/repos/$cleanRepo/releases/latest"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", FDroidApiClient.USER_AGENT)
                .apply {
                    if (!githubToken.isNullOrBlank()) header("Authorization", "Bearer $githubToken")
                }
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.code == 404) return@runCatching null
                check(resp.isSuccessful) { "GitHub release HTTP ${resp.code}" }
                val body = resp.body?.string().orEmpty()
                parseReleaseJson(cleanRepo, appId, body, targetPlatform)
            }
        }
    }

    companion object {
        private val REPO_REGEX = Regex("""^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$""")

        internal fun parseReleaseJson(
            ownerRepo: String,
            appId: String,
            rawJson: String,
            targetPlatform: StorePlatform,
        ): StoreAppListing {
            val obj = JSONObject(rawJson)
            val tag = obj.optString("tag_name").removePrefix("v")
            val releaseName = obj.optString("name").ifBlank { ownerRepo.substringAfter('/') }
            val htmlUrl = obj.optString("html_url").ifBlank { "https://github.com/$ownerRepo/releases" }
            val assets = obj.optJSONArray("assets") ?: JSONArray()
            val selected = selectAsset(assets, targetPlatform)
            return StoreAppListing(
                id = appId,
                title = releaseName,
                developer = ownerRepo.substringBefore('/'),
                summary = obj.optString("body").lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(180),
                description = obj.optString("body"),
                backend = StoreBackend.GITHUB_RELEASES,
                platforms = setOf(targetPlatform),
                versionName = tag,
                downloadUrl = selected?.first,
                sizeBytes = selected?.second ?: 0L,
                webUrl = htmlUrl,
                githubRepo = ownerRepo,
            )
        }

        private fun selectAsset(assets: JSONArray, platform: StorePlatform): Pair<String, Long>? {
            val preferredExts = when (platform) {
                StorePlatform.WINDOWS_DESKTOP -> listOf(".msi", ".exe", ".zip")
                StorePlatform.ANDROID_TV, StorePlatform.ANDROID_PHONE -> listOf(".apk", ".apkm", ".xapk")
            }
            val candidates = buildList {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val name = a.optString("name").lowercase()
                    val url = a.optString("browser_download_url")
                    val size = a.optLong("size", 0L)
                    if (url.isBlank()) continue
                    val extIdx = preferredExts.indexOfFirst { name.endsWith(it) }
                    if (extIdx >= 0) add(Triple(extIdx, name, url to size))
                }
            }
            val scored = candidates.sortedWith(
                compareBy<Triple<Int, String, Pair<String, Long>>> { it.first }
                    .thenByDescending { it.second.contains("arm64") && platform != StorePlatform.WINDOWS_DESKTOP }
                    .thenByDescending { it.second.contains("universal") || it.second.contains("x64") },
            )
            return scored.firstOrNull()?.third
        }
    }
}

private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .build()
