// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginManifestAndYamlTest {
    @Test
    fun `parses official HA-style config yaml and validates options`() {
        val yaml = """
            slug: jellyfin
            name: "Jellyfin & Emby"
            version: "1.0.0"
            schema_version: "1.0"
            author: FaserF
            description: Multi-server cinema & music playback
            builtin: true
            removable: false
            engine: "native:cinema"
            capabilities:
              - home_shelves
              - cinema_source
              - search_provider
            permissions:
              - network
              - secrets
            allowed_domains:
              - "cinema.example.com"
            options:
              enabled: true
              default_player: libmpv
              max_items: 25
            schema:
              enabled: bool
              default_player: list(libmpv|external)
              max_items: int(1,100)
              server_url: url?
              api_key: password?
            secrets:
              - api_key
        """.trimIndent()

        val manifest = PluginYamlParser.parseManifest(yaml)
        assertEquals("jellyfin", manifest.slug)
        assertTrue(manifest.builtin)
        assertFalse(manifest.removable)
        assertTrue(manifest.isProtected)
        assertEquals(listOf(PluginCapability.HOME_SHELVES, PluginCapability.CINEMA_SOURCE, PluginCapability.SEARCH_PROVIDER), manifest.capabilities)
        assertEquals(listOf(PluginPermission.NETWORK, PluginPermission.SECRETS), manifest.permissions)
        assertEquals(setOf("api_key"), manifest.allSecretKeys())

        assertTrue(
            PluginYamlParser.validateOptions(
                manifest,
                mapOf("enabled" to true, "default_player" to "libmpv", "max_items" to 40, "server_url" to "https://cinema.example.com"),
            ).isEmpty(),
        )

        val errs = PluginYamlParser.validateOptions(
            manifest,
            mapOf("enabled" to "yes", "default_player" to "unknown", "max_items" to 250, "server_url" to "ftp://bad"),
        )
        assertEquals(4, errs.size)
        assertTrue(errs.any { it.field == "enabled" })
        assertTrue(errs.any { it.field == "default_player" })
        assertTrue(errs.any { it.field == "max_items" })
        assertTrue(errs.any { it.field == "server_url" })
    }

    @Test
    fun `parses translations, repository json, and audio extensions index`() {
        val tr = PluginYamlParser.parseTranslations(
            """
            configuration:
              server_url:
                name: "Server URL"
                description: Base HTTPS endpoint
            """.trimIndent(),
            locale = "en",
        )
        assertEquals("Server URL", tr["configuration.server_url.name"])

        val repo = PluginYamlParser.parseRepositoryIndex(
            """{
              "name":"Official Plugins",
              "url":"https://github.com/FaserF/smarthome-launcher",
              "maintainer":"FaserF",
              "schema_version":"1.0",
              "channels":["stable","edge"],
              "audio_extensions_index":"audio-extensions/index.json",
              "plugins":[{"slug":"seerr","name":"Seerr","version":"1.0.0","builtin":true,"removable":false,"engine":"native:seerr","capabilities":["request_provider"]}]
            }""",
        )
        assertEquals("Official Plugins", repo.name)
        assertEquals(1, repo.plugins.size)
        assertTrue(repo.plugins[0].builtin)
        assertFalse(repo.plugins[0].removable)

        val ext = PluginYamlParser.parseAudioExtensionCatalog(
            """{"extensions":[{"id":"radio-plus","name":"Radio Plus","version":"2.0.0","capabilities":["radio"],"verified":true}]}""",
        )
        assertEquals(1, ext.size)
        assertEquals("radio-plus", ext[0].id)
        assertTrue(ext[0].verified)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects tab indentation in yaml`() {
        PluginYamlParser.parseManifest("slug: bad\n\tversion: 1.0.0")
    }
}
