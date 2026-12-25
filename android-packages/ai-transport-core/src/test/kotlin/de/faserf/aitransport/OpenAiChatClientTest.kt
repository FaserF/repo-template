// SPDX-License-Identifier: MIT
package de.faserf.aitransport

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiChatClientTest {

    @Test
    fun completesChatAndAppendsPath() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"choices":[{"message":{"content":"  hello fleet  "}}]}"""),
            )
            server.start()
            val base = server.url("/v1").toString()
            val client = OpenAiChatClient()
            val result = client.complete(
                config = OpenAiChatConfig(endpointUrl = base, apiKey = "sk-test", model = "auto/fast"),
                systemPrompt = "Be terse.",
                userPrompt = "Ping",
            )
            assertTrue(result.isSuccess)
            assertEquals("hello fleet", result.getOrThrow())
            val req = server.takeRequest()
            assertEquals("/v1/chat/completions", req.path)
            assertEquals("Bearer sk-test", req.getHeader("Authorization"))
        }
    }

    @Test
    fun stripsMarkdownJsonFences() {
        val raw = "```json\n{\"ok\":true}\n```"
        assertEquals("{\"ok\":true}", OpenAiChatClient.stripCodeFences(raw))
        assertEquals("{\"plain\":1}", OpenAiChatClient.stripCodeFences("{\"plain\":1}"))
    }
}
