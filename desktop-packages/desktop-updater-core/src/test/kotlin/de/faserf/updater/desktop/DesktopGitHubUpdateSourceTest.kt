// SPDX-License-Identifier: MIT
package de.faserf.updater.desktop

import de.faserf.updater.AppUpdateCheck
import de.faserf.updater.ChannelSelector
import de.faserf.updater.ReleaseInfo
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdatePolicyRules
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopGitHubUpdateSourceTest {
    private fun client(handler: (String) -> Triple<Int, String, String>): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val (code, ctype, body) = handler(chain.request().url.toString())
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("Status $code")
                .body(body.toResponseBody(ctype.toMediaType()))
                .build()
        }.build()

    @Test
    fun betaChannelSelectsStableV0100OverInstalledV090() {
        val sha = "a".repeat(64)
        val json = """
            [{
              "tag_name": "v0.10.0",
              "prerelease": false,
              "draft": false,
              "published_at": "2026-12-28T06:00:00Z",
              "html_url": "https://github.com/FaserF/Cevlon/releases/tag/v0.10.0",
              "body": "## Features\n- Unified updater",
              "assets": [{
                "name": "Cevlon-windows-x64.exe",
                "size": 1000,
                "digest": "sha256:$sha",
                "browser_download_url": "https://example.org/Cevlon-windows-x64.exe"
              }]
            }]
        """.trimIndent()
        val src = DesktopGitHubUpdateSource(client { Triple(200, "application/json", json) })
        val res = src.check("FaserF/Cevlon", "0.9.0", UpdateChannel.BETA, patterns = listOf("*.exe"), os = "windows", arch = "x64")
        assertTrue("Expected Available, got $res", res is AppUpdateCheck.Available)
        val avail = res as AppUpdateCheck.Available
        assertEquals("v0.10.0", avail.target.tagName)
        assertEquals(sha, avail.sha256)
    }

    @Test
    fun atomFallbackWithoutAssetsReportsFailedInsteadOfUpToDate() {
        val atom = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry><link href="https://github.com/FaserF/Cevlon/releases/tag/v0.10.0"/><title>v0.10.0</title><updated>2026-12-28T06:00:00Z</updated></entry>
            </feed>
        """.trimIndent()
        val src = DesktopGitHubUpdateSource(client { url ->
            when {
                url.startsWith("https://api.github.com/") -> Triple(403, "application/json", "{}")
                url.endsWith("/releases.atom") -> Triple(200, "application/atom+xml", atom)
                else -> Triple(404, "text/plain", "")
            }
        })
        val res = src.check("FaserF/Cevlon", "0.9.0", UpdateChannel.BETA, patterns = listOf("*.exe"))
        assertTrue("Expected Failed(fallback_missing_assets), got $res", res is AppUpdateCheck.Failed)
        assertEquals("fallback_missing_assets", (res as AppUpdateCheck.Failed).reason)
    }

    @Test
    fun strictSemVerLadderAndLegacyMigration() {
        assertTrue(ChannelSelector.allows(UpdateChannel.BETA, ChannelSelector.classify(ReleaseInfo("v0.10.0", prerelease = false))))
        assertTrue(ChannelSelector.allows(UpdateChannel.BETA, ChannelSelector.classify(ReleaseInfo("v0.10.0-beta.1", prerelease = true))))
        assertFalse(ChannelSelector.allows(UpdateChannel.BETA, ChannelSelector.classify(ReleaseInfo("v0.10.0-dev.1", prerelease = true))))
        assertEquals(UpdateChannel.BETA, UpdatePolicyRules.migrateLegacyPrereleaseFlag(true))
        assertEquals(UpdateChannel.STABLE, UpdatePolicyRules.migrateLegacyPrereleaseFlag(false))
        assertEquals(4, UpdatePolicyRules.effectiveIntervalForChannelChange(UpdateChannel.STABLE, UpdateChannel.DEV, 24))
    }
}
