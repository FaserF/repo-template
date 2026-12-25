// SPDX-License-Identifier: MIT
package de.faserf.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FleetUpdaterCoreTest {
    @Test
    fun forgejoParsesUrlAndNightlyComparison() {
        val ref = ForgejoReleaseSource.parseRepoUrl("https://git.eden-emu.dev/eden-emu/eden/")
        assertNotNull(ref)
        assertEquals("https://git.eden-emu.dev/api/v1/repos/eden-emu/eden/releases?limit=20", ref!!.apiReleasesUrl)

        assertFalse(ForgejoReleaseSource.isReleaseNewer("v0.0.4-7855488", "Eden 7855488", "7855488"))
        assertTrue(ForgejoReleaseSource.isReleaseNewer("v0.0.4-9999999", "Eden 9999999", "7855488"))
        assertTrue(ForgejoReleaseSource.isReleaseNewer("v1.2.0", "1.2.0", "1.1.0"))
        assertFalse(ForgejoReleaseSource.isReleaseNewer("v1.1.0", "1.1.0", "1.2.0"))
    }

    @Test
    fun morpheCatalogParsesPackagesAndRuns() {
        val json = """
            {
              "repo": "owner/morphe-autobuilds",
              "release_tag": "latest",
              "apps": [
                {
                  "app_name": "youtube",
                  "package_name": "app.morphe.android.youtube",
                  "source": "morphe",
                  "arch": "arm64-v8a",
                  "version_name": "21.35.448",
                  "version_code": 1561295329,
                  "apk": "youtube-arm64-v8a-morphe-v21.35.448.apk",
                  "size": 12345,
                  "sha256": "abc123",
                  "download_url": "/api/download/youtube-arm64-v8a-morphe-v21.35.448.apk"
                }
              ],
              "latest_runs": [
                {"id": 42, "run_number": 7, "status": "completed", "conclusion": "success", "created_at": "2026-12-23T06:00:00Z", "updated_at": "2026-12-23T06:15:00Z", "html_url": "https://example.org/run/42"}
              ]
            }
        """.trimIndent()
        val parsed = MorphePortalSource.parseCatalogJson(json, "https://example.org")
        assertEquals(1, parsed.apps.size)
        assertEquals("app.morphe.android.youtube", parsed.apps[0].packageName)
        assertEquals("https://example.org/api/download/youtube-arm64-v8a-morphe-v21.35.448.apk", parsed.apps[0].downloadUrl)
        assertEquals(1, parsed.latestRuns.size)
        assertEquals("success", parsed.latestRuns[0].conclusion)
    }

    @Test
    fun apkMirrorRssSkipsBetaAndFlagsChallenge() {
        val rss = """
            <rss><channel>
              <item><title><![CDATA[Google Antigravity 2026.12.25 beta]]></title><link>https://www.apkmirror.com/beta</link></item>
              <item><title><![CDATA[Google Antigravity 2026.12.20 (bundle)]]></title><link>https://www.apkmirror.com/stable</link></item>
            </channel></rss>
        """.trimIndent()
        val res = HybridStoreSource.parseApkMirrorRss(rss, "https://www.apkmirror.com/")
        assertEquals("2026.12.20", res.latestVersion)
        assertTrue(res.isSplitBundle)
        assertTrue(res.challengeRequired)
        assertEquals("https://www.apkmirror.com/stable", res.manualFallbackUrl)
    }

    @Test
    fun assetSelectorPrefersTvOnTvAndArm64OnPhone() {
        val rel = ReleaseInfo(
            tagName = "v1.1.0",
            assets = listOf(
                ReleaseAsset("MediaApp-1.1.0-ARMv7.apk", 1, null, "https://e/v7"),
                ReleaseAsset("MediaApp-1.1.0-ARMv8.apk", 1, null, "https://e/v8"),
                ReleaseAsset("MediaApp-1.1.0-TV.apk", 1, null, "https://e/tv"),
                ReleaseAsset("MediaApp-1.1.0-universal.apk", 1, null, "https://e/uni"),
            ),
        )
        assertEquals("MediaApp-1.1.0-TV.apk", AssetSelector.selectAssetForDevice(rel, isTv = true).asset?.name)
        assertEquals("MediaApp-1.1.0-ARMv8.apk", AssetSelector.selectAssetForDevice(rel, isTv = false, supportedAbis = listOf("arm64-v8a")).asset?.name)
    }

    @Test
    fun packageAutoMapperMatchesRepoNames() {
        val apps = listOf(
            InstalledAppSummary("org.smarttube.stable", "SmartTube", "25.0"),
            InstalledAppSummary("app.revanced.android.gms", "MicroG RE", "7.6.2"),
            InstalledAppSummary("dev.eden.eden_emulator", "Eden", "7855488"),
        )
        assertEquals("org.smarttube.stable", PackageAutoMapper.autoMatch("yuliskov/SmartTube", apps)?.packageName)
        assertEquals("app.revanced.android.gms", PackageAutoMapper.autoMatch("https://github.com/MorpheApp/MicroG-RE", apps)?.packageName)
        assertEquals("dev.eden.eden_emulator", PackageAutoMapper.autoMatch("https://git.eden-emu.dev/eden-emu/eden", apps)?.packageName)
        assertNull(PackageAutoMapper.autoMatch("totally/unrelated-xyz", apps))
    }

    @Test
    fun splitApkExtractorFiltersAbiAndBlocksTraversal() {
        val tmpDir = java.nio.file.Files.createTempDirectory("split-test").toFile()
        try {
            val bundle = File(tmpDir, "app.apkm")
            ZipOutputStream(bundle.outputStream()).use { zos ->
                listOf("base.apk", "split_config.arm64_v8a.apk", "split_config.armeabi_v7a.apk").forEach { name ->
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(byteArrayOf(1, 2, 3))
                    zos.closeEntry()
                }
            }
            val splits = SplitApkInstaller.extractSplits(bundle, File(tmpDir, "out"), listOf("arm64-v8a"))
            assertEquals(listOf("base.apk", "split_config.arm64_v8a.apk"), splits.map { it.name })

            val evil = File(tmpDir, "evil.apkm")
            ZipOutputStream(evil.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("../escape.apk"))
                zos.write(byteArrayOf(1))
                zos.closeEntry()
            }
            var threw = false
            try {
                SplitApkInstaller.extractSplits(evil, File(tmpDir, "out2"))
            } catch (_: SecurityException) {
                threw = true
            }
            assertTrue(threw)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun customSourceRoundTripsJson() {
        val list = listOf(
            CustomUpdateSource("1", "Eden", CustomSourceType.FORGEJO, "https://git.eden-emu.dev/eden-emu/eden", "dev.eden.eden_emulator"),
            CustomUpdateSource("2", "Antigravity", CustomSourceType.APKMIRROR, "google-inc/google-antigravity", "com.google.android.apps.antigravity"),
        )
        val decoded = CustomUpdateSource.decodeList(CustomUpdateSource.encodeList(list))
        assertEquals(list, decoded)
    }
}
