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
              "html_url": "https://github.com/FaserF/smarthome-launcher/releases/tag/v0.5.7",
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

        val result = repo.check("FaserF/smarthome-launcher", installedVersion = "0.5.6", requireAsset = false)
        assertTrue("Expected Available update, got $result", result is AppUpdateCheck.Available)
        assertEquals("v0.5.7", (result as AppUpdateCheck.Available).target.tagName)
        assertEquals("\"etag-1\"", cache.get("FaserF/smarthome-launcher").etag)
    }

    @Test
    fun checkHandles304NotModifiedUsingCachedReleases() = runTest {
        val cache = UpdateCacheStore(tempDir.newFile("cache304.json"))
        cache.set(
            "FaserF/smarthome-launcher",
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
                        htmlUrl = "https://github.com/FaserF/smarthome-launcher/releases/tag/v0.5.7",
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

        val result = repo.check("FaserF/smarthome-launcher", installedVersion = "0.5.6", force = true, requireAsset = false)
        assertTrue("Expected Available update from cache on 304, got $result", result is AppUpdateCheck.Available)
        assertEquals(100_000L, cache.get("FaserF/smarthome-launcher").fetchedAtSec)
    }

    @Test
    fun checkAppliesBackoffOn429RateLimit() = runTest {
        val cache = UpdateCacheStore(tempDir.newFile("cache429.json"))
        val repo = UpdateRepository(
            cache = cache,
            client = jsonClient(429, "{}", retryAfter = "120"),
            clockSec = { 2_000L },
        )

        val result = repo.check("FaserF/smarthome-launcher", installedVersion = "0.5.6")
        assertTrue("Expected Failed result on 429, got $result", result is AppUpdateCheck.Failed)
        assertEquals(2_120L, cache.get("FaserF/smarthome-launcher").nextAllowedAtSec)
    }
}
