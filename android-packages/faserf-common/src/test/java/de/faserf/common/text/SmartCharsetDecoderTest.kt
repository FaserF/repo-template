// SPDX-License-Identifier: MIT
package de.faserf.common.text

import de.faserf.common.news.GoogleNewsRssEngine
import de.faserf.common.news.NewsXmlUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

class SmartCharsetDecoderTest {
    @Test
    fun decodesIso88591GolemRssWithoutMojibake() {
        val rawXml = """<?xml version="1.0" encoding="ISO-8859-1"?>
<rss version="2.0"><channel><title>Golem.de</title>
<item>
  <title>Saint-Jérôme: KI-Ampeln für den Verkehr &euro; &ndash; Test</title>
  <link>https://example.com/article</link>
  <description>In Saint-Jérôme gab es Ärger für Autofahrer: äöüß ÄÖÜ.</description>
</item>
</channel></rss>"""
        val bytes = rawXml.toByteArray(Charset.forName("windows-1252"))
        val decoded = SmartCharsetDecoder.decodeBytes(bytes, "application/rss+xml")
        assertFalse(decoded.contains('\uFFFD'))
        assertTrue(decoded.contains("Saint-Jérôme"))
        assertTrue(decoded.contains("für den Verkehr"))

        val articles = GoogleNewsRssEngine.parseXml(decoded, fallbackSource = "Golem.de")
        assertEquals(1, articles.size)
        assertTrue("Expected clean French/German chars, got: ${articles[0].title}", articles[0].title.contains("Saint-Jérôme"))
        assertTrue(articles[0].title.contains("für den Verkehr"))
        assertTrue(articles[0].title.contains("€"))
        assertFalse(articles[0].title.contains("ï¿½"))
        assertFalse(articles[0].title.contains('\uFFFD'))
    }

    @Test
    fun decodesWindows1252FallbackWhenHeaderMissing() {
        val raw = "„Günstige Preise“ — nur 19,99 € für Äpfel & Öl"
        val bytes = raw.toByteArray(Charset.forName("windows-1252"))
        val decoded = SmartCharsetDecoder.decodeBytes(bytes, null)
        assertEquals(raw, decoded)
    }

    @Test
    fun decodesUtf8WithBomAndHtmlEntities() {
        val raw = "\uFEFF<html><head><meta charset=\"utf-8\"></head><body>M&uuml;nchen &amp; Z&uuml;rich &szlig; &bdquo;OK&ldquo;</body></html>"
        val decoded = SmartCharsetDecoder.decodeBytes(raw.toByteArray(StandardCharsets.UTF_8), "text/html")
        assertFalse(decoded.startsWith('\uFEFF'))
        val entities = NewsXmlUtils.decodeEntities("M&uuml;nchen &euro; &Eacute; &raquo;")
        assertEquals("München € É »", entities)
    }

    @Test
    fun normalizeXmlPrologRewritesIsoToUtf8() {
        val xml = """<?xml version="1.0" encoding="ISO-8859-1"?><rss/>"""
        val normalized = SmartCharsetDecoder.normalizeXmlEncodingProlog(xml)
        assertTrue(normalized.contains("encoding=\"UTF-8\""))
    }
}
