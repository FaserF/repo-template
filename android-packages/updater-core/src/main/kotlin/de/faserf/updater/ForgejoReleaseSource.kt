// SPDX-License-Identifier: MIT
package de.faserf.updater

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.net.URI

data class ForgejoRepoRef(
    val baseUrl: String,
    val owner: String,
    val repo: String,
) {
    val apiReleasesUrl: String
        get() = "${baseUrl.trimEnd('/')}/api/v1/repos/$owner/$repo/releases?limit=20"
}

/**
 * Universal Forgejo / Gitea / Codeberg Releases API v1 client.
 * Handles standard SemVer tags as well as nightly/numeric tags (e.g. Eden Emulator).
 */
class ForgejoReleaseSource(
    private val client: OkHttpClient = UpdateRepository.defaultClient(),
    private val userAgent: String = "faserf-update/8.6.0",
) {
    suspend fun fetchReleases(repoUrlOrRef: String): Result<List<ReleaseInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val ref = parseRepoUrl(repoUrlOrRef)
                ?: throw IllegalArgumentException("Invalid Forgejo/Gitea repository URL: $repoUrlOrRef")
            val req = Request.Builder()
                .url(ref.apiReleasesUrl)
                .header("Accept", "application/json")
                .header("User-Agent", userAgent)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Forgejo API HTTP ${resp.code}")
                parseReleasesJson(resp.body?.string().orEmpty())
            }
        }
    }

    suspend fun checkLatest(
        repoUrlOrRef: String,
        installedVersion: String,
        channel: UpdateChannel = UpdateChannel.STABLE,
        isTv: Boolean = false,
        supportedAbis: List<String> = emptyList(),
    ): AppUpdateCheck {
        val nowMs = System.currentTimeMillis()
        val fetched = fetchReleases(repoUrlOrRef)
        val releases = fetched.getOrElse { err ->
            return AppUpdateCheck.Failed(
                reason = err.message ?: "forgejo_error",
                retryable = true,
                nextAllowedAtMs = nowMs + 300_000L,
                checkedAtMs = nowMs,
            )
        }
        val filtered = releases.filter { rel ->
            !rel.draft && when (channel) {
                UpdateChannel.STABLE -> !rel.prerelease
                UpdateChannel.BETA, UpdateChannel.DEV -> true
            }
        }.ifEmpty { releases.filter { !it.draft } }

        val target = filtered.firstOrNull { rel ->
            AssetSelector.selectAssetForDevice(rel, isTv = isTv, supportedAbis = supportedAbis).asset != null
        } ?: filtered.firstOrNull()
            ?: return AppUpdateCheck.UpToDate(installedVersion, UpdateSource.API, false, nowMs)

        val assetSel = AssetSelector.selectAssetForDevice(target, isTv = isTv, supportedAbis = supportedAbis)
        val isNewer = isReleaseNewer(target.tagName, target.name, installedVersion)
        return if (isNewer) {
            AppUpdateCheck.Available(
                installedVersion = installedVersion,
                target = target,
                between = listOf(target),
                asset = assetSel.asset,
                sha256 = assetSel.sha256,
                source = UpdateSource.API,
                stale = false,
                checkedAtMs = nowMs,
            )
        } else {
            AppUpdateCheck.UpToDate(installedVersion, UpdateSource.API, false, nowMs)
        }
    }

    companion object {
        fun parseRepoUrl(raw: String): ForgejoRepoRef? {
            val trimmed = raw.trim().removeSuffix("/").removeSuffix(".git")
            if (trimmed.isBlank()) return null
            val uri = runCatching {
                URI(if (trimmed.contains("://")) trimmed else "https://codeberg.org/$trimmed")
            }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "https" && scheme != "http") return null
            val host = uri.host ?: return null
            val parts = uri.path.orEmpty().trim('/').split('/').filter { it.isNotBlank() }
            if (parts.size < 2) return null
            val port = if (uri.port > 0) ":${uri.port}" else ""
            return ForgejoRepoRef(
                baseUrl = "$scheme://$host$port",
                owner = parts[0],
                repo = parts[1],
            )
        }

        fun parseReleasesJson(raw: String): List<ReleaseInfo> {
            val arr = JSONArray(raw)
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val aa = o.optJSONArray("assets") ?: JSONArray()
                    val assets = buildList {
                        for (j in 0 until aa.length()) {
                            val a = aa.optJSONObject(j) ?: continue
                            val name = a.optString("name")
                            val dl = a.optString("browser_download_url")
                            if (name.isNotBlank() && dl.isNotBlank()) {
                                add(
                                    ReleaseAsset(
                                        name = name,
                                        size = a.optLong("size", 0L),
                                        digest = a.optString("digest").ifBlank { null },
                                        browserDownloadUrl = dl,
                                    ),
                                )
                            }
                        }
                    }
                    add(
                        ReleaseInfo(
                            tagName = o.optString("tag_name"),
                            name = o.optString("name").ifBlank { o.optString("tag_name") },
                            prerelease = o.optBoolean("prerelease", false),
                            draft = o.optBoolean("draft", false),
                            publishedAt = o.optString("published_at"),
                            htmlUrl = o.optString("html_url"),
                            body = o.optString("body"),
                            assets = assets,
                        ),
                    )
                }
            }
        }

        /**
         * Compares SemVer tags cleanly and falls back to exact normalized string equality
         * for commit-hash / nightly identifiers (e.g. Eden "7855488").
         */
        fun isReleaseNewer(tagName: String, releaseName: String, installedVersion: String): Boolean {
            val inst = installedVersion.trim()
            if (inst.isBlank()) return true
            val candidate = tagName.trim().ifBlank { releaseName.trim() }
            if (candidate.isBlank()) return false
            val normCand = VersionPrecedence.normalize(candidate)
            val normInst = VersionPrecedence.normalize(inst)
            val looksSemver = normCand.contains('.') && normInst.contains('.')
            if (looksSemver) {
                return VersionPrecedence.isNewer(candidate, inst)
            }
            val bareCand = candidate.removePrefix("v").removePrefix("V")
            val bareInst = inst.removePrefix("v").removePrefix("V")
            if (bareCand.equals(bareInst, ignoreCase = true)) return false
            // If installed is a short git hash contained in tag/release name (e.g. 7855488 in v0.0.4-7855488)
            if (bareInst.length >= 6 && (bareCand.contains(bareInst, true) || releaseName.contains(bareInst, true))) {
                return false
            }
            return true
        }
    }
}
