// SPDX-License-Identifier: MIT
package de.faserf.aitransport

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OmniRouteClientTest {

    @Test
    fun `adaptive refresh gate matches all canonical omniroute spec vectors`() {
        val specFile = File("../../shared/ai-spec/omniroute-spec.json")
        assertTrue("Expected canonical spec at ${specFile.path}", specFile.exists())
        val spec = JSONObject(specFile.readText(Charsets.UTF_8))

        val rolesJson = spec.getJSONObject("cascadeRoles")
        for (role in OmniRouteCascadeRole.entries) {
            val arr = rolesJson.getJSONArray(role.wireValue)
            val expected = (0 until arr.length()).map { arr.getString(it) }
            assertEquals("Cascade mismatch for ${role.wireValue}", expected, role.defaultModels)
        }

        val vectors = spec.getJSONArray("testVectors")
        val adaptive = (0 until vectors.length())
            .map { vectors.getJSONObject(it) }
            .first { it.getString("id") == "adaptive_refresh_decisions" }
        val cases = adaptive.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val input = AdaptiveRefreshInput(
                username = c.getString("username"),
                isHidden = c.getBoolean("isHidden"),
                isDisabled = c.getBoolean("isDisabled"),
                lastActivityDaysAgo = if (c.isNull("lastActivityDaysAgo")) null else c.getDouble("lastActivityDaysAgo"),
                lastFeatureAccessDaysAgo = if (c.isNull("lastFeatureAccessDaysAgo")) null else c.getDouble("lastFeatureAccessDaysAgo"),
                hasCache = c.getBoolean("hasCache"),
                cacheAgeHours = if (c.isNull("cacheAgeHours")) null else c.getDouble("cacheAgeHours"),
                watchedItemsDelta = c.getInt("watchedItemsDelta"),
                dismissalsDelta = c.getInt("dismissalsDelta"),
                profileHashChanged = c.getBoolean("profileHashChanged"),
            )
            val decision = ActivityAdaptiveRefreshGate.evaluate(input)
            val name = c.getString("name")
            assertEquals("Decision mismatch for $name", c.getString("expectedDecision"), decision.kind.wireValue)
            assertEquals("Tier mismatch for $name", c.getString("expectedTier"), decision.tier.wireValue)
        }
    }

    @Test
    fun `llm json extractor strips think tags fences and extracts balanced json and choices`() {
        val raw = "<think>internal {\"fake\":1}</think>\n```json\nHere is result: {\"a\": [1, 2], \"b\": \"text } brace \\\"quoted\\\"\"}\ntrailing\n```"
        assertEquals(
            """{"a": [1, 2], "b": "text } brace \"quoted\""}""",
            LlmJsonExtractor.extractBalancedJson(raw),
        )
        assertEquals("clean", LlmJsonExtractor.stripThinkTags("<THINK>secret</THINK> clean"))
        assertEquals("prefix", LlmJsonExtractor.stripThinkTags("prefix <think>truncated"))
        assertNull(LlmJsonExtractor.extractBalancedJson("no json here"))

        val stringChoice = JSONObject("""{"message":{"content":"<think>x</think>{\"ok\":true}"}}""")
        assertEquals("""{"ok":true}""", LlmJsonExtractor.extractContentFromChoiceJson(stringChoice))

        val arrayChoice = JSONObject(
            """{"message":{"content":[{"type":"image_url","url":"https://example.com"},{"type":"text","text":"line 1"},{"type":"text","text":"line 2"}]}}""",
        )
        assertEquals("line 1\nline 2", LlmJsonExtractor.extractContentFromChoiceJson(arrayChoice))

        val reasoningChoice = JSONObject("""{"message":{"content":"","reasoning_content":"from reasoning"}}""")
        assertEquals("from reasoning", LlmJsonExtractor.extractContentFromChoiceJson(reasoningChoice))

        val legacyChoice = JSONObject("""{"text":"legacy completion"}""")
        assertEquals("legacy completion", LlmJsonExtractor.extractContentFromChoiceJson(legacyChoice))
    }

    @Test
    fun `disk coalescing cache handles ttl lru utf8 disk persistence and inflight coalescing`() = runTest {
        var nowMs = 1_000_000L
        val dir = Files.createTempDirectory("ai-cache-test").toFile()
        try {
            val file = File(dir, "cache.json")
            val cache = DiskCoalescingAiCache(
                cacheFile = file,
                defaultTtlSeconds = 60L,
                maxEntries = 2,
                clockMs = { nowMs },
            )
            cache.put("k1", "v1-ümlaut")
            cache.put("k2", "v2")
            assertEquals("v1-ümlaut", cache.get("k1")) // k1 becomes MRU; k2 is LRU
            cache.put("k3", "v3")
            assertNull(cache.get("k2")) // evicted
            assertEquals("v1-ümlaut", cache.get("k1"))
            assertTrue(file.exists())

            // Reload from disk with UTF-8 preserved.
            val reloaded = DiskCoalescingAiCache(cacheFile = file, defaultTtlSeconds = 60L, maxEntries = 2, clockMs = { nowMs })
            assertEquals("v1-ümlaut", reloaded.get("k1"))
            assertEquals("v3", reloaded.get("k3"))

            // TTL expiration.
            nowMs += 61_000L
            assertNull(reloaded.get("k1"))

            // Corrupt file recovers gracefully without throwing.
            file.writeText("{not valid json", StandardCharsets.UTF_8)
            val recovered = DiskCoalescingAiCache(cacheFile = file, clockMs = { nowMs })
            assertEquals(0, recovered.size())

            // In-flight coalescing executes loader exactly once.
            val calls = AtomicInteger(0)
            val memCache = DiskCoalescingAiCache(clockMs = { nowMs })
            val results = (1..5).map {
                async {
                    memCache.getOrCompute("shared") {
                        calls.incrementAndGet()
                        delay(30L)
                        "computed"
                    }
                }
            }.awaitAll()
            assertEquals(1, calls.get())
            assertTrue(results.all { it == "computed" })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `omniroute client retries with retry-after negotiates params drops temp and cascades`() = runTest {
        MockWebServer().use { server ->
            val sleeps = mutableListOf<Long>()
            // 1) First call on auto/fast: 429 with Retry-After: 1
            server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "1").setBody("rate limit"))
            // 2) Second attempt: 400 requesting max_completion_tokens
            server.enqueue(
                MockResponse()
                    .setResponseCode(400)
                    .setBody("""{"error":"Unsupported parameter 'max_tokens'. Use 'max_completion_tokens' instead."}"""),
            )
            // 3) Third attempt: 400 rejecting temperature for reasoning model
            server.enqueue(
                MockResponse()
                    .setResponseCode(400)
                    .setBody("""{"error":"temperature is not supported for reasoning models"}"""),
            )
            // 4) Fourth attempt: 503 on auto/fast after negotiation (triggers fallback on next model? Wait: retry exhausted -> cascade!)
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"content":"<think>t</think>ok-1"}}]}"""))
            // 5) Second complete call should reuse cached max_completion_tokens and dropped temperature immediately!
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"content":"```json\n{\"v\":2}\n```"}}]}"""))
            server.start()

            val cache = DiskCoalescingAiCache()
            val client = OmniRouteClient(
                cache = cache,
                maxRetriesPerModel = 2,
                baseBackoffMs = 100L,
                maxBackoffMs = 5_000L,
                sleepMs = { sleeps.add(it) },
                jitterSample = { 0.0 },
            )
            val base = server.url("/v1").toString()
            val r1 = client.complete(
                OmniRouteChatRequest(
                    endpointUrl = base,
                    apiKey = "sk-omni",
                    role = OmniRouteCascadeRole.FAST,
                    userPrompt = "Ping",
                    temperature = 0.7,
                    maxTokens = 128,
                    sessionSource = "test-suite",
                    cacheStrategy = "prefer-cache",
                    useCache = false,
                ),
            ).getOrThrow()
            assertEquals("ok-1", r1.content)
            assertEquals("auto/fast", r1.modelUsed)
            assertEquals(listOf(1000L), sleeps)

            // Verify headers & negotiated payload.
            val req1 = server.takeRequest()
            assertEquals("test-suite", req1.getHeader(OmniRouteClient.HEADER_SESSION_SOURCE))
            assertEquals("prefer-cache", req1.getHeader(OmniRouteClient.HEADER_CACHE_STRATEGY))
            server.takeRequest() // 400 max_tokens
            server.takeRequest() // 400 temperature
            val req4Body = JSONObject(server.takeRequest().body.readUtf8())
            assertTrue(req4Body.has("max_completion_tokens"))
            assertFalse(req4Body.has("max_tokens"))
            assertFalse(req4Body.has("temperature"))

            // Next call on same endpoint|model uses cached negotiation on the very first request.
            val r2 = client.complete(
                OmniRouteChatRequest(
                    endpointUrl = base,
                    apiKey = "sk-omni",
                    role = OmniRouteCascadeRole.FAST,
                    userPrompt = "JSON please",
                    temperature = 0.7,
                    maxTokens = 64,
                    stripMarkdownFences = true,
                    useCache = true,
                ),
            ).getOrThrow()
            assertEquals("""{"v":2}""", r2.content)
            assertFalse(r2.fromCache)
            val req5Body = JSONObject(server.takeRequest().body.readUtf8())
            assertTrue(req5Body.has("max_completion_tokens"))
            assertFalse(req5Body.has("temperature"))

            // Repeating identical cached call hits DiskCoalescingAiCache with no HTTP request.
            val r2Cached = client.complete(
                OmniRouteChatRequest(
                    endpointUrl = base,
                    apiKey = "sk-omni",
                    role = OmniRouteCascadeRole.FAST,
                    userPrompt = "JSON please",
                    temperature = 0.7,
                    maxTokens = 64,
                    stripMarkdownFences = true,
                    useCache = true,
                ),
            ).getOrThrow()
            assertTrue(r2Cached.fromCache)
            assertEquals("""{"v":2}""", r2Cached.content)
            assertEquals(5, server.requestCount)
        }
    }

    @Test
    fun `omniroute client falls back across cascade and opens circuit breaker after 5 failures`() = runTest {
        MockWebServer().use { server ->
            var nowMs = 10_000L
            // Cascade fallback test: model 1 fails with 502, model 2 succeeds.
            server.enqueue(MockResponse().setResponseCode(502).setBody("bad gateway"))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"content":"fallback-ok"}}]}"""))

            // 5 consecutive single-model failures open the breaker.
            repeat(5) {
                server.enqueue(MockResponse().setResponseCode(503).setBody("down"))
            }
            // Recovery request after 30-min cooldown.
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"content":"recovered"}}]}"""))
            server.start()

            val client = OmniRouteClient(
                maxRetriesPerModel = 0,
                circuitFailureThreshold = 5,
                circuitCooldownMs = 1_800_000L,
                clockMs = { nowMs },
                sleepMs = {},
            )
            val base = server.url("/v1").toString()

            val fallbackRes = client.complete(
                OmniRouteChatRequest(
                    endpointUrl = base,
                    modelOverride = listOf("m1", "m2"),
                    userPrompt = "hi",
                    useCache = false,
                ),
            ).getOrThrow()
            assertEquals("fallback-ok", fallbackRes.content)
            assertEquals("m2", fallbackRes.modelUsed)

            val failingReq = OmniRouteChatRequest(
                endpointUrl = base,
                modelOverride = listOf("m1"),
                userPrompt = "hi",
                useCache = false,
            )
            repeat(5) {
                assertTrue(client.complete(failingReq).isFailure)
            }
            assertTrue(client.isCircuitOpen(base))

            // 6th call fails immediately without hitting MockWebServer.
            val beforeCount = server.requestCount
            val openResult = client.complete(failingReq)
            assertTrue(openResult.exceptionOrNull() is OmniRouteCircuitOpenException)
            assertNotNull(openResult.exceptionOrNull())
            assertEquals(beforeCount, server.requestCount)

            // After 30-min cooldown, circuit allows probe and recovers.
            nowMs += 1_800_001L
            assertFalse(client.isCircuitOpen(base))
            val recovered = client.complete(failingReq).getOrThrow()
            assertEquals("recovered", recovered.content)
        }
    }
}
