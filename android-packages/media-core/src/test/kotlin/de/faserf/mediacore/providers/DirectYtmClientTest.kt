// SPDX-License-Identifier: MIT
package de.faserf.mediacore.providers

import de.faserf.mediacore.auth.AccountTier
import de.faserf.mediacore.auth.InMemoryCredentialStorage
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.auth.YouTubeSessionData
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectYtmClientTest {
    private fun fakeHttp(handler: (okhttp3.Request) -> Pair<Int, String>): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val (code, body) = handler(req)
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message(if (code in 200..299) "OK" else "ERR")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                },
            )
            .build()

    @Test
    fun computeSapisidHashIsDeterministicSha1() {
        val vault = MusicCredentialVault(InMemoryCredentialStorage())
        val client = DirectYtmClient(vault, fakeHttp { 200 to "{}" })
        val hash = client.computeSapisidHash("my_sapisid", "https://music.youtube.com", 1_700_000_000L)
        assertTrue(hash.startsWith("SAPISIDHASH 1700000000_"))
        assertEquals(hash, client.computeSapisidHash("my_sapisid", "https://music.youtube.com", 1_700_000_000L))
        assertEquals(40, hash.substringAfter('_').length)
    }

    @Test
    fun http400RefreshesVisitorIdAndRetriesSuccessfully() = runTest {
        val vault = MusicCredentialVault(InMemoryCredentialStorage())
        vault.saveYouTube(YouTubeSessionData(cookieHeader = "SAPISID=abc", tier = AccountTier.FREE))
        var visitorCalls = 0
        var browseCalls = 0
        val client = DirectYtmClient(
            vault = vault,
            http = fakeHttp { req ->
                when {
                    req.url.encodedPath.endsWith("/visitor_id") -> {
                        visitorCalls++
                        200 to """{"responseContext":{"visitorData":"vis_$visitorCalls"}}"""
                    }
                    req.url.encodedPath.endsWith("/browse") -> {
                        browseCalls++
                        if (browseCalls == 1) {
                            400 to """{"error":{"code":400}}"""
                        } else {
                            assertEquals("vis_2", req.header("X-Goog-Visitor-Id"))
                            assertTrue(req.header("Authorization")?.startsWith("SAPISIDHASH ") == true)
                            200 to """
                                {
                                  "contents": {
                                    "musicCarouselShelfRenderer": {
                                      "header": {"musicCarouselShelfBasicHeaderRenderer": {"title": {"runs": [{"text": "Quick Picks"}]}}},
                                      "contents": [
                                        {
                                          "musicResponsiveListItemRenderer": {
                                            "playlistItemData": {"videoId": "dQw4w9WgXcQ"},
                                            "flexColumns": [
                                              {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Free Track"}]}}},
                                              {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Song • Rick • 3:33"}]}}}
                                            ]
                                          }
                                        },
                                        {
                                          "musicResponsiveListItemRenderer": {
                                            "playlistItemData": {"videoId": "abcdefghijk"},
                                            "flexColumns": [
                                              {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Members Only Track"}]}}},
                                              {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Members only • 2:00"}]}}}
                                            ]
                                          }
                                        }
                                      ]
                                    }
                                  }
                                }
                            """.trimIndent()
                        }
                    }
                    else -> 404 to "{}"
                }
            },
            baseUrl = "https://music.youtube.test",
        )

        val shelves = client.fetchHomeShelves()
        assertEquals(2, visitorCalls)
        assertEquals(2, browseCalls)
        assertEquals(1, shelves.size)
        assertEquals("Quick Picks", shelves.first().title)
        assertEquals(1, shelves.first().items.size)
        assertEquals("dQw4w9WgXcQ", shelves.first().items.first().id)
    }

    @Test
    fun parsesSearchSuggestionsAndSkipsHistoryInIncognito() = runTest {
        val vault = MusicCredentialVault(InMemoryCredentialStorage())
        vault.saveYouTube(YouTubeSessionData(cookieHeader = "SAPISID=xyz", tier = AccountTier.FREE))
        vault.updatePrivacy { it.copy(incognitoMode = true) }
        var historyHit = false
        val client = DirectYtmClient(
            vault = vault,
            http = fakeHttp { req ->
                when {
                    req.url.encodedPath.endsWith("/visitor_id") -> 200 to """{"responseContext":{"visitorData":"v1"}}"""
                    req.url.encodedPath.endsWith("get_search_suggestions") ->
                        200 to """{"contents":[{"searchSuggestionRenderer":{"suggestion":{"runs":[{"text":"synthwave"}]}}}]}"""
                    req.url.encodedPath.endsWith("/browse") -> {
                        historyHit = true
                        200 to "{}"
                    }
                    else -> 404 to "{}"
                }
            },
            baseUrl = "https://music.youtube.test",
        )

        assertEquals(listOf("synthwave"), client.fetchSearchSuggestions("syn"))
        assertTrue(client.fetchHistory().isEmpty())
        assertTrue(!historyHit)
    }
}
