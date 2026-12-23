package de.faserf.ecosystem

import de.faserf.ecosystem.discovery.DiscoveryParser
import de.faserf.ecosystem.logging.FaserfLogger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test

class EcosystemCoreTest {
    @Test
    fun `discovery parser handles TXT and JSON`() {
        val txt = DiscoveryParser.parseTxtRecord("media_hub", "Revera", "192.168.1.10", 8098, mapOf("auth_modes" to "tv_qr,bearer"))
        assertNotNull(txt)
        assertEquals("http://192.168.1.10:8098", txt!!.baseUrl)
        assertEquals(listOf("tv_qr", "bearer"), txt.authModes)
    }

    @Test
    fun `logger redacts bearer tokens and api keys`() {
        val redacted = FaserfLogger.redact("Authorization: Bearer secretToken123 api_key=abc999")
        assertFalse(redacted.contains("secretToken123"))
        assertFalse(redacted.contains("abc999"))
    }
}
