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
)

data class MorpheCatalogResult(
    val repo: String,
    val releaseTag: String,
    val updatedAt: String,
    val apps: List<MorpheCatalogApp>,
    val latestRuns: List<MorpheBuildRunStatus>,
)

/**
 * Client for the centralized AutoMorph Portal (`templates/morphe-portal`).
 * Supports typed `/api/v1/catalog.json`, CI run polling (`/api/runs`),
 * rebuild dispatch (`POST /api/run`), and token-authenticated APK downloads.
 */
class MorphePortalSource(
    private val client: OkHttpClient = UpdateRepository.defaultClient(),
    private val userAgent: String = "faserf-update/8.6.0",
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
            val base = portalBaseUrl.trim().trimEnd('/')
            require(base.startsWith("http://") || base.startsWith("https://")) {
                "Invalid Morphe portal URL"
            }
            val primary = fetchText("$base/api/v1/catalog.json", feedToken)
            val body = primary.getOrElse {
                val staticCat = fetchText("$base/data/catalog.json", feedToken)
                staticCat.getOrElse {
                    fetchText("$base/data/files.json", feedToken).getOrThrow()
                }
            }
            parseCatalogJson(body, base)
        }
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
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val base = portalBaseUrl.trim().trimEnd('/')
            val payload = JSONObject()
                .put("target_apps", targetApps.trim())
                .put("force_full_rebuild", forceFullRebuild)
                .put("skip_deploy", skipDeploy)
                .toString()
            val req = Request.Builder()
                .url("$base/api/run")
                .applyAuth(feedToken)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 202) {
                    error("Morphe rebuild trigger HTTP ${resp.code}")
                }
                true
            }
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
        fun parseCatalogJson(raw: String, portalBaseUrl: String): MorpheCatalogResult {
            val base = portalBaseUrl.trimEnd('/')
            val root = JSONObject(raw)
            val arr = root.optJSONArray("apps") ?: root.optJSONArray("files") ?: JSONArray()
            val apps = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val appName = o.optString("app_name")
                    if (appName.isBlank()) continue
                    val knownPkg = BuiltInUpdateCatalog.KNOWN_MORPHE_APPS[appName.lowercase()]?.second.orEmpty()
                    val pkg = o.optString("package_name").ifBlank { knownPkg }
                    val rawDl = o.optString("download_url")
                    val absDl = when {
                        rawDl.startsWith("http://") || rawDl.startsWith("https://") -> rawDl
                        rawDl.startsWith("/") -> "$base$rawDl"
                        else -> ""
                    }
                    val ver = o.optString("version_name").ifBlank { o.optString("version") }
                    add(
                        MorpheCatalogApp(
                            appName = appName,
                            packageName = pkg,
                            source = o.optString("source"),
                            arch = o.optString("arch", "arm64-v8a"),
                            versionName = ver,
                            versionCode = o.optLong("version_code", 0L),
                            apkName = o.optString("apk"),
                            sizeBytes = o.optLong("size", 0L),
                            sha256 = o.optString("sha256"),
                            updatedAt = o.optString("updated_at"),
                            downloadUrl = absDl,
                            changelog = o.optString("changelog"),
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
