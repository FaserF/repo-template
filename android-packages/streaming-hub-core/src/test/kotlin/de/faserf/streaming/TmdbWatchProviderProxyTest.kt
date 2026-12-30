// SPDX-License-Identifier: MIT
package de.faserf.streaming

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TmdbWatchProviderProxyTest {
    @Test
    fun `routes mediaHubUrl to ecosystem seerr endpoints and parses poster_url`() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"configured":true,"results":[{"id":101,"title":"Hub Movie","media_type":"movie","poster_url":"https://image.tmdb.org/t/p/w500/p.jpg"}]}""",
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"configured":true,"results":[{"id":202,"title":"Search Hit","mediaType":"tv","posterPath":"/s.jpg"}]}""",
            ),
        )
        server.start()
        try {
            val client = TmdbWatchProviderClient()
            val cfg = StreamingConfig(mediaHubUrl = server.url("/").toString().trimEnd('/'), mediaHubToken = "tok-1")
            val disc = client.fetchTrending(cfg, StreamingContentType.MOVIE)
            assertTrue(disc.isSuccess)
            assertEquals("https://image.tmdb.org/t/p/w500/p.jpg", disc.getOrThrow().first().posterUrl)
            val r1 = server.takeRequest()
            assertTrue(r1.path!!.startsWith("/api/v1/ecosystem/seerr/discover?"))
            assertEquals("Bearer tok-1", r1.getHeader("Authorization"))

            val srch = client.searchTitles(cfg, "medi")
            assertTrue(srch.isSuccess)
            assertEquals("Search Hit", srch.getOrThrow().first().title)
            val r2 = server.takeRequest()
            assertTrue(r2.path!!.startsWith("/api/v1/ecosystem/seerr/search?q=medi"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `preserves real proxy error when tmdb token is blank`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(502).setBody("""{"detail":"Seerr unreachable"}"""))
        server.start()
        try {
            val client = TmdbWatchProviderClient()
            val cfg = StreamingConfig(seerrUrl = server.url("/").toString().trimEnd('/'), seerrApiKey = "k")
            val res = client.fetchTrending(cfg, StreamingContentType.MOVIE)
            assertTrue(res.isFailure)
            val msg = res.exceptionOrNull()?.message.orEmpty()
            assertFalse("Must not swallow proxy error: $msg", msg.contains("Neither Seerr proxy"))
            assertTrue(msg.contains("502"))
        } finally {
            server.shutdown()
        }
    }
}
