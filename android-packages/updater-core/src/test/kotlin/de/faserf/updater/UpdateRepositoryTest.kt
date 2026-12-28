package de.faserf.updater

import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Regression tests ensuring OkHttp responses are read once before closing. */
class UpdateRepositoryTest {
    @get:Rule
    val tempDir = TemporaryFolder()

    private fun jsonClient(code: Int, body: String, etag: String? = null, retryAfter: String? = null): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code == 200) "OK" else "Status $code")
                    .apply {
                        if (etag != null) header("ETag", etag)
                        if (retryAfter != null) header("Retry-After", retryAfter)
                    }
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

    @Test
    fun checkReads200OkResponseBodyWithoutClosedException() = runTest {
        val json = """
            [{
              "tag_name": "v0.5.7",
              "name": "v0.5.7",
              "prerelease": false,
              "draft": false,
              "published_at": "2026-12-24T12:00:00Z",
              "html_url": "https://github.com/FaserF/Cevlon/releases/tag/v0.5.7",
              "body": "Hotfix release",
              "assets": [{
                "name": "SmartHomeLauncher-0.5.7-arm64.apk",
                "size": 12345,
                "digest": "sha256:abc",
                "browser_download_url": "https://example.org/app-arm64.apk"
              }]
            }]
        """.trimIndent()
        val cache = UpdateCacheStore(tempDir.newFile("cache.json"))
        val repo = UpdateRepository(
            cache = cache,
            client = jsonClient(200, json, etag = "\"etag-1\""),
            clockSec = { 1_000L },
        )

        val result = repo.check("FaserF/Cevlon", installedVersion = "0.5.6", requireAsset = false)
        assertTrue("Expected Available update, got $result", result is AppUpdateCheck.Available)
        assertEquals("v0.5.7", (result as AppUpdateCheck.Available).target.tagName)
        assertEquals("\"etag-1\"", cache.get("FaserF/Cevlon").etag)
    }

    @Test
    fun checkHandles304NotModifiedUsingCachedReleases() = runTest {
        val cache = UpdateCacheStore(tempDir.newFile("cache304.json"))
        cache.set(
            "FaserF/Cevlon",
            RepoCacheEntry(
                etag = "\"etag-old\"",
                fetchedAtSec = 100L,
                releases = listOf(
                    ReleaseInfo(
                        tagName = "v0.5.7",
                        name = "v0.5.7",
                        prerelease = false,
                        draft = false,
                        publishedAt = "2026-12-24T12:00:00Z",
                        htmlUrl = "https://github.com/FaserF/Cevlon/releases/tag/v0.5.7",
                        body = "Cached",
                        assets = listOf(ReleaseAsset("SmartHomeLauncher-0.5.7-arm64.apk", 123L, null, "https://example.org/a.apk")),
                    ),
                ),
            ),
        )
        val repo = UpdateRepository(
            cache = cache,
            client = jsonClient(304, ""),
            clockSec = { 100_000L },
        )

        val result = repo.check("FaserF/Cevlon", installedVersion = "0.5.6", force = true, requireAsset = false)
        assertTrue("Expected Available update from cache on 304, got $result", result is AppUpdateCheck.Available)
        assertEquals(100_000L, cache.get("FaserF/Cevlon").fetchedAtSec)
    }

    @Test
    fun checkAppliesBackoffOn429RateLimit() = runTest {
        val cache = UpdateCacheStore(tempDir.newFile("cache429.json"))
        val repo = UpdateRepository(
            cache = cache,
            client = jsonClient(429, "{}", retryAfter = "120"),
            clockSec = { 2_000L },
        )

        val result = repo.check("FaserF/Cevlon", installedVersion = "0.5.6")
        assertTrue("Expected Failed result on 429, got $result", result is AppUpdateCheck.Failed)
        assertEquals(2_120L, cache.get("FaserF/Cevlon").nextAllowedAtSec)
    }

    @Test
    fun checkFetchesSha256SumsFallbackAndSelectsForDevice() = runTest {
        val sha = "f".repeat(64)
        val json = """
            [{
              "tag_name": "v0.5.9",
              "name": "v0.5.9",
              "prerelease": false,
              "draft": false,
              "published_at": "2026-12-24T12:00:00Z",
              "html_url": "https://github.com/FaserF/Cevlon/releases/tag/v0.5.9",
              "body": "Release",
              "assets": [
                {
                  "name": "SmartHomeLauncher-0.5.9-arm64-fullfleet.apk",
                  "size": 12345,
                  "digest": "",
                  "browser_download_url": "https://example.org/arm64-fullfleet.apk"
                },
                {
                  "name": "SHA256SUMS.txt",
                  "size": 99,
                  "digest": "",
                  "browser_download_url": "https://example.org/SHA256SUMS.txt"
                }
              ]
            }]
        """.trimIndent()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val body = if (url.endsWith("SHA256SUMS.txt")) {
                    "$sha  SmartHomeLauncher-0.5.9-arm64-fullfleet.apk\n"
                } else {
                    json
                }
                val contentType = if (url.endsWith("SHA256SUMS.txt")) "text/plain" else "application/json"
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody(contentType.toMediaType()))
                    .build()
            }
            .build()
        val cache = UpdateCacheStore(tempDir.newFile("cacheSums.json"))
        val repo = UpdateRepository(cache = cache, client = client, clockSec = { 5_000L })

        val result = repo.check(
            "FaserF/Cevlon",
            installedVersion = "0.5.7",
            force = true,
            bypassCooldown = true,
            abi = "arm64-v8a",
            isTv = false,
            flavor = "fullfleet",
        )
        assertTrue("Expected Available, got $result", result is AppUpdateCheck.Available)
        val avail = result as AppUpdateCheck.Available
        assertEquals("SmartHomeLauncher-0.5.9-arm64-fullfleet.apk", avail.asset?.name)
        assertEquals(sha, avail.sha256)
    }

    @Test
    fun checkReturnsNoMatchingAssetFailureInsteadOfUpToDate() = runTest {
        val json = """
            [{
              "tag_name": "v0.5.9",
              "name": "v0.5.9",
              "prerelease": false,
              "draft": false,
              "published_at": "2026-12-24T12:00:00Z",
              "html_url": "https://github.com/FaserF/Cevlon/releases/tag/v0.5.9",
              "body": "Release",
              "assets": [{
                "name": "SmartHomeLauncher-0.5.9-x86_64.apk",
                "size": 12345,
                "digest": "sha256:${"a".repeat(64)}",
                "browser_download_url": "https://example.org/x86_64.apk"
              }]
            }]
        """.trimIndent()
        val cache = UpdateCacheStore(tempDir.newFile("cacheNoAsset.json"))
        val repo = UpdateRepository(cache = cache, client = jsonClient(200, json), clockSec = { 5_000L })

        val result = repo.check("FaserF/Cevlon", installedVersion = "0.5.7", abi = "arm64-v8a")
        assertTrue("Expected Failed(no_matching_asset), got $result", result is AppUpdateCheck.Failed)
        assertEquals("no_matching_asset", (result as AppUpdateCheck.Failed).reason)
    }

    @Test
    fun checkBypassCooldownIgnoresManualCooldownButHonorsRateLimit() = runTest {
        val cache = UpdateCacheStore(tempDir.newFile("cacheCooldown.json"))
        cache.set(
            "FaserF/Cevlon",
            RepoCacheEntry(
                fetchedAtSec = 990L,
                nextAllowedAtSec = 0L,
                releases = listOf(ReleaseInfo("v0.5.7", assets = listOf(ReleaseAsset("app-arm64.apk", 1L, "sha256:${"a".repeat(64)}", "https://example.org/a.apk")))),
            ),
        )
        val freshJson = """
            [{
              "tag_name": "v0.5.9",
              "name": "v0.5.9",
              "prerelease": false,
              "draft": false,
              "published_at": "2026-12-24T12:00:00Z",
              "html_url": "https://github.com/FaserF/Cevlon/releases/tag/v0.5.9",
              "body": "Fresh",
              "assets": [{
                "name": "app-arm64.apk",
                "size": 12345,
                "digest": "sha256:${"b".repeat(64)}",
                "browser_download_url": "https://example.org/b.apk"
              }]
            }]
        """.trimIndent()
        val repo = UpdateRepository(cache = cache, client = jsonClient(200, freshJson), clockSec = { 1_000L })

        val blocked = repo.check("FaserF/Cevlon", installedVersion = "0.5.7", force = true, abi = "arm64-v8a")
        assertTrue("Expected cached UpToDate under cooldown, got $blocked", blocked is AppUpdateCheck.UpToDate)

        val bypassed = repo.check(
            "FaserF/Cevlon",
            installedVersion = "0.5.7",
            force = true,
            bypassCooldown = true,
            abi = "arm64-v8a",
        )
        assertTrue("Expected fresh Available when bypassing cooldown, got $bypassed", bypassed is AppUpdateCheck.Available)
        assertEquals("v0.5.9", (bypassed as AppUpdateCheck.Available).target.tagName)
    }

    @Test
    fun checkUsesAtomExpandedAssetsFallbackOn403RateLimit() = runTest {
        val sha = "e".repeat(64)
        val atom = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <link rel="alternate" type="text/html" href="https://github.com/FaserF/Cevlon/releases/tag/v0.10.0"/>
                <title>v0.10.0</title>
                <updated>2026-12-28T06:00:00Z</updated>
              </entry>
            </feed>
        """.trimIndent()
        val expanded = """
            <div>
              <a href="/FaserF/Cevlon/releases/download/v0.10.0/Cevlon-0.10.0-arm64-fullfleet.apk">apk</a>
              <a href="/FaserF/Cevlon/releases/download/v0.10.0/SHA256SUMS.txt">sums</a>
            </div>
        """.trimIndent()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val (code, ctype, body) = when {
                    url.startsWith("https://api.github.com/") -> Triple(403, "application/json", """{"message":"API rate limit exceeded"}""")
                    url.endsWith("/releases.atom") -> Triple(200, "application/atom+xml", atom)
                    url.endsWith("/releases/expanded_assets/v0.10.0") -> Triple(200, "text/html", expanded)
                    url.endsWith("/SHA256SUMS.txt") -> Triple(200, "text/plain", "$sha  Cevlon-0.10.0-arm64-fullfleet.apk\n")
                    else -> Triple(404, "text/plain", "not found")
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("Status $code")
                    .body(body.toResponseBody(ctype.toMediaType()))
                    .build()
            }
            .build()
        val cache = UpdateCacheStore(tempDir.newFile("cacheAtomFallback.json"))
        val repo = UpdateRepository(cache = cache, client = client, clockSec = { 9_000L })

        val result = repo.check(
            "FaserF/Cevlon",
            installedVersion = "0.9.0",
            force = true,
            bypassCooldown = true,
            abi = "arm64-v8a",
            isTv = false,
            flavor = "fullfleet",
        )
        assertTrue("Expected Available via ATOM+expanded_assets, got $result", result is AppUpdateCheck.Available)
        val avail = result as AppUpdateCheck.Available
        assertEquals(UpdateSource.ATOM, avail.source)
        assertEquals("Cevlon-0.10.0-arm64-fullfleet.apk", avail.asset?.name)
        assertEquals(sha, avail.sha256)
    }

    @Test
    fun betaChannelSelectsNewerStableV0100OverInstalledV090() = runTest {
        val sha = "c".repeat(64)
        val json = """
            [{
              "tag_name": "v0.10.0",
              "name": "v0.10.0",
              "prerelease": false,
              "draft": false,
              "published_at": "2026-12-28T06:12:58Z",
              "html_url": "https://github.com/FaserF/Cevlon/releases/tag/v0.10.0",
              "body": "Stable release",
              "assets": [{
                "name": "Cevlon-0.10.0-arm64-fullfleet.apk",
                "size": 12345,
                "digest": "sha256:$sha",
                "browser_download_url": "https://example.org/cevlon.apk"
              }]
            }]
        """.trimIndent()
        val cache = UpdateCacheStore(tempDir.newFile("cacheBeta.json"))
        val repo = UpdateRepository(cache = cache, client = jsonClient(200, json), clockSec = { 10_000L })

        val result = repo.check(
            "FaserF/Cevlon",
            installedVersion = "0.9.0",
            channel = UpdateChannel.BETA,
            force = true,
            bypassCooldown = true,
            abi = "arm64-v8a",
            isTv = false,
            flavor = "fullfleet",
        )
        assertTrue("Expected Available(v0.10.0) on BETA, got $result", result is AppUpdateCheck.Available)
        assertEquals("v0.10.0", (result as AppUpdateCheck.Available).target.tagName)
    }

    @Test
    fun fallbackWithoutAssetsReturnsFailedInsteadOfUpToDate() = runTest {
        val atom = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <link rel="alternate" type="text/html" href="https://github.com/FaserF/Cevlon/releases/tag/v0.10.0"/>
                <title>v0.10.0</title>
                <updated>2026-12-28T06:00:00Z</updated>
              </entry>
            </feed>
        """.trimIndent()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val (code, ctype, body) = when {
                    url.startsWith("https://api.github.com/") -> Triple(403, "application/json", "{}")
                    url.endsWith("/releases.atom") -> Triple(200, "application/atom+xml", atom)
                    else -> Triple(404, "text/plain", "not found")
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("Status $code")
                    .body(body.toResponseBody(ctype.toMediaType()))
                    .build()
            }
            .build()
        val cache = UpdateCacheStore(tempDir.newFile("cacheAtomNoAsset.json"))
        val repo = UpdateRepository(cache = cache, client = client, clockSec = { 12_000L })

        val result = repo.check(
            "FaserF/Cevlon",
            installedVersion = "0.9.0",
            channel = UpdateChannel.BETA,
            force = true,
            bypassCooldown = true,
            abi = "arm64-v8a",
            isTv = false,
            flavor = "fullfleet",
            requireAsset = true,
        )
        assertTrue("Expected Failed(fallback_missing_assets), got $result", result is AppUpdateCheck.Failed)
        assertEquals("fallback_missing_assets", (result as AppUpdateCheck.Failed).reason)
    }

    @Test
    fun atomFallbackPreservesExistingApiCachedReleasesWithAssets() = runTest {
        val sha = "d".repeat(64)
        val cache = UpdateCacheStore(tempDir.newFile("cachePreserve.json"))
        cache.set(
            "FaserF/Cevlon",
            RepoCacheEntry(
                etag = "\"etag-good\"",
                fetchedAtSec = 100L,
                source = UpdateSource.API,
                releases = listOf(
                    ReleaseInfo(
                        tagName = "v0.10.0",
                        prerelease = false,
                        assets = listOf(ReleaseAsset("Cevlon-0.10.0-arm64-fullfleet.apk", 100L, "sha256:$sha", "https://example.org/a.apk")),
                    ),
                ),
            ),
        )
        val repo = UpdateRepository(cache = cache, client = jsonClient(500, "{}"), clockSec = { 100_000L })
        val result = repo.check(
            "FaserF/Cevlon",
            installedVersion = "0.9.0",
            channel = UpdateChannel.BETA,
            force = true,
            bypassCooldown = true,
            abi = "arm64-v8a",
            isTv = false,
            flavor = "fullfleet",
        )
        assertTrue("Expected preserved cached Available, got $result", result is AppUpdateCheck.Available)
        assertEquals("v0.10.0", (result as AppUpdateCheck.Available).target.tagName)
        assertEquals(UpdateSource.CACHE, result.source)
    }

    @Test
    fun atomFallbackSkipsDisallowedDevEntriesWhenEnrichingAssets() = runTest {
        val sha = "a".repeat(64)
        val atom = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              ${(1..5).joinToString("\n") { i -> """<entry><link rel="alternate" href="https://github.com/FaserF/Cevlon/releases/tag/v0.10.0-dev$i"/><title>dev$i</title><updated>2026-12-28T0$i:00:00Z</updated></entry>""" }}
              <entry><link rel="alternate" href="https://github.com/FaserF/Cevlon/releases/tag/v0.10.0"/><title>v0.10.0</title><updated>2026-12-28T06:00:00Z</updated></entry>
            </feed>
        """.trimIndent()
        val expanded = """<div><a href="/FaserF/Cevlon/releases/download/v0.10.0/Cevlon-0.10.0-arm64-fullfleet.apk">apk</a><a href="/FaserF/Cevlon/releases/download/v0.10.0/SHA256SUMS.txt">s</a></div>"""
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val (code, ctype, body) = when {
                    url.startsWith("https://api.github.com/") -> Triple(429, "application/json", "{}")
                    url.endsWith("/releases.atom") -> Triple(200, "application/atom+xml", atom)
                    url.endsWith("/releases/expanded_assets/v0.10.0") -> Triple(200, "text/html", expanded)
                    url.endsWith("/SHA256SUMS.txt") -> Triple(200, "text/plain", "$sha  Cevlon-0.10.0-arm64-fullfleet.apk\n")
                    else -> Triple(404, "text/plain", "not found")
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("Status $code")
                    .body(body.toResponseBody(ctype.toMediaType()))
                    .build()
            }
            .build()
        val cache = UpdateCacheStore(tempDir.newFile("cacheSkipDev.json"))
        val repo = UpdateRepository(cache = cache, client = client, clockSec = { 15_000L })
        val result = repo.check(
            "FaserF/Cevlon",
            installedVersion = "0.9.0",
            channel = UpdateChannel.BETA,
            force = true,
            bypassCooldown = true,
            abi = "arm64-v8a",
            isTv = false,
            flavor = "fullfleet",
        )
        assertTrue("Expected Available v0.10.0 after skipping dev entries, got $result", result is AppUpdateCheck.Available)
        assertEquals("v0.10.0", (result as AppUpdateCheck.Available).target.tagName)
    }
}
