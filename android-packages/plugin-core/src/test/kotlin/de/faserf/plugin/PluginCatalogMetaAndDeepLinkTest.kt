// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginCatalogMetaAndDeepLinkTest {
    @Test
    fun `rejects legacy schema_version 1_0 and 2_0`() {
        assertThrows(IllegalArgumentException::class.java) {
            PluginYamlParser.parseManifest(
                """
                slug: legacy
                version: "1.0.0"
                schema_version: "1.0"
                """.trimIndent(),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            PluginYamlParser.parseManifest(
                """
                slug: oldv2
                version: "2.0.0"
                schema_version: "2.0"
                """.trimIndent(),
            )
        }
    }

    @Test
    fun `parses changelog cache and builds canonical v2 urls`() {
        val parsed = PluginChangelogCache.parse(
            """
            {
              "schema_version": "2.1",
              "plugins": {
                "homeassistant": {
                  "updated_at": "2026-12-26",
                  "commit_count": 3,
                  "store_url": "https://faserf.github.io/Cevlon/store/homeassistant/",
                  "changelog": [{"date":"2026-12-26","sha":"abc1234","short_sha":"abc1234","subject":"feat: store","type":"feat"}]
                }
              }
            }
            """.trimIndent(),
        )
        val ha = parsed.getValue("homeassistant")
        assertEquals("2026-12-26", ha.updatedAt)
        assertEquals(ha.storeUrl, ha.docsUrl)
        assertEquals(1, ha.changelog.size)
        val fallback = PluginChangelogCache.fallbackFor("seerr")
        assertEquals(fallback.storeUrl, fallback.docsUrl)
        assertTrue(fallback.myUrl.contains("?redirect=plugin&slug=seerr"))
    }

    @Test
    fun `parses and builds canonical plugin store deep links incl install_repo`() {
        val detail = PluginStoreDeepLink.parse("faserf-app://store/plugin/homeassistant")
        assertEquals(PluginStoreTarget.PluginDetail("homeassistant"), detail)
        assertEquals("faserf-app://store/plugin/homeassistant", PluginStoreDeepLink.buildAppLink(detail!!))

        val install = PluginStoreDeepLink.parse("faserf-app://store/install-repo?url=https%3A%2F%2Fgithub.com%2Fexample%2Fmy-plugin")
        assertEquals(PluginStoreTarget.InstallRepo("https://github.com/example/my-plugin"), install)
        assertEquals("https://github.com/owner/repo", PluginStoreDeepLink.normalizeGitHubRepoUrl("owner/repo"))
        assertTrue(PluginStoreDeepLink.buildMyUrl(install!!).contains("redirect=install_repo"))
        assertEquals(PluginStoreTarget.AudioExtension("spotify-bridge"), PluginStoreDeepLink.parse("web+smarthome://store/audio/spotify-bridge"))
    }
}
