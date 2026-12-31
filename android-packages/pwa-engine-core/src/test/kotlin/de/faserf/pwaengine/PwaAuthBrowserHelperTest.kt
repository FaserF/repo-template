// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PwaAuthBrowserHelperTest {
    @Test
    fun buildsDynamicMobileAndDesktopUserAgentsWithoutWebViewMarkers() {
        val raw =
            "Mozilla/5.0 (Linux; Android 15; Pixel 9 Build/AP4A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/142.0.7444.120 Mobile Safari/537.36"
        val mobile = PwaAuthBrowserHelper.buildMobileChromeUserAgent(raw)
        assertTrue(mobile.contains("Chrome/142.0.0.0 Mobile Safari/537.36"))
        assertFalse(mobile.contains("; wv"))
        assertFalse(mobile.contains("Version/"))

        val desktop = PwaAuthBrowserHelper.buildDesktopChromeUserAgent(raw)
        assertTrue(desktop.contains("Windows NT 10.0; Win64; x64"))
        assertTrue(desktop.contains("Chrome/142.0.0.0 Safari/537.36"))
        assertEquals("142.0.7444.120", PwaAuthBrowserHelper.extractChromeVersion(raw))
        assertEquals(142, PwaAuthBrowserHelper.extractChromeMajor(raw))
    }

    @Test
    fun computesDeterministicGreaseBrandsForMajor() {
        val brands = PwaAuthBrowserHelper.brandsOf(142, "142.0.7444.120")
        assertEquals(3, brands.size)
        assertTrue(brands.any { it.name == "Chromium" && it.major == "142" && it.fullVersion == "142.0.7444.120" })
        assertTrue(brands.any { it.name == "Google Chrome" && it.major == "142" })
        assertTrue(brands.any { it.name.startsWith("Not") && it.name.endsWith("Brand") })
        assertEquals(brands, PwaAuthBrowserHelper.brandsOf(142, "142.0.7444.120"))
    }

    @Test
    fun normalizesPlatformVersionToThreeSegments() {
        assertEquals("15.0.0", PwaAuthBrowserHelper.normalizePlatformVersion("15"))
        assertEquals("14.1.0", PwaAuthBrowserHelper.normalizePlatformVersion("14.1"))
        assertEquals("14.2.3", PwaAuthBrowserHelper.normalizePlatformVersion("14.2.3"))
        assertEquals("14.0.0", PwaAuthBrowserHelper.normalizePlatformVersion(""))
    }

    @Test
    fun resolvesIntentFallbackAndBlocksCustomSchemes() {
        assertEquals(
            PwaAuthBrowserHelper.NavigationAction.Allow,
            PwaAuthBrowserHelper.resolveNavigationAction("https://accounts.google.com/ServiceLogin"),
        )
        assertEquals(
            PwaAuthBrowserHelper.NavigationAction.Block,
            PwaAuthBrowserHelper.resolveNavigationAction("spotify://auth"),
        )
        val intentWithHttps =
            "intent://auth#Intent;scheme=fb;S.browser_fallback_url=https%3A%2F%2Fm.facebook.com%2Flogin;end"
        assertEquals(
            PwaAuthBrowserHelper.NavigationAction.LoadFallback("https://m.facebook.com/login"),
            PwaAuthBrowserHelper.resolveNavigationAction(intentWithHttps),
        )
        val intentWithHttp =
            "intent://auth#Intent;scheme=fb;S.browser_fallback_url=http%3A%2F%2Fevil.example.com;end"
        assertEquals(
            PwaAuthBrowserHelper.NavigationAction.Block,
            PwaAuthBrowserHelper.resolveNavigationAction(intentWithHttp),
        )
    }

    @Test
    fun loginLoadProbeFollowsWaitReloadFailSequence() {
        val s = PwaAuthBrowserHelper.LoginLoadState.Companion
        assertFalse(s.isPainted("0"))
        assertFalse(s.isPainted("null"))
        assertTrue(s.isPainted("42"))
        assertTrue(s.isPainted("\"12\""))

        assertEquals(PwaAuthBrowserHelper.LoginLoadState.BlankAction.WAIT, s.blankAction(5, reloaded = false))
        assertEquals(PwaAuthBrowserHelper.LoginLoadState.BlankAction.RELOAD, s.blankAction(6, reloaded = false))
        assertEquals(PwaAuthBrowserHelper.LoginLoadState.BlankAction.WAIT, s.blankAction(8, reloaded = true))
        assertEquals(PwaAuthBrowserHelper.LoginLoadState.BlankAction.FAIL, s.blankAction(10, reloaded = true))
        assertTrue(s.isSpotifyAccounts("https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com"))
        assertFalse(s.isSpotifyAccounts("https://open.spotify.com/?next=accounts.spotify.com"))
    }

    @Test
    fun spotifyLoginTransportAllowsOnlySameOriginAuthPosts() {
        assertTrue(SpotifyLoginTransport.isAllowedRequest("POST", "https://accounts.spotify.com/login/code/send"))
        assertTrue(SpotifyLoginTransport.isAllowedRequest("POST", "https://accounts.spotify.com/login/code/verify"))
        assertTrue(SpotifyLoginTransport.isAllowedRequest("POST", "https://accounts.spotify.com/login/password"))
        assertTrue(SpotifyLoginTransport.isAllowedRequest("POST", "https://accounts.spotify.com/api/login"))
        assertTrue(SpotifyLoginTransport.isAllowedRequest("POST", "https://accounts.spotify.com/v2/api/login"))
        assertFalse(SpotifyLoginTransport.isAllowedRequest("GET", "https://accounts.spotify.com/api/login"))
        assertFalse(SpotifyLoginTransport.isAllowedRequest("POST", "https://evil.example.com/api/login"))
        assertFalse(SpotifyLoginTransport.isAllowedRequest("POST", "http://accounts.spotify.com/api/login"))
        assertFalse(SpotifyLoginTransport.isAllowedRequest("POST", "https://accounts.spotify.com:8443/api/login"))
        assertFalse(SpotifyLoginTransport.isAllowedRequest("POST", "https://accounts.spotify.com/logout"))
    }

    @Test
    fun parsesYouTubeIdentityMetadataFromYtCfg() {
        val stateJson = """"{\"loggedIn\":true,\"pageId\":\"123\",\"dataSyncId\":\"abc||\",\"authUser\":\"0\",\"visitorData\":\"vd\",\"clientVersion\":\"1.2026\"}""""
        val parsed = PwaAuthBrowserHelper.parseYouTubeIdentity("SAPISID=xyz; other=1", stateJson)
        assertNotNull(parsed)
        assertTrue(parsed!!.contains("\"pageId\":\"123\""))
        assertTrue(parsed.contains("\"dataSyncId\":\"abc||\""))
        assertNull(PwaAuthBrowserHelper.parseYouTubeIdentity("CONSENT=yes", stateJson))
        assertNull(PwaAuthBrowserHelper.parseYouTubeIdentity("SAPISID=xyz", """{"loggedIn":false}"""))
    }
}
