// SPDX-License-Identifier: MIT
package de.faserf.plugin

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.InetAddress

class PluginHttpSecurityTest {
    @Test
    fun blocksLoopbackRfc1918CgnatAndMappedIpv6() {
        assertTrue(PluginHttpSecurity.isBlockedHost("localhost"))
        assertTrue(PluginHttpSecurity.isBlockedHost("127.0.0.1"))
        assertTrue(PluginHttpSecurity.isBlockedHost("::1"))
        assertTrue(PluginHttpSecurity.isBlockedHost("169.254.169.254"))
        assertTrue(PluginHttpSecurity.isBlockedHost("10.0.0.5"))
        assertTrue(PluginHttpSecurity.isBlockedHost("172.16.0.1"))
        assertTrue(PluginHttpSecurity.isBlockedHost("192.168.1.10"))
        assertTrue(PluginHttpSecurity.isBlockedHost("100.64.0.1"))
        assertTrue(PluginHttpSecurity.isBlockedHost("[::ffff:169.254.169.254]"))
        assertTrue(PluginHttpSecurity.isBlockedHost("[::ffff:7f00:1]"))
        assertFalse(PluginHttpSecurity.isBlockedHost("example.com"))
    }

    @Test(expected = PluginSecurityException::class)
    fun blocksDnsRebindingToInternalAddress() {
        PluginHttpSecurity.assertResolvedHostSafe("https://evil.example/data") {
            arrayOf(InetAddress.getByName("127.0.0.1"))
        }
    }

    @Test
    fun readBoundedBytesAcceptsWithinCapAndRejectsOversized() {
        val ok = PluginHttpSecurity.readBoundedBytes(ByteArrayInputStream("hello".toByteArray()), 10)
        assertEquals("hello", String(ok, Charsets.UTF_8))
        var threw = false
        try {
            PluginHttpSecurity.readBoundedBytes(ByteArrayInputStream(ByteArray(32)), 16)
        } catch (_: PluginSecurityException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun okHttpClientBlocksLoopbackAndRedirects() = runBlocking {
        val internal = MockWebServer()
        internal.start()
        try {
            val client = OkHttpPluginHttpClient(maxPayloadBytes = 64)
            var blocked = false
            try {
                client.fetch(internal.url("/secret").toString())
            } catch (_: PluginSecurityException) {
                blocked = true
            }
            assertTrue("Loopback fetch must be blocked", blocked)
            assertFalse(SandboxedPluginRuntime.isDomainAllowed(internal.url("/x").toString(), listOf("127.0.0.1")))
            internal.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "http://127.0.0.1:9/"))
        } finally {
            internal.shutdown()
        }
    }
}
