// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RhinoPluginSandboxTest {
    private val manifest = PluginManifest(
        slug = "demo-news",
        name = "Demo News",
        version = "1.0.0",
        allowedDomains = listOf("api.example.com"),
    )

    @Test
    fun `executes normal JS plugin hooks with allowlisted fetch and scoped storage`() {
        val fakeHttp = object : PluginHttpClient {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: String?,
                timeoutMs: Long,
                allowPrivateNetwork: Boolean,
            ) = PluginHttpResponse(
                statusCode = 200,
                body = """{"headline":"Hello Fleet"}""",
            )
        }
        val sandbox = RhinoPluginSandbox(httpClient = fakeHttp)
        val storage = InMemoryPluginScopedStorage()
        val script = """
            function homeShelves(ctx) {
                var resp = http.fetch("https://api.example.com/news", JSON.stringify({ method: "GET" }));
                var data = JSON.parse(resp.body);
                storage.set("last_headline", data.headline);
                return {
                    title: ctx.shelfTitle,
                    status: resp.status,
                    headline: data.headline,
                    cached: storage.get("last_headline")
                };
            }
            function search(query, ctx) {
                return { query: query, hit: storage.get("last_headline") };
            }
            function executeAction(actionId, params, ctx) {
                return { action: actionId, target: params.target, ok: true };
            }
            function healthCheck(ctx) {
                return { status: "healthy", cached: storage.get("last_headline") };
            }
        """.trimIndent()

        val shelves = sandbox.homeShelves(
            manifest,
            script,
            storage,
            JSONObject().put("shelfTitle", "Top Stories"),
        ).getOrThrow()
        assertEquals("Top Stories", shelves.getString("title"))
        assertEquals(200, shelves.getInt("status"))
        assertEquals("Hello Fleet", shelves.getString("headline"))
        assertEquals("Hello Fleet", storage.get("last_headline"))

        val searchRes = sandbox.search(manifest, script, "fleet", storage).getOrThrow()
        assertEquals("fleet", searchRes.getString("query"))
        assertEquals("Hello Fleet", searchRes.getString("hit"))

        val actionRes = sandbox.executeAction(
            manifest,
            script,
            "refresh",
            JSONObject().put("target", "feed-1"),
            storage,
        ).getOrThrow()
        assertEquals("refresh", actionRes.getString("action"))
        assertEquals("feed-1", actionRes.getString("target"))
        assertTrue(actionRes.getBoolean("ok"))

        val healthRes = sandbox.healthCheck(manifest, script, storage).getOrThrow()
        assertEquals("healthy", healthRes.getString("status"))
    }

    @Test
    fun `blocks java reflection and class access inside Rhino`() {
        val sandbox = RhinoPluginSandbox()
        val storage = InMemoryPluginScopedStorage()

        val probes = listOf(
            "function homeShelves() { return { x: typeof Packages }; }",
            "function homeShelves() { return { x: java.lang.System.getProperty('user.home') }; }",
            "function homeShelves() { return { x: Packages.java.lang.Runtime.getRuntime() }; }",
            "function homeShelves() { var k = 'ja' + 'va'; return { x: this[k].lang.System }; }",
            "function homeShelves() { return { x: javax.crypto.Cipher }; }",
            "function homeShelves() { return { x: kotlin.Unit }; }",
            "function homeShelves() { return { x: android.os.Build }; }",
            "function homeShelves() { return { x: sun.misc.Unsafe }; }",
            "function homeShelves() { return { x: ({}).getClass() }; }",
        )

        // Probe 0 checks Packages is completely absent (undefined)
        val typeofRes = sandbox.homeShelves(manifest, probes[0], storage).getOrThrow()
        assertEquals("undefined", typeofRes.getString("x"))

        // All remaining probes must fail inside the sandbox
        probes.drop(1).forEach { code ->
            val res = sandbox.homeShelves(manifest, code, storage)
            assertTrue("Expected failure for probe: $code", res.isFailure)
        }
    }

    @Test
    fun `terminates infinite loop via instruction quota even inside catch block`() {
        val sandbox = RhinoPluginSandbox(
            limits = RhinoSandboxLimits(maxInstructions = 50_000L, timeoutMs = 5_000L),
        )
        val script = """
            function homeShelves() {
                try {
                    while (true) {}
                } catch (e) {
                    return { escaped: true };
                }
            }
        """.trimIndent()
        val res = sandbox.homeShelves(manifest, script, InMemoryPluginScopedStorage())
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull() is PluginSecurityException)
        assertTrue(res.exceptionOrNull()!!.message!!.contains("quota", ignoreCase = true))
    }

    @Test
    fun `terminates slow execution via wall clock timeout`() {
        val sandbox = RhinoPluginSandbox(
            limits = RhinoSandboxLimits(maxInstructions = Long.MAX_VALUE / 2, timeoutMs = 50L),
        )
        val script = """
            function homeShelves() {
                var i = 0;
                while (true) { i++; }
            }
        """.trimIndent()
        val res = sandbox.homeShelves(manifest, script, InMemoryPluginScopedStorage())
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull() is PluginSecurityException)
        assertTrue(res.exceptionOrNull()!!.message!!.contains("timeout", ignoreCase = true))
    }

    @Test
    fun `blocks non-allowlisted HTTP hosts and cloud metadata endpoints`() {
        var called = false
        val trackingHttp = object : PluginHttpClient {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: String?,
                timeoutMs: Long,
                allowPrivateNetwork: Boolean,
            ): PluginHttpResponse {
                called = true
                return PluginHttpResponse(200, "{}")
            }
        }
        val wildcardManifest = manifest.copy(allowedDomains = listOf("api.example.com", "169.254.169.254", "*"))
        val sandbox = RhinoPluginSandbox(httpClient = trackingHttp)

        val blockedHost = """
            function homeShelves() {
                return http.fetch("https://evil.example.net/steal");
            }
        """.trimIndent()
        val r1 = sandbox.homeShelves(manifest, blockedHost, InMemoryPluginScopedStorage())
        assertTrue(r1.isFailure)
        assertTrue(r1.exceptionOrNull() is PluginSecurityException)

        val blockedMetadata = """
            function homeShelves() {
                return http.fetch("http://169.254.169.254/latest/meta-data/");
            }
        """.trimIndent()
        val r2 = sandbox.homeShelves(wildcardManifest, blockedMetadata, InMemoryPluginScopedStorage())
        assertTrue(r2.isFailure)
        assertTrue(r2.exceptionOrNull() is PluginSecurityException)
        assertFalse(called)
    }
}
