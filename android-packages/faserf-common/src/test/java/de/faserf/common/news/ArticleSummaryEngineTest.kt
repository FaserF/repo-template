// SPDX-License-Identifier: MIT
package de.faserf.common.news

import de.faserf.common.FaserfRuntimeConfig
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleSummaryEngineTest {
    @Test
    fun prefersOnDeviceNanoSummarizerWhenAvailable() = runBlocking {
        var called = false
        val result = ArticleSummaryEngine.summarize(
            cfg = FaserfRuntimeConfig(omniRouteUrl = "http://127.0.0.1:1", omniRouteApiKey = "test"),
            title = "Local AI Test",
            paragraphs = listOf("Pixel 10 Pro summarizes articles completely on device using Gemini Nano."),
            fallbackSummary = "",
            german = true,
            bulletCount = 2,
            onDeviceSummarizer = { prompt, contextLines ->
                called = true
                assertTrue(prompt.contains("exakt 2"))
                assertTrue(contextLines.isNotEmpty())
                "• Läuft komplett lokal auf dem Pixel 10 Pro\n• Keine Cloud nötig"
            },
            allowCloudFallback = false,
        )
        assertTrue(called)
        assertEquals(SummarySource.ON_DEVICE_NANO, result.source)
        assertTrue(result.text.contains("komplett lokal"))
    }

    @Test
    fun blocksCloudAndFallsBackToExtractiveWhenCloudDisabled() = runBlocking {
        val result = ArticleSummaryEngine.summarize(
            cfg = FaserfRuntimeConfig(omniRouteUrl = "http://127.0.0.1:1", omniRouteApiKey = "test"),
            title = "Offline News",
            paragraphs = listOf(
                "Gemini Nano summarizes messages locally without leaving the phone.",
                "Users can opt into cloud fallback explicitly in launcher settings.",
            ),
            fallbackSummary = "",
            german = false,
            bulletCount = 2,
            onDeviceSummarizer = { _, _ -> null },
            allowCloudFallback = false,
        )
        assertEquals(SummarySource.EXTRACTIVE_LOCAL, result.source)
        assertEquals(2, result.text.lines().count { it.startsWith("• ") })
    }

    @Test
    fun buildsExtractiveThreeBulletSummaryWhenOffline() = runBlocking {
        val paragraphs = listOf(
            "Android 17 introduces smoother predictive home gestures across third-party launchers. Developers can rely on native Shell Transitions without overriding animations.",
            "Users also gain better privacy controls and faster background app freezing for idle processes. Battery standby improves measurably in early testing.",
            "The update rolls out in staged waves starting early next year across Pixel devices.",
        )
        val result = ArticleSummaryEngine.summarize(
            cfg = null,
            title = "Android 17 predictive home gestures improve battery",
            paragraphs = paragraphs,
            fallbackSummary = "",
            german = false,
        )
        assertEquals(SummarySource.EXTRACTIVE_LOCAL, result.source)
        val bullets = result.text.lines().filter { it.startsWith("• ") }
        assertEquals(3, bullets.size)
    }

    @Test
    fun handlesShortFallbackSummaryCleanly() {
        val text = ArticleSummaryEngine.buildExtractiveBullets(
            title = "Wichtige Sicherheitsmeldung",
            paragraphs = emptyList(),
            fallbackSummary = "Ein kritisches Update schließt eine Sicherheitslücke in mehreren Browsern.",
            german = true,
        )
        assertTrue(text.startsWith("• "))
        assertTrue(text.contains("Sicherheitslücke"))
    }

    @Test
    fun returnsFailedWithMessageWhenNoContentExists() = runBlocking {
        val result = ArticleSummaryEngine.summarize(
            cfg = null,
            title = "",
            paragraphs = emptyList(),
            fallbackSummary = "",
            german = true,
        )
        assertEquals(SummarySource.FAILED, result.source)
        assertTrue(!result.errorMessage.isNullOrBlank())
    }
}
