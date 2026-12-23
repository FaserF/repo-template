// SPDX-License-Identifier: MIT
package de.faserf.plugin

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class GitHubPluginRepoAndDslTest {
    @Test
    fun `normalizes github urls and computes permission escalation diff`() {
        val gh = GitHubPluginRepositoryClient.normalizeRepoUrl("https://github.com/acme/sample-plugins")
        assertEquals("https://raw.githubusercontent.com/acme/sample-plugins/main/repository.json", gh.repositoryJsonUrl)

        val tree = GitHubPluginRepositoryClient.normalizeRepoUrl("https://github.com/acme/mono/tree/dev/plugins")
        assertEquals("https://raw.githubusercontent.com/acme/mono/dev/plugins/repository.json", tree.repositoryJsonUrl)

        val current = PluginManifest(
            slug = "demo",
            name = "Demo",
            version = "1.0.0",
            permissions = listOf(PluginPermission.STORAGE),
            allowedDomains = listOf("api.example.com"),
        )
        val incoming = current.copy(
            version = "1.1.0",
            permissions = listOf(PluginPermission.STORAGE, PluginPermission.NETWORK),
            allowedDomains = listOf("api.example.com", "cdn.example.org"),
        )
        val diff = GitHubPluginRepositoryClient.computePermissionDiff(current, incoming)
        assertTrue(diff.hasEscalation)
        assertEquals(setOf(PluginPermission.NETWORK), diff.addedPermissions)
        assertEquals(setOf("cdn.example.org"), diff.addedDomains)
    }

    @Test
    fun `fetches remote repository package and verifies release zip with zip-slip guard`() = runTest {
        val server = MockWebServer()
        val goodZip = createZipBytes("demo/config.yaml" to "slug: demo\nversion: 1.0.0\n")
        val goodSha = GitHubPluginRepositoryClient.sha256Hex(goodZip)
        val evilZip = createZipBytes("../evil.txt" to "pwned")
        val evilSha = GitHubPluginRepositoryClient.sha256Hex(evilZip)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/repository.json" -> MockResponse().setBody(
                    """{"name":"Third Party","url":"https://example.com","plugins":[{"slug":"demo","name":"Demo","version":"1.0.0","path":"demo"}]}""",
                )
                "/demo/config.yaml" -> MockResponse().setBody(
                    "slug: demo\nname: Demo\nversion: 1.0.0\npermissions:\n  - network\nallowed_domains:\n  - api.example.com\n",
                )
                "/demo/ui.json" -> MockResponse().setBody(
                    """{"plugin_slug":"demo","title":"Demo UI","nodes":[{"type":"badge","text":"Live","tone":"accent"}]}""",
                )
                "/demo/plugin.js" -> MockResponse().setBody("""/* HOOKS_JSON */ {"onHomeShelves":{"title":"Demo"}}""")
                "/demo/DOCS.md" -> MockResponse().setBody("# Demo Docs")
                "/good.zip" -> MockResponse().setBody(Buffer().write(goodZip))
                "/evil.zip" -> MockResponse().setBody(Buffer().write(evilZip))
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        val target = Files.createTempDirectory("zip-test").toFile()
        try {
            val client = GitHubPluginRepositoryClient()
            val (repo, index) = client.fetchRepositoryIndex(server.url("/").toString())
            val pkg = client.fetchPluginPackage(repo, index.plugins.single())
            assertEquals("demo", pkg.manifest.slug)
            assertEquals("Demo UI", pkg.uiDocument?.title)
            assertEquals("# Demo Docs", pkg.docsMd)

            val ok = client.downloadAndVerifyZip(server.url("/good.zip").toString(), goodSha, target)
            assertEquals(listOf("demo/config.yaml"), ok.extractedFiles)

            var hashFailed = false
            try {
                client.downloadAndVerifyZip(server.url("/good.zip").toString(), "0".repeat(64), target)
            } catch (_: SecurityException) {
                hashFailed = true
            }
            assertTrue(hashFailed)

            var slipBlocked = false
            try {
                client.downloadAndVerifyZip(server.url("/evil.zip").toString(), evilSha, target)
            } catch (_: SecurityException) {
                slipBlocked = true
            }
            assertTrue(slipBlocked)
        } finally {
            target.deleteRecursively()
            server.shutdown()
        }
    }

    @Test
    fun `ui dsl codec round-trips all node types and validates theme colors`() {
        val doc = PluginUiDocument(
            pluginSlug = "demo",
            title = "Dashboard",
            theme = PluginThemeOverride(accentHex = "#33AAFF", cornerRadiusDp = 16),
            nodes = listOf(
                PluginUiNode.Shelf("Top Picks", listOf(PluginUiCard("c1", "Item 1", badge = "HD"))),
                PluginUiNode.CardGrid("Browse", 4, listOf(PluginUiCard("c2", "Item 2"))),
                PluginUiNode.StatRow(listOf(PluginUiStat("Items", "42", "+3"))),
                PluginUiNode.ActionRow(listOf(PluginUiAction("sync", "Sync", primary = true))),
                PluginUiNode.FormSection("Prefs", listOf(PluginUiFormField("limit", "Limit", PluginOptionType.INT, "10"))),
                PluginUiNode.Badge("Beta", "info"),
                PluginUiNode.MarkdownBlock("**Hello**"),
                PluginUiNode.ThemeOverride(PluginThemeOverride(surfaceHex = "#112233")),
            ),
        )
        val json = PluginUiDslCodec.toJson(doc)
        val decoded = PluginUiDslCodec.parse(json)
        assertEquals(8, decoded.nodes.size)
        assertTrue(PluginUiDslCodec.validate(decoded).isEmpty())

        val invalid = doc.copy(theme = PluginThemeOverride(accentHex = "not-a-hex"))
        assertFalse(PluginUiDslCodec.validate(invalid).isEmpty())
    }

    private fun createZipBytes(vararg files: Pair<String, String>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, content) in files) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}
