// SPDX-License-Identifier: MIT
package de.faserf.mediacore.lyrics

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class MultiSourceLyricsClientTest {
    @Test
    fun parseLyricsPlusJsonExtractsSyncedTimestamps() {
        val client = MultiSourceLyricsClient()
        val json = """
            {"lyrics":[
              {"time":1200,"duration":2500,"text":"First line"},
              {"time":4200,"duration":2000,"text":"Second line"}
            ]}
        """.trimIndent()
        val res = client.parseLyricsPlusJson(json)
        assertNotNull(res)
        assertEquals(LyricsSource.LYRICS_PLUS, res!!.source)
        assertTrue(res.isSynced)
        assertEquals(2, res.lines.size)
        assertEquals(1200L, res.lines[0].startMs)
        assertEquals("First line", res.lines[0].text)
        assertEquals(4200L, res.lines[1].startMs)
    }

    @Test
    fun parseNetEaseLyricJsonParsesLrc() {
        val client = MultiSourceLyricsClient()
        val json = """{"lrc":{"lyric":"[00:05.50]Hello world\n[00:10.00]Second verse"}}"""
        val res = client.parseNetEaseLyricJson(json)
        assertNotNull(res)
        assertEquals(LyricsSource.NETEASE, res!!.source)
        assertTrue(res.isSynced)
        assertEquals(5500L, res.lines[0].startMs)
        assertEquals("Hello world", res.lines[0].text)
        assertEquals(10000L, res.lines[1].startMs)
    }

    @Test
    fun parsePlainTextFallbackSetsUnsyncedFlag() {
        val client = MultiSourceLyricsClient()
        val res = client.parsePlainOrLrc("Line one\nLine two", LyricsSource.LRCLIB)
        assertNotNull(res)
        assertFalse(res!!.isSynced)
        assertEquals(2, res.lines.size)
        assertEquals("Line one", res.lines[0].text)
    }

    @Test
    fun cacheHitShortCircuitsRemoteFetch() = runBlocking {
        val tmpDir = Files.createTempDirectory("lyrics_cache_test").toFile()
        try {
            val client = MultiSourceLyricsClient(cacheDir = tmpDir)
            val file = client.cacheFileFor("Midnight City", "M83")!!
            file.writeText("[00:01.00]Cached line one\n[00:04.00]Cached line two", StandardCharsets.UTF_8)

            val res = client.fetchLyrics("Midnight City", "M83")
            assertNotNull(res)
            assertEquals(LyricsSource.CACHE, res!!.source)
            assertTrue(res.isSynced)
            assertEquals(2, res.lines.size)
            assertEquals("Cached line one", res.lines[0].text)
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
