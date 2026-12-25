// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class GoogleAiAndGeminiBridgeTest {
    @Test
    fun buildsGoogleAiSearchUrlWithQueryUdmAndLocale() {
        val url = GoogleAiSearchLauncher.buildGoogleAiSearchUrl("wetter münchen?", Locale.GERMANY)
        assertTrue(url.startsWith("https://www.google.com/search?"))
        assertTrue("udm=50" in url)
        assertTrue("aep=1" in url)
        assertTrue("hl=de" in url)
        assertTrue("gl=DE" in url)
        assertTrue("q=wetter+m%C3%BCnchen%3F" in url)
    }

    @Test
    fun buildsEmptyQueryGoogleAiUrlWithoutQParam() {
        val url = GoogleAiSearchLauncher.buildGoogleAiSearchUrl("   ", Locale.US)
        assertFalse("q=" in url)
        assertTrue("udm=50" in url)
        assertTrue("hl=en" in url)
        assertTrue("gl=US" in url)
    }

    @Test
    fun preferredBrowserExcludesGoogleApp() {
        assertNull(GoogleAiSearchLauncher.preferredBrowser(listOf(GeminiAppBridge.GOOGLE_APP_PACKAGE, "android")))
        assertEquals(
            "com.android.chrome",
            GoogleAiSearchLauncher.preferredBrowser(
                listOf(GeminiAppBridge.GOOGLE_APP_PACKAGE, "org.mozilla.firefox", "com.android.chrome"),
            ),
        )
        assertEquals(
            "com.brave.browser",
            GoogleAiSearchLauncher.preferredBrowser(listOf("com.brave.browser", "com.example.browser")),
        )
    }
}
