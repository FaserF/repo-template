// SPDX-License-Identifier: MIT
package de.faserf.recommendation

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamHubNewsletterPreferencesClientTest {
    @Test
    fun getAndUpdatePreferencesRoundTrip() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody(
                    """{"enabled":true,"includeWatchedOrInProgress":false,"includeAnime":true,"contentScope":"all","frequency":"weekly","language":"de"}""",
                ),
            )
            server.enqueue(
                MockResponse().setBody(
                    """{"enabled":true,"includeWatchedOrInProgress":true,"includeAnime":true,"contentScope":"series","frequency":"weekly","language":"de"}""",
                ),
            )
            val client = StreamHubNewsletterPreferencesClient()
            val base = server.url("").toString().trimEnd('/')

            val loaded = client.getMyPreferences(base, "tok").getOrThrow()
            assertTrue(loaded.enabled)
            assertFalse(loaded.includeWatchedOrInProgress)
            assertEquals(true, loaded.includeAnime)
            assertEquals("/StreamHub/Newsletter/Me", server.takeRequest().path)

            val updated = client.updateMyPreferences(
                base,
                "tok",
                loaded.copy(includeWatchedOrInProgress = true, contentScope = "series"),
            ).getOrThrow()
            assertTrue(updated.includeWatchedOrInProgress)
            assertEquals("series", updated.contentScope)
            val putReq = server.takeRequest()
            assertEquals("PUT", putReq.method)
            assertTrue(putReq.body.readUtf8().contains(""""includeWatchedOrInProgress":true"""))
        }
    }
}
