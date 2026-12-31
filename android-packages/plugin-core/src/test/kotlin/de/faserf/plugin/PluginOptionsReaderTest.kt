// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginOptionsReaderTest {
    private val manifest = PluginYamlParser.parseManifest(
        """
        slug: test-plugin
        name: Test Plugin
        version: "1.0.0"
        schema_version: "2.1"
        options:
          enabled: true
          timeout_sec: 15
          mode: fast
          endpoint: "https://example.test/"
          tags: "alpha, beta"
        schema:
          enabled: bool
          timeout_sec: int(5,60)
          ratio: float(0.0,1.0)?
          mode: list(fast|balanced|deep)
          endpoint: url
          tags: str?
          api_token: password?
        secrets:
          - api_token
        """.trimIndent(),
    )

    @Test
    fun coercesTypesAndEnforcesSchemaBoundsAndChoices() {
        val reader = manifest.optionsReader(
            options = mapOf(
                "enabled" to "false",
                "timeout_sec" to "120",
                "ratio" to "2.5",
                "mode" to "invalid",
                "endpoint" to "https://api.example.test///",
                "tags" to "one, two , , three",
            ),
            secrets = mapOf("api_token" to "  s3cr3t  "),
        )

        assertFalse(reader.bool("enabled", default = true))
        assertEquals(60, reader.int("timeout_sec", default = 10))
        assertEquals(1.0, reader.float("ratio", default = 0.2), 1e-6)
        assertEquals("fast", reader.choice("mode", default = "fast"))
        assertEquals("https://api.example.test", reader.urlOrNull("endpoint"))
        assertEquals(listOf("one", "two", "three"), reader.stringList("tags"))
        assertEquals("s3cr3t", reader.secretOrNull("api_token"))
    }

    @Test
    fun rejectsNonHttpUrlsAndHandlesMissingValues() {
        val reader = manifest.optionsReader(
            options = mapOf("endpoint" to "javascript:alert(1)"),
        )
        assertNull(reader.urlOrNull("endpoint"))
        assertEquals("https://fallback.test", reader.url("endpoint", "https://fallback.test"))
        assertNull(reader.secretOrNull("api_token"))
    }

    @Test
    fun toTypedJsonNormalizesValuesAndHidesSecretsByDefault() {
        val reader = manifest.optionsReader(
            options = mapOf(
                "enabled" to "yes",
                "timeout_sec" to 2,
                "mode" to "DEEP",
                "endpoint" to "https://host.test/",
            ),
            secrets = mapOf("api_token" to "tok"),
        )

        val publicJson = reader.toTypedJson(includeSecrets = false)
        assertTrue(publicJson.getBoolean("enabled"))
        assertEquals(5, publicJson.getInt("timeout_sec"))
        assertEquals("deep", publicJson.getString("mode"))
        assertEquals("https://host.test", publicJson.getString("endpoint"))
        assertFalse(publicJson.has("api_token"))

        val fullJson = reader.toTypedJson(includeSecrets = true)
        assertEquals("tok", fullJson.getString("api_token"))
    }

    @Test
    fun rhinoSandboxExposesTypedOptionsHelper() {
        val sandbox = RhinoPluginSandbox()
        val js = """
            function onSettingsChanged(ctx) {
              return {
                flag: options.bool(ctx, 'flag', false),
                count: options.num(ctx, 'count', 10, 1, 20),
                endpoint: options.url(ctx, 'endpoint', ''),
                items: options.list(ctx, 'items', [])
              };
            }
        """.trimIndent()
        val ctx = JSONObject().put(
            "options",
            JSONObject()
                .put("flag", "true")
                .put("count", "99")
                .put("endpoint", "https://svc.test/")
                .put("items", "a, b"),
        )
        val result = sandbox.invokeFunction(manifest, js, "onSettingsChanged", listOf(ctx)).getOrThrow()
        assertTrue(result.getBoolean("flag"))
        assertEquals(20, result.getInt("count"))
        assertEquals("https://svc.test", result.getString("endpoint"))
        assertEquals("[\"a\",\"b\"]", result.getJSONArray("items").toString())
    }
}
