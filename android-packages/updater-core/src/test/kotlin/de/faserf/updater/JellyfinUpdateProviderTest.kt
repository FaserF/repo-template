// SPDX-License-Identifier: MIT
package de.faserf.updater

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class JellyfinUpdateProviderTest {
    private lateinit var server: MockWebServer
    private val recordedPaths = mutableListOf<String>()

    @Before
    fun setUp() {
        recordedPaths.clear()
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                recordedPaths.add("${request.method} $path")
                return when {
                    path == "/Plugins" -> MockResponse().setBody(
                        """
                        [
                          {"Id":"11111111-2222-3333-4444-555555555555","Name":"Intro Skipper","Version":"0.1.9.0","Status":"Active"},
                          {"Id":"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee","Name":"StreamHub","Version":"1.2.3.0","Status":"Restart"},
                          {"Id":"99999999-8888-7777-6666-555555555555","Name":"Skip Me","Version":"1.0.0.0","Status":"Active"}
                        ]
                        """.trimIndent(),
                    )
                    path == "/Packages" -> MockResponse().setBody(
                        """
                        [
                          {
                            "guid":"11111111222233334444555555555555",
                            "name":"Intro Skipper",
                            "overview":"https://example.org/intro",
                            "versions":[
                              {"version":"0.1.10.0","changelog":"New fix","repositoryUrl":"https://example.org/repo.json","repositoryName":"Custom"}
                            ]
                          },
                          {"guid":"other","name":"StreamHub","versions":[{"version":"1.2.3.0"}]}
                        ]
                        """.trimIndent(),
                    )
                    path == "/System/Info" -> MockResponse().setBody("""{"Version":"10.10.3","ServerName":"Home JF"}""")
                    path == "/gh/latest" -> MockResponse().setBody("""{"tag_name":"v10.10.7","html_url":"https://github.com/jellyfin/jellyfin","body":"Notes"}""")
                    path.startsWith("/Packages/Installed/FailPlugin") && request.method == "POST" ->
                        MockResponse().setResponseCode(500).setBody("Repository unreachable")
                    path.startsWith("/Packages/Installed/") && request.method == "POST" -> MockResponse().setResponseCode(204)
                    path == "/System/Restart" && request.method == "POST" -> MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun checkInstallRestartAndHaExportSafety() = runTest {
        val base = server.url("").toString().trimEnd('/')
        var autoRestart = false
        val endpoint = JellyfinServerEndpoint("home", "Home JF", base, "secret-token")
        val dup = JellyfinServerEndpoint("dup", "Dup JF", "$base/", "secret-token")
        val provider = JellyfinUpdateProvider(
            http = OkHttpClient(),
            githubReleaseUrl = "$base/gh/latest",
        ) {
            JellyfinUpdateProviderConfig(
                servers = listOf(endpoint, dup),
                checkServerUpdate = true,
                autoRestartAfterUpdate = autoRestart,
                pluginExcludeGlobs = listOf("skip *"),
            )
        }

        val items = provider.checkUpdates(UpdateCheckContext())
        // 1 deduped server: Intro Skipper + StreamHub (Restart) + Server update
        assertEquals(3, items.size)
        val intro = items.first { it.title == "Intro Skipper" }
        assertEquals(UpdateCategoryIds.JELLYFIN, intro.categoryId)
        assertEquals("jellyfin", intro.origin)
        assertFalse(intro.isHomeAssistantOrigin())
        assertTrue(intro.hasUpdate)
        assertEquals(InstallPhase.AVAILABLE, intro.phase)

        val streamHub = items.first { it.title == "StreamHub" }
        assertEquals(InstallPhase.RESTART_REQUIRED, streamHub.phase)

        val srvItem = items.first { it.kind == UpdateTargetKind.JELLYFIN_SERVER }
        assertEquals("10.10.3", srvItem.installedVersion)
        assertEquals("10.10.7", srvItem.latestVersion)
        assertFalse(provider.installUpdate(srvItem).ok)

        recordedPaths.clear()
        val res = provider.installUpdate(intro)
        assertTrue(res.ok)
        val resData = JSONObject(res.dataJson)
        assertTrue(resData.optBoolean("restart_required"))
        assertFalse(resData.optBoolean("restarted"))
        assertTrue(recordedPaths.any { it.startsWith("POST /Packages/Installed/Intro%20Skipper") && it.contains("assemblyGuid=11111111-2222-3333-4444-555555555555") })
        assertFalse(recordedPaths.any { it == "POST /System/Restart" })

        val failRes = provider.installUpdate(intro.copy(metadata = intro.metadata + ("plugin_name" to "FailPlugin")))
        assertFalse(failRes.ok)
        assertTrue(failRes.error.orEmpty().contains("HTTP 500"))
        assertTrue(failRes.error.orEmpty().contains("Repository unreachable"))

        autoRestart = true
        val res2 = provider.installUpdate(intro, version = "0.1.10.0")
        assertTrue(res2.ok)
        assertTrue(JSONObject(res2.dataJson).optBoolean("restarted"))
        assertTrue(recordedPaths.any { it == "POST /System/Restart" })

        recordedPaths.clear()
        val restartRes = provider.executeProviderAction("restart_server", mapOf("server_id" to "home"))
        assertTrue(restartRes.ok)
        assertEquals(listOf("POST /System/Restart"), recordedPaths)
    }

    @Test
    fun normalizePluginSourceLabelCleansRedundantAndSlugNames() {
        assertEquals("Jellyfin", normalizePluginSourceLabel("Intro Skipper", "Intro Skipper"))
        assertEquals("Jellyfin", normalizePluginSourceLabel("Jellyfin Enhanced", "Jellyfin Enhanced Repo"))
        assertEquals("Jellyfin", normalizePluginSourceLabel("Ratings", "jellyfin-plugin-ratings"))
        assertEquals("Jellyfin", normalizePluginSourceLabel("Ratings", ""))
        assertEquals("Custom Repo", normalizePluginSourceLabel("Intro Skipper", "Custom Repo"))
    }

    @Test
    fun deriveJellyfinReleaseUrlSupportsSingleAndMultiSegmentTags() {
        assertEquals(
            "https://github.com/FaserF/jellyfin-streamhub/releases/tag/v1.4.15",
            deriveJellyfinReleaseUrl(
                overview = "",
                repoUrl = "https://raw.githubusercontent.com/FaserF/jellyfin-streamhub/main/manifest.json",
                sourceUrl = "https://github.com/FaserF/jellyfin-streamhub/releases/download/v1.4.15/streamhub-v1.4.15.zip",
            ),
        )
        assertEquals(
            "https://github.com/intro-skipper/intro-skipper/releases/tag/12.0/v12.0.8.0",
            deriveJellyfinReleaseUrl(
                overview = "",
                repoUrl = "https://manifest.intro-skipper.org/manifest.json",
                sourceUrl = "https://github.com/intro-skipper/intro-skipper/releases/download/12.0/v12.0.8.0/intro-skipper-v12.0.8.0.zip",
            ),
        )
    }
}
