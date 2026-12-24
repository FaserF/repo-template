// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeNano(
    private val available: Boolean,
    private val reply: String = "Nano summary",
    private val failure: Throwable? = null,
) : OnDeviceNanoAdapter {
    var calls = 0
    override fun isAvailable(): Boolean = available
    override suspend fun generate(request: AiSummaryRequest): Result<String> {
        calls++
        return if (failure != null) Result.failure(failure) else Result.success(reply)
    }
}

private class FakeOmniRoute(
    private val configured: Boolean,
    private val reply: String = "Cloud summary",
) : OmniRouteFallbackAdapter {
    var calls = 0
    override fun isConfigured(): Boolean = configured
    override suspend fun generate(request: AiSummaryRequest): Result<String> {
        calls++
        return Result.success(reply)
    }
}

class PixelAiCoreTest {
    @Test
    fun prefersOnDeviceNanoAndNeverCallsOmniRoute() = runTest {
        val nano = FakeNano(available = true)
        val cloud = FakeOmniRoute(configured = true)
        val engine = LocalAiEngine(
            nanoAdapter = nano,
            omniRouteAdapter = cloud,
            preferLocal = { true },
            omniRouteFallbackEnabled = { true },
        )
        val res = engine.summarize(AiSummaryRequest("Morning brief", listOf("Train +5m")))
        assertEquals(AiExecutionTier.ON_DEVICE_AICORE_NANO, res.tier)
        assertEquals("Nano summary", res.text)
        assertEquals(1, nano.calls)
        assertEquals(0, cloud.calls)
    }

    @Test
    fun usesHeuristicWhenNanoUnavailableAndFallbackDisabled() = runTest {
        val nano = FakeNano(available = false)
        val cloud = FakeOmniRoute(configured = true)
        val engine = LocalAiEngine(
            nanoAdapter = nano,
            omniRouteAdapter = cloud,
            preferLocal = { true },
            omniRouteFallbackEnabled = { false },
        )
        val res = engine.summarize(AiSummaryRequest("Brief", listOf("Line S1 +3m", "Rain at 18:00")))
        assertEquals(AiExecutionTier.ON_DEVICE_HEURISTIC, res.tier)
        assertTrue(res.text.contains("Line S1 +3m"))
        assertEquals(0, cloud.calls)
    }

    @Test
    fun fallsBackToOmniRouteOnlyWhenEnabledAndNanoUnavailable() = runTest {
        val nano = FakeNano(available = false)
        val cloud = FakeOmniRoute(configured = true)
        val engine = LocalAiEngine(
            nanoAdapter = nano,
            omniRouteAdapter = cloud,
            preferLocal = { true },
            omniRouteFallbackEnabled = { true },
        )
        val res = engine.summarize(AiSummaryRequest("Brief", listOf("Alert")))
        assertEquals(AiExecutionTier.OMNIROUTE_FALLBACK, res.tier)
        assertEquals("Cloud summary", res.text)
        assertEquals(1, cloud.calls)
        assertFalse(res.text.isBlank())
    }

    @Test
    fun fallsBackToOmniRouteWhenNanoAvailableButFails() = runTest {
        val nano = FakeNano(available = true, failure = UnsupportedOperationException("not bound"))
        val cloud = FakeOmniRoute(configured = true, reply = "Fallback summary")
        val engine = LocalAiEngine(
            nanoAdapter = nano,
            omniRouteAdapter = cloud,
            preferLocal = { true },
            omniRouteFallbackEnabled = { true },
        )
        val res = engine.summarize(AiSummaryRequest("Brief", listOf("Alert")))
        assertEquals(AiExecutionTier.OMNIROUTE_FALLBACK, res.tier)
        assertEquals("Fallback summary", res.text)
        assertEquals(1, nano.calls)
        assertEquals(1, cloud.calls)
    }

    @Test
    fun launchSystemAssistActionExists() {
        assertTrue(GeminiLaunchAction.entries.contains(GeminiLaunchAction.LAUNCH_SYSTEM_ASSIST))
    }
}
