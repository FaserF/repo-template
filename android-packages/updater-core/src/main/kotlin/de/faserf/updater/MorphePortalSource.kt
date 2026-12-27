// SPDX-License-Identifier: MIT
package de.faserf.updater

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class MorpheCatalogApp(
    val appName: String,
    val packageName: String,
    val source: String,
    val arch: String,
    val versionName: String,
    val versionCode: Long,
    val apkName: String,
    val sizeBytes: Long,
    val sha256: String,
    val updatedAt: String,
    val downloadUrl: String,
    val changelog: String = "",
    val appId: String = "",
    val buildSignature: String = "",
)

data class MorpheCatalogResult(
    val repo: String,
    val releaseTag: String,
    val updatedAt: String,
    val apps: List<MorpheCatalogApp>,
    val latestRuns: List<MorpheBuildRunStatus>,
)

/**
 * Client for the centralized AutoMorph Portal (`templates/morphe-portal`), Hub API
 * (`/api/v1/morphe/catalog.json`), and direct GitHub Releases (`owner/repo`) fallback.
 * Supports typed catalogs, CI run polling (`/api/runs`), rebuild dispatch
 * (`POST /api/v1/morphe/run` with `/api/run` fallback), and token-authenticated APK downloads.
 */
class MorphePortalSource(
    private val client: OkHttpClient = UpdateRepository.defaultClient(),
    private val userAgent: String = "faserf-update/12.4.0",
) {
    private fun Request.Builder.applyAuth(feedToken: String): Request.Builder {
        header("User-Agent", userAgent)
        header("Accept", "application/json")
        if (feedToken.isNotBlank()) {
            header("X-Feed-Token", feedToken.trim())
        }
        return this
    }

    suspend fun fetchCatalog(
        portalBaseUrl: String,
        feedToken: String = "",
    ): Result<MorpheCatalogResult> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = portalBaseUrl.trim().trimEnd('/')
            val ghRepo = extractGitHubRepoSlug(raw)
            if (ghRepo != null) {
                return@runCatching fetchFromGitHubRelease(ghRepo, feedToken).getOrThrow()
            }
            require(raw.startsWith("http://") || raw.startsWith("https://")) {
                "Invalid Morphe portal URL"
            }
            val candidates = buildCatalogCandidateUrls(raw)
            var lastErr: Throwable? = null
            for (url in candidates) {
                val res = fetchText(url, feedToken)
                if (res.isSuccess) {
                    val text = res.getOrThrow()
                    val parsed = runCatching { parseCatalogJson(text, raw) }
                    if (parsed.isSuccess && parsed.getOrThrow().apps.isNotEmpty()) {
                        return@runCatching parsed.getOrThrow()
                    }
                    lastErr = parsed.exceptionOrNull() ?: IllegalStateException("Empty Morphe catalog at $url")
                } else {
                    lastErr = res.exceptionOrNull()
                }
            }
            throw (lastErr ?: IllegalStateException("Unable to load Morphe catalog from $raw"))
        }
    }

    private fun fetchFromGitHubRelease(ownerRepo: String, token: String): Result<MorpheCatalogResult> = runCatching {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$ownerRepo/releases/latest")
            .header("User-Agent", userAgent)
            .header("Accept", "application/vnd.github+json")
            .apply { if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}") }
            .build()
        val body = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("GitHub Morphe release HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
        parseGitHubReleaseJson(body, ownerRepo)
    }

    suspend fun fetchBuildRuns(
        portalBaseUrl: String,
        feedToken: String = "",
    ): Result<List<MorpheBuildRunStatus>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = portalBaseUrl.trim().trimEnd('/')
            val body = fetchText("$base/api/runs", feedToken).getOrThrow()
            parseRunsJson(body)
        }
    }

    suspend fun triggerRebuild(
        portalBaseUrl: String,
        feedToken: String = "",
        targetApps: String = "",
        forceFullRebuild: Boolean = false,
        skipDeploy: Boolean = true,
        appId: String = "",
        useHubApi: Boolean? = null,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val base = portalBaseUrl.trim().trimEnd('/')
            require(base.startsWith("http://") || base.startsWith("https://")) {
                "Invalid Morphe portal URL"
            }
            val (hubUrl, legacyUrl) = resolveRebuildUrls(base)
            val candidates = when (useHubApi) {
                true -> listOf(hubUrl)
                false -> listOf(legacyUrl)
                null -> listOf(hubUrl, legacyUrl)
            }
            val payload = JSONObject()
                .put("app_id", appId.trim())
                .put("target_apps", targetApps.trim())
                .put("force_full_rebuild", forceFullRebuild)
                .put("skip_deploy", skipDeploy)
                .toString()
            val mediaType = "application/json; charset=utf-8".toMediaType()
            for ((idx, url) in candidates.withIndex()) {
                val req = Request.Builder()
                    .url(url)
                    .applyAuth(feedToken)
                    .post(payload.toRequestBody(mediaType))
                    .build()
                val succeeded = client.newCall(req).execute().use { resp ->
                    when {
                        resp.isSuccessful || resp.code == 202 -> true
                        resp.code == 404 && idx < candidates.lastIndex -> false
                        else -> error("Morphe rebuild trigger HTTP ${resp.code}")
                    }
                }
                if (succeeded) return@runCatching true
            }
            error("Morphe rebuild trigger HTTP 404")
        }
    }

    private fun fetchText(url: String, feedToken: String): Result<String> = runCatching {
        val req = Request.Builder().url(url).applyAuth(feedToken).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
    }

    companion object {
        private val APK_VER_RE = Regex("""-v(\d+\.\d[\w.+\-() ]*)$""")
        private val KNOWN_ARCHES = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86", "universal")
        private val GH_URL_RE = Regex("""^https?://github\.com/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)(?:/.*)?$""", RegexOption.IGNORE_CASE)
        private val GH_SLUG_RE = Regex("""^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$""")

        internal fun extractGitHubRepoSlug(raw: String): String? {
            val clean = raw.trim().trimEnd('/')
            GH_URL_RE.matchEntire(clean)?.let { return it.groupValues[1].removeSuffix(".git") }
            if (!clean.contains("://") && GH_SLUG_RE.matches(clean)) return clean
            return null
        }

        internal fun buildCatalogCandidateUrls(baseUrl: String): List<String> {
            val clean = baseUrl.trim().trimEnd('/')
            return when {
                clean.endsWith(".json", ignoreCase = true) -> listOf(clean)
                clean.endsWith("/api/v1/morphe", ignoreCase = true) -> listOf("$clean/catalog.json")
                else -> listOf(
                    "$clean/api/v1/catalog.json",
                    "$clean/api/v1/morphe/catalog.json",
                    "$clean/data/catalog.json",
                    "$clean/data/files.json",
                )
            }
        }

        internal fun resolveRebuildUrls(portalBaseUrl: String): Pair<String, String> {
            val clean = portalBaseUrl.trim().trimEnd('/')
            val marker = "/api/v1/morphe"
            val markerIdx = clean.indexOf(marker)
            val isMorpheSubPath = markerIdx >= 0 &&
                (markerIdx + marker.length == clean.length || clean[markerIdx + marker.length] == '/')
            return if (isMorpheSubPath) {
                val prefix = clean.substring(0, markerIdx).trimEnd('/')
                "$prefix$marker/run" to "$prefix/api/run"
            } else {
                "$clean$marker/run" to "$clean/api/run"
            }
        }

        private fun JSONObject.optNonBlank(key: String): String =
            if (isNull(key)) "" else optString(key).trim()

        private fun normalizeSha256(raw: String): String =
            raw.trim().removePrefix("sha256:").removePrefix("SHA256:").lowercase()

        fun parseGitHubReleaseJson(raw: String, ownerRepo: String): MorpheCatalogResult {
            val root = JSONObject(raw)
            val tag = root.optNonBlank("tag_name").ifBlank { "latest" }
            val publishedAt = root.optNonBlank("published_at")
            val assets = root.optJSONArray("assets") ?: JSONArray()
            val apps = buildList {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val name = a.optNonBlank("name")
                    if (!name.endsWith(".apk", ignoreCase = true)) continue
                    val parsed = parseApkFilename(name)
                    if (parsed.appName.isBlank()) continue
                    val pkg = BuiltInUpdateCatalog.KNOWN_MORPHE_APPS[parsed.appName.lowercase()]?.second.orEmpty()
                    val sha = normalizeSha256(a.optNonBlank("digest"))
                    val updated = a.optNonBlank("updated_at").ifBlank { publishedAt }
                    add(
                        MorpheCatalogApp(
                            appName = parsed.appName,
                            packageName = pkg,
                            source = parsed.source.ifBlank { "morphe" },
                            arch = parsed.arch,
                            versionName = parsed.version,
                            versionCode = 0L,
                            apkName = name,
                            sizeBytes = a.optLong("size", 0L),
                            sha256 = sha,
                            updatedAt = updated,
                            downloadUrl = a.optNonBlank("browser_download_url"),
                            buildSignature = sha.ifBlank { updated },
                        ),
                    )
                }
            }
            return MorpheCatalogResult(
                repo = ownerRepo,
                releaseTag = tag,
                updatedAt = publishedAt,
                apps = apps,
                latestRuns = emptyList(),
            )
        }

        private data class ParsedApkName(val appName: String, val arch: String, val source: String, val version: String)

        private fun parseApkFilename(apkName: String): ParsedApkName {
            val stem = if (apkName.endsWith(".apk", ignoreCase = true)) apkName.dropLast(4) else apkName
            val verMatch = APK_VER_RE.find(stem)
            val version = verMatch?.groupValues?.get(1)?.trim().orEmpty()
            val prefix = if (verMatch != null) stem.substring(0, verMatch.range.first) else stem
            val low = prefix.lowercase()
            for (arch in KNOWN_ARCHES) {
                val token = "-$arch-"
                val idx = low.indexOf(token)
                if (idx > 0) {
                    return ParsedApkName(
                        appName = prefix.substring(0, idx).trim('-'),
                        arch = arch,
                        source = prefix.substring(idx + token.length).trim('-'),
                        version = version,
                    )
                }
            }
            return ParsedApkName(prefix.trim('-'), "universal", "", version)
        }

        fun parseCatalogJson(raw: String, portalBaseUrl: String): MorpheCatalogResult {
            val base = portalBaseUrl.trimEnd('/')
            val root = JSONObject(raw)
            val arr = root.optJSONArray("apps") ?: root.optJSONArray("files") ?: JSONArray()
            val apps = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val appName = o.optNonBlank("name").ifBlank { o.optNonBlank("app_name") }
                    if (appName.isBlank()) continue
                    val appId = o.optNonBlank("app_id")
                    val legacyName = o.optNonBlank("app_name").lowercase()
                    val knownPkg = BuiltInUpdateCatalog.KNOWN_MORPHE_APPS[appName.lowercase()]?.second
                        ?: BuiltInUpdateCatalog.KNOWN_MORPHE_APPS[legacyName]?.second
                        .orEmpty()
                    val pkg = o.optNonBlank("package_name").ifBlank { knownPkg }
                    val rawDl = o.optNonBlank("download_url").ifBlank { o.optNonBlank("url") }
                    val absDl = when {
                        rawDl.startsWith("http://") || rawDl.startsWith("https://") -> rawDl
                        rawDl.startsWith("/") -> "$base$rawDl"
                        else -> ""
                    }
                    val ver = o.optNonBlank("version_name")
                        .ifBlank { o.optNonBlank("version") }
                        .ifBlank { o.optNonBlank("built_version") }
                    val sha = normalizeSha256(o.optNonBlank("sha256").ifBlank { o.optNonBlank("digest") })
                    val updatedAt = o.optNonBlank("updated_at")
                    val sig = o.optNonBlank("source_sig")
                        .ifBlank { o.optNonBlank("patch_version") }
                        .ifBlank { sha }
                        .ifBlank { updatedAt }
                    add(
                        MorpheCatalogApp(
                            appName = appName,
                            packageName = pkg,
                            source = o.optNonBlank("source"),
                            arch = o.optNonBlank("arch").ifBlank { "arm64-v8a" },
                            versionName = ver,
                            versionCode = o.optLong("version_code", 0L),
                            apkName = o.optNonBlank("apk"),
                            sizeBytes = o.optLong("size", 0L),
                            sha256 = sha,
                            updatedAt = updatedAt,
                            downloadUrl = absDl,
                            changelog = o.optNonBlank("changelog"),
                            appId = appId,
                            buildSignature = sig,
                        ),
                    )
                }
            }
            val runsArr = root.optJSONArray("latest_runs") ?: JSONArray()
            val runs = parseRunsArray(runsArr)
            return MorpheCatalogResult(
                repo = root.optString("repo"),
                releaseTag = root.optString("release_tag", "latest"),
                updatedAt = root.optString("updated_at"),
                apps = apps,
                latestRuns = runs,
            )
        }

        fun parseRunsJson(raw: String): List<MorpheBuildRunStatus> {
            val root = JSONObject(raw)
            return parseRunsArray(root.optJSONArray("runs") ?: JSONArray())
        }

        private fun parseRunsArray(arr: JSONArray): List<MorpheBuildRunStatus> = buildList {
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                add(
                    MorpheBuildRunStatus(
                        runId = r.optLong("id"),
                        runNumber = r.optInt("run_number"),
                        status = r.optString("status"),
                        conclusion = r.optString("conclusion").ifBlank { null },
                        createdAt = r.optString("created_at"),
                        updatedAt = r.optString("updated_at"),
                        htmlUrl = r.optString("html_url"),
                    ),
                )
            }
        }
    }
}
