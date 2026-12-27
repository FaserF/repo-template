// SPDX-License-Identifier: MIT
package de.faserf.plugin

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.zip.ZipFile

class SandboxedRuntimeAndAiStudioTest {
    private val manifest = PluginManifest(
        slug = "weather-shelf",
        name = "Weather Shelf",
        version = "1.0.0",
        allowedDomains = listOf("api.example.com", "*.cdn.example.org"),
    )

    @Test
    fun `sandbox blocks dangerous constructs and enforces domain allowlist`() = runTest {
        assertTrue(SandboxedPluginRuntime.isDomainAllowed("https://api.example.com/v1/feed", manifest.allowedDomains))
        assertTrue(SandboxedPluginRuntime.isDomainAllowed("https://img.cdn.example.org/a.png", manifest.allowedDomains))
        assertFalse(SandboxedPluginRuntime.isDomainAllowed("https://evil.example.net/steal", manifest.allowedDomains))
        assertFalse(SandboxedPluginRuntime.isDomainAllowed("file:///etc/passwd", manifest.allowedDomains))
        assertFalse(SandboxedPluginRuntime.isDomainAllowed("https://user:pass@api.example.com/v1", manifest.allowedDomains))

        val runtime = SandboxedPluginRuntime()
        val evalResult = runtime.executeHook(manifest, "eval('1+1')", PluginHook.ON_HOME_SHELVES)
        assertTrue(evalResult.isFailure)
        assertTrue(evalResult.exceptionOrNull() is PluginSecurityException)

        val fnResult = runtime.executeHook(manifest, "new Function('return 1')()", PluginHook.ON_ACTION)
        assertTrue(fnResult.isFailure)

        val reflectResult = runtime.executeHook(manifest, "Class.forName('java.lang.Runtime')", PluginHook.ON_SEARCH)
        assertTrue(reflectResult.isFailure)
    }

    @Test
    fun `sandbox executes declarative hook with allowlisted fetch and scoped storage`() = runTest {
        val fakeHttp = object : PluginHttpClient {
            override suspend fun fetch(
                url: String,
                method: String,
                headers: Map<String, String>,
                body: String?,
                timeoutMs: Long,
                allowPrivateNetwork: Boolean,
            ) = PluginHttpResponse(200, """{"ok":true}""")
        }
        val runtime = SandboxedPluginRuntime(httpClient = fakeHttp)
        val source = """
            /* HOOKS_JSON */
            {
              "onHomeShelves": {
                "storage_set": {"last_sync": "2026-12-23"},
                "fetch": {"url": "https://api.example.com/data", "method": "GET"}
              }
            }
        """.trimIndent()
        val res = runtime.executeHook(manifest, source, PluginHook.ON_HOME_SHELVES, JSONObject().put("user", "u1"))
        assertTrue(res.isSuccess)
        assertEquals(200, res.getOrThrow().getInt("fetch_status"))
        assertEquals("2026-12-23", runtime.storageFor("weather-shelf").get("last_sync"))

        val blocked = runtime.executeHook(
            manifest,
            """/* HOOKS_JSON */ {"onAction":{"fetch":{"url":"https://blocked.invalid/x"}}}""",
            PluginHook.ON_ACTION,
        )
        assertTrue(blocked.isFailure)
    }

    @Test
    fun `ai studio personalizes, generates validated bundle, and exports zip`() = runTest {
        val server = MockWebServer()
        val personalizeContent = JSONObject()
            .put("slug", "weather-shelf")
            .put("title_override", "Forecast")
            .put("accent_color_hex", "#FF8800")
            .toString()
        val generateContent = JSONObject()
            .put("slug", "release-radar")
            .put("config_yaml", "slug: release-radar\nname: Release Radar\nversion: 0.1.0\nbuiltin: true\nremovable: false\n")
            .put("plugin_js", """/* HOOKS_JSON */ {"onHomeShelves":{"title":"New Releases"}}""")
            .put("ui_json", """{"plugin_slug":"release-radar","title":"Radar","nodes":[{"type":"badge","text":"New"}]}""")
            .put("docs_md", "# Release Radar")
            .put("en_translations_yaml", "configuration: {}\n")
            .toString()

        server.enqueue(
            MockResponse().setBody(
                JSONObject().put(
                    "choices",
                    org.json.JSONArray().put(
                        JSONObject().put("message", JSONObject().put("content", "```json\n$personalizeContent\n```")),
                    ),
                ).toString(),
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                JSONObject().put(
                    "choices",
                    org.json.JSONArray().put(
                        JSONObject().put("message", JSONObject().put("content", generateContent)),
                    ),
                ).toString(),
            ),
        )
        server.start()
        val tmpZip = Files.createTempFile("plugin-bundle-", ".zip").toFile()
        try {
            val client = AiPluginStudioClient(
                AiStudioConfig(endpointUrl = server.url("/v1/chat/completions").toString(), apiKey = "k-test", model = "auto/coding"),
            )
            val override = client.personalizePlugin(manifest, prompt = "Make it orange and rename to Forecast")
            assertEquals("Forecast", override.titleOverride)
            assertEquals("#FF8800", override.accentColorHex)

            val bundle = client.generatePlugin("Create a release radar shelf", preferredSlug = "release-radar")
            assertEquals("release-radar", bundle.slug)
            // Must enforce non-builtin removable policy even if LLM tried to claim builtin: true!
            assertFalse(bundle.manifest.builtin)
            assertTrue(bundle.manifest.removable)

            client.exportBundleAsZip(bundle, tmpZip)
            ZipFile(tmpZip).use { zf ->
                val names = zf.entries().asSequence().map { it.name }.toSet()
                assertTrue("release-radar/config.yaml" in names)
                assertTrue("release-radar/plugin.js" in names)
                assertTrue("release-radar/ui.json" in names)
                assertTrue("release-radar/DOCS.md" in names)
                assertTrue("release-radar/translations/en.yaml" in names)
            }
        } finally {
            tmpZip.delete()
            server.shutdown()
        }
    }
}
