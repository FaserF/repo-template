// SPDX-License-Identifier: MIT
package de.faserf.updater

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

data class StoreLookupResult(
    val source: CustomSourceType,
    val latestVersion: String,
    val versionCode: Long = 0L,
    val downloadUrl: String = "",
    val isSplitBundle: Boolean = false,
    val sha256: String = "",
    val manualFallbackUrl: String = "",
    val challengeRequired: Boolean = false,
    val changelog: String = "",
    val error: String = "",
)

/**
 * Hybrid on-device store resolver (APKMirror Atom/RSS, Uptodown, APKPure, F-Droid)
 * with optional authenticated Hub cache fallback.
 *
 * Strictly uses sanctioned public endpoints and never attempts CAPTCHA or anti-bot bypasses;
 * when blocked (403/429/challenge), surfaces [manualFallbackUrl] with [challengeRequired] = true.
 */
class HybridStoreSource(
    private val client: OkHttpClient = UpdateRepository.defaultClient(),
    private val userAgent: String = "faserf-update/8.6.0",
    private val auroraDetailsResolver: (suspend (packageName: String) -> StoreLookupResult?)? = null,
) {
    suspend fun lookup(
        packageName: String,
        slugOrUrl: String,
        sourceHint: CustomSourceType = CustomSourceType.APKMIRROR,
        arch: String = "arm64-v8a",
        hubResolverUrl: String = "",
        hubAuthToken: String = "",
    ): StoreLookupResult = withContext(Dispatchers.IO) {
        val direct = when (sourceHint) {
            CustomSourceType.FDROID -> lookupFdroid(packageName)
            CustomSourceType.APKMIRROR -> lookupApkMirrorFeed(slugOrUrl, packageName)
            CustomSourceType.APKPURE -> lookupApkPure(packageName, slugOrUrl)
            CustomSourceType.UPTODOWN -> lookupUptodown(slugOrUrl, packageName)
            CustomSourceType.PLAY -> lookupViaAurora(packageName)
            else -> StoreLookupResult(sourceHint, "", error = "unsupported_store_type")
        }
        if (direct.latestVersion.isNotBlank() && !direct.challengeRequired && direct.downloadUrl.isNotBlank()) {
            return@withContext direct
        }
        val best = direct
        if (sourceHint != CustomSourceType.FDROID && packageName.isNotBlank()) {
            val fdroid = lookupFdroid(packageName)
            if (fdroid.latestVersion.isNotBlank() && !fdroid.challengeRequired) {
                return@withContext fdroid.copy(
                    manualFallbackUrl = fdroid.manualFallbackUrl.ifBlank { best.manualFallbackUrl },
                )
            }
        }
        if (sourceHint != CustomSourceType.PLAY && auroraDetailsResolver != null && packageName.isNotBlank()) {
            val viaAurora = lookupViaAurora(packageName)
            if (viaAurora.latestVersion.isNotBlank()) {
                return@withContext viaAurora.copy(
                    manualFallbackUrl = viaAurora.manualFallbackUrl.ifBlank { best.manualFallbackUrl },
                )
            }
        }
        if (hubResolverUrl.isNotBlank()) {
            val viaHub = lookupViaHub(hubResolverUrl, hubAuthToken, packageName, slugOrUrl, sourceHint, arch)
            if (viaHub != null && (viaHub.latestVersion.isNotBlank() || viaHub.challengeRequired)) {
                return@withContext viaHub.copy(
                    manualFallbackUrl = viaHub.manualFallbackUrl.ifBlank { best.manualFallbackUrl },
                )
            }
        }
        best
    }

    private suspend fun lookupViaAurora(packageName: String): StoreLookupResult {
        val pkg = packageName.trim()
        val playUrl = if (pkg.isNotBlank()) "https://play.google.com/store/apps/details?id=$pkg" else ""
        val resolver = auroraDetailsResolver
        if (pkg.isBlank() || resolver == null) {
            return StoreLookupResult(CustomSourceType.PLAY, "", manualFallbackUrl = playUrl, error = "aurora_unavailable")
        }
        return runCatching { resolver.invoke(pkg) }
            .getOrNull()
            ?.let { result -> result.copy(manualFallbackUrl = result.manualFallbackUrl.ifBlank { playUrl }) }
            ?: StoreLookupResult(CustomSourceType.PLAY, "", manualFallbackUrl = playUrl, error = "aurora_not_found")
    }

    /** Direct public F-Droid package lookup suitable for background installed-app update scanning. */
    suspend fun lookupFdroidPackage(packageName: String): StoreLookupResult = withContext(Dispatchers.IO) {
        lookupFdroid(packageName)
    }

    private fun lookupFdroid(packageName: String): StoreLookupResult {
        val pkg = packageName.trim()
        if (pkg.isBlank()) return StoreLookupResult(CustomSourceType.FDROID, "", error = "missing_package")
        val manualUrl = "https://f-droid.org/packages/$pkg/"
        val req = Request.Builder()
            .url("https://f-droid.org/api/v1/packages/$pkg")
            .header("Accept", "application/json")
            .header("User-Agent", userAgent)
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@use StoreLookupResult(
                        CustomSourceType.FDROID,
                        "",
                        manualFallbackUrl = manualUrl,
                        challengeRequired = resp.code == 403 || resp.code == 429,
                        error = "http_${resp.code}",
                    )
                }
                val obj = JSONObject(resp.body?.string().orEmpty())
                val suggested = obj.optLong("suggestedVersionCode", 0L)
                val pkgs = obj.optJSONArray("packages")
                var verName = ""
                var verCode = suggested
                if (pkgs != null && pkgs.length() > 0) {
                    var best = pkgs.optJSONObject(0)
                    for (i in 0 until pkgs.length()) {
                        val p = pkgs.optJSONObject(i) ?: continue
                        if (p.optLong("versionCode") == suggested) {
                            best = p
                            break
                        }
                    }
                    verName = best?.optString("versionName").orEmpty()
                    verCode = best?.optLong("versionCode", suggested) ?: suggested
                }
                val dl = if (verCode > 0L) "https://f-droid.org/repo/${pkg}_$verCode.apk" else ""
                StoreLookupResult(
                    source = CustomSourceType.FDROID,
                    latestVersion = verName,
                    versionCode = verCode,
                    downloadUrl = dl,
                    manualFallbackUrl = manualUrl,
                )
            }
        }.getOrElse { err ->
            StoreLookupResult(CustomSourceType.FDROID, "", manualFallbackUrl = manualUrl, error = err.message.orEmpty())
        }
    }

    private fun lookupApkMirrorFeed(slugOrUrl: String, packageName: String): StoreLookupResult {
        val cleanSlug = normalizeApkMirrorSlug(slugOrUrl)
        val fallbackUrl = when {
            slugOrUrl.startsWith("http") -> slugOrUrl
            cleanSlug.isNotBlank() -> "https://www.apkmirror.com/apk/$cleanSlug/"
            packageName.isNotBlank() -> "https://www.apkmirror.com/?post_type=app_release&searchtype=apk&s=$packageName"
            else -> "https://www.apkmirror.com/"
        }
        if (cleanSlug.isBlank()) {
            return StoreLookupResult(
                source = CustomSourceType.APKMIRROR,
                latestVersion = "",
                manualFallbackUrl = fallbackUrl,
                challengeRequired = false,
                error = "no_apkmirror_slug",
            )
        }
        val feedUrl = "https://www.apkmirror.com/apk/$cleanSlug/feed/"
        val req = Request.Builder()
            .url(feedUrl)
            .header("Accept", "application/rss+xml, application/xml, text/xml")
            .header("User-Agent", userAgent)
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.code == 403 || resp.code == 429) {
                    return@use StoreLookupResult(
                        source = CustomSourceType.APKMIRROR,
                        latestVersion = "",
                        manualFallbackUrl = fallbackUrl,
                        challengeRequired = true,
                        error = "challenge_http_${resp.code}",
                    )
                }
                if (!resp.isSuccessful) {
                    return@use StoreLookupResult(
                        source = CustomSourceType.APKMIRROR,
                        latestVersion = "",
                        manualFallbackUrl = fallbackUrl,
                        error = "http_${resp.code}",
                    )
                }
                val xml = resp.body?.string().orEmpty()
                parseApkMirrorRss(xml, fallbackUrl)
            }
        }.getOrElse { err ->
            StoreLookupResult(CustomSourceType.APKMIRROR, "", manualFallbackUrl = fallbackUrl, error = err.message.orEmpty())
        }
    }

    private fun lookupApkPure(packageName: String, slugOrUrl: String): StoreLookupResult {
        val pkg = packageName.trim().ifBlank { slugOrUrl.trim().substringAfterLast('/') }
        val manualUrl = if (slugOrUrl.startsWith("http")) slugOrUrl else "https://apkpure.com/search?q=$pkg"
        if (pkg.isBlank()) return StoreLookupResult(CustomSourceType.APKPURE, "", manualFallbackUrl = manualUrl, error = "missing_package")
        return StoreLookupResult(
            source = CustomSourceType.APKPURE,
            latestVersion = "",
            isSplitBundle = true,
            manualFallbackUrl = manualUrl,
            challengeRequired = true,
            error = "manual_or_hub_required",
        )
    }

    private fun lookupUptodown(slugOrUrl: String, packageName: String): StoreLookupResult {
        val manualUrl = when {
            slugOrUrl.startsWith("http") -> slugOrUrl
            slugOrUrl.isNotBlank() -> "https://${slugOrUrl.trim()}.en.uptodown.com/android"
            else -> "https://en.uptodown.com/android/search/$packageName"
        }
        return StoreLookupResult(
            source = CustomSourceType.UPTODOWN,
            latestVersion = "",
            manualFallbackUrl = manualUrl,
            challengeRequired = true,
            error = "manual_or_hub_required",
        )
    }

    private fun lookupViaHub(
        hubUrl: String,
        hubToken: String,
        packageName: String,
        slugOrUrl: String,
        sourceHint: CustomSourceType,
        arch: String,
    ): StoreLookupResult? = runCatching {
        val payload = JSONObject()
            .put("package_name", packageName)
            .put("slug", slugOrUrl)
            .put("source_hint", sourceHint.wire)
            .put("arch", arch)
            .toString()
        val req = Request.Builder()
            .url("${hubUrl.trimEnd('/')}/api/v1/updates/resolve")
            .header("Content-Type", "application/json")
            .header("User-Agent", userAgent)
            .apply { if (hubToken.isNotBlank()) header("Authorization", "Bearer $hubToken") }
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val o = JSONObject(resp.body?.string().orEmpty())
            if (!o.optBoolean("ok", false)) return@use null
            StoreLookupResult(
                source = CustomSourceType.fromWire(o.optString("source", sourceHint.wire)),
                latestVersion = o.optString("latest_version"),
                versionCode = o.optLong("version_code", 0L),
                downloadUrl = o.optString("download_url"),
                isSplitBundle = o.optBoolean("is_split_bundle", false),
                sha256 = o.optString("sha256"),
                manualFallbackUrl = o.optString("manual_url"),
                challengeRequired = o.optBoolean("challenge_required", false),
                changelog = o.optString("changelog"),
            )
        }
    }.getOrNull()

    companion object {
        private val ITEM_RE = Regex("""<item>([\s\S]*?)</item>""")
        private val TITLE_RE = Regex("""<title>(?:<!\[CDATA\[)?([\s\S]*?)(?:\]\]>)?</title>""")
        private val LINK_RE = Regex("""<link>(?:<!\[CDATA\[)?([\s\S]*?)(?:\]\]>)?</link>""")
        private val PUBDATE_RE = Regex("""<pubDate>(?:<!\[CDATA\[)?([\s\S]*?)(?:\]\]>)?</pubDate>""")
        private val VER_RE = Regex("""([0-9]+(?:\.[0-9]+)+(?:\.[0-9A-Za-z-]+)?)""")

        fun normalizeApkMirrorSlug(raw: String): String {
            val s = raw.trim().trimEnd('/')
            if (s.contains("apkmirror.com/apk/")) {
                return s.substringAfter("apkmirror.com/apk/")
                    .removeSuffix("/feed")
                    .split('/')
                    .take(2)
                    .joinToString("/")
            }
            if (s.contains('/') && !s.contains("://")) {
                return s.split('/').take(2).joinToString("/")
            }
            return ""
        }

        fun parseApkMirrorRss(xml: String, fallbackUrl: String): StoreLookupResult {
            val items = ITEM_RE.findAll(xml).toList()
            var fallbackPrerelease: StoreLookupResult? = null
            for (m in items) {
                val block = m.groupValues[1]
                val title = TITLE_RE.find(block)?.groupValues?.get(1)?.trim().orEmpty()
                val link = LINK_RE.find(block)?.groupValues?.get(1)?.trim().orEmpty().ifBlank { fallbackUrl }
                val pubDate = PUBDATE_RE.find(block)?.groupValues?.get(1)?.trim().orEmpty()
                val ver = VER_RE.find(title)?.groupValues?.get(1).orEmpty()
                if (ver.isBlank()) continue
                val notes = buildString {
                    append(title)
                    if (pubDate.isNotBlank()) append("\nPublished: ").append(pubDate)
                }
                val result = StoreLookupResult(
                    source = CustomSourceType.APKMIRROR,
                    latestVersion = ver,
                    isSplitBundle = title.contains("bundle", true) || title.contains("apkm", true),
                    manualFallbackUrl = link,
                    challengeRequired = true,
                    changelog = notes,
                )
                val isPre = title.contains("alpha", ignoreCase = true) || title.contains("beta", ignoreCase = true)
                if (!isPre) return result
                if (fallbackPrerelease == null) fallbackPrerelease = result
            }
            if (fallbackPrerelease != null) return fallbackPrerelease
            return StoreLookupResult(
                source = CustomSourceType.APKMIRROR,
                latestVersion = "",
                manualFallbackUrl = fallbackUrl,
                error = "no_release_in_feed",
            )
        }
    }
}
