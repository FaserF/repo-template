// SPDX-License-Identifier: MIT
package de.faserf.mediacore.providers

import de.faserf.mediacore.auth.AccountTier
import de.faserf.mediacore.auth.InMemoryCredentialStorage
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.auth.SpotifySessionData
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectSpotifyClientTest {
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
    fun tokenExchangeAndProfileDetectionPersistToVault() = runTest {
        val vault = MusicCredentialVault(InMemoryCredentialStorage())
        vault.saveSpotify(SpotifySessionData(spDc = "cookie_sp_dc_123"))
        val seenUrls = mutableListOf<String>()
        val client = DirectSpotifyClient(
            vault = vault,
            http = fakeHttp { req ->
                seenUrls += req.url.toString()
                when {
                    req.url.encodedPath.contains("get_access_token") -> {
                        assertTrue(req.header("Cookie")?.contains("sp_dc=cookie_sp_dc_123") == true)
                        200 to """{"accessToken":"tok_abc","accessTokenExpirationTimestampMs":${System.currentTimeMillis() + 3_600_000L}}"""
                    }
                    req.url.encodedPath == "/v1/me" -> {
                        assertEquals("Bearer tok_abc", req.header("Authorization"))
                        200 to """{"display_name":"Alex","product":"free","images":[{"url":"https://img/a.jpg"}]}"""
                    }
                    else -> 404 to "{}"
                }
            },
            webPlayerBaseUrl = "https://open.spotify.test",
            apiBaseUrl = "https://api.spotify.test",
        )

        val profile = client.refreshAccountProfile()
        assertNotNull(profile)
        assertEquals("Alex", profile?.displayName)
        assertEquals(AccountTier.FREE, profile?.tier)
        assertFalse(profile?.isPremium == true)
        assertEquals("tok_abc", vault.readSpotify()?.accessToken)
        assertEquals(2, seenUrls.size)
    }

    @Test
    fun searchSkipsAudiobooksOnFreeTierAndParsesTracks() = runTest {
        val vault = MusicCredentialVault(InMemoryCredentialStorage())
        vault.saveSpotify(
            SpotifySessionData(
                accessToken = "tok_live",
                expiresAtEpochMs = System.currentTimeMillis() + 3_600_000L,
                tier = AccountTier.FREE,
            ),
        )
        var capturedTypeParam = ""
        val client = DirectSpotifyClient(
            vault = vault,
            http = fakeHttp { req ->
                capturedTypeParam = req.url.queryParameter("type").orEmpty()
                200 to """
                    {
                      "tracks": {
                        "items": [
                          {
                            "id": "t1",
                            "uri": "spotify:track:t1",
                            "name": "Free Song",
                            "duration_ms": 180000,
                            "is_playable": true,
                            "artists": [{"name": "Artist One"}],
                            "album": {"name": "Album A", "images": [{"url": "https://img/1.jpg"}]}
                          },
                          {
                            "id": "t2",
                            "uri": "spotify:track:t2",
                            "name": "Blocked Track",
                            "duration_ms": 200000,
                            "is_playable": false,
                            "artists": [{"name": "Artist Two"}]
                          }
                        ]
                      }
                    }
                """.trimIndent()
            },
            webPlayerBaseUrl = "https://open.spotify.test",
            apiBaseUrl = "https://api.spotify.test",
        )

        val results = client.search("free song")
        assertFalse(capturedTypeParam.contains("audiobook"))
        assertEquals(1, results.size)
        assertEquals("t1", results.first().id)
        assertEquals("Artist One", results.first().artist)
    }

    @Test
    fun playlistAndLikeCrudSendExpectedHttpMethods() = runTest {
        val vault = MusicCredentialVault(InMemoryCredentialStorage())
        vault.saveSpotify(
            SpotifySessionData(
                accessToken = "tok_live",
                expiresAtEpochMs = System.currentTimeMillis() + 3_600_000L,
                tier = AccountTier.PREMIUM,
            ),
        )
        val calls = mutableListOf<String>()
        val client = DirectSpotifyClient(
            vault = vault,
            http = fakeHttp { req ->
                calls += "${req.method} ${req.url.encodedPath}"
                when {
                    req.method == "POST" && req.url.encodedPath == "/v1/me/playlists" ->
                        201 to """{"id":"pl_99","name":"Roadtrip","tracks":{"total":0}}"""
                    else -> 200 to "{}"
                }
            },
            webPlayerBaseUrl = "https://open.spotify.test",
            apiBaseUrl = "https://api.spotify.test",
        )

        assertTrue(client.setTrackLiked("spotify:track:abc123", true))
        val pl = client.createPlaylist("Roadtrip")
        assertEquals("pl_99", pl?.id)
        assertTrue(client.addTracksToPlaylist("pl_99", listOf("abc123")))
        assertTrue(client.removeTracksFromPlaylist("pl_99", listOf("abc123")))
        assertEquals(
            listOf(
                "PUT /v1/me/tracks",
                "POST /v1/me/playlists",
                "POST /v1/playlists/pl_99/tracks",
                "DELETE /v1/playlists/pl_99/tracks",
            ),
            calls,
        )
    }
}
