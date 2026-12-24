// SPDX-License-Identifier: MIT
package de.faserf.mediacore

import de.faserf.mediacore.cache.LibraryMutationOutbox
import de.faserf.mediacore.cache.MutationKind
import de.faserf.mediacore.cache.OfflineSyncCoordinator
import de.faserf.mediacore.cache.OfflineSyncVault
import de.faserf.mediacore.cache.OfflineVaultSnapshot
import de.faserf.mediacore.cache.OutboxMutation
import de.faserf.mediacore.cache.SyncStatus
import de.faserf.mediacore.engine.SleepTimerEngine
import de.faserf.mediacore.engine.SleepTimerMode
import de.faserf.mediacore.engine.SoftKneeLimiter
import de.faserf.mediacore.lyrics.LrcCodec
import de.faserf.mediacore.queue.ContentFilterEngine
import de.faserf.mediacore.queue.QueueHistoryStore
import de.faserf.mediacore.queue.SavedQueueSnapshot
import de.faserf.mediacore.resolvers.FuzzyTitleMatcher
import de.faserf.mediacore.transfer.M3uCodec
import de.faserf.mediacore.transfer.M3uTrack
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class PixelParityCoreTest {
    @Test
    fun fuzzyTitleMatcherAcceptsCleanMatchAndRejectsMismatch() {
        val ok = FuzzyTitleMatcher.evaluate(
            targetTitle = "On & On (Official Video)",
            targetArtist = "Cartoon, Daniel Levi",
            targetDurationSec = 208.0,
            candidateTitle = "On & On",
            candidateArtist = "Cartoon",
            candidateDurationSec = 207.5,
        )
        assertTrue(ok.accepted)
        assertEquals("matched", ok.reason)

        val badDur = FuzzyTitleMatcher.evaluate("On & On", "Cartoon", 208.0, "On & On", "Cartoon", 250.0)
        assertFalse(badDur.accepted)
        assertEquals("duration_mismatch", badDur.reason)

        val badTag = FuzzyTitleMatcher.evaluate("On & On", "Cartoon", 208.0, "On & On (Remix)", "Cartoon", 208.0)
        assertFalse(badTag.accepted)
        assertEquals("version_tag_mismatch", badTag.reason)
    }

    @Test
    fun softKneeLimiterAttenuatesLoudPeaks() {
        val limiter = SoftKneeLimiter(sampleRateHz = 48_000, thresholdDb = -1.0f, kneeDb = 3.0f)
        assertEquals(1.0f, limiter.targetGainForPeak(0.2f), 0.001f)
        assertTrue(limiter.targetGainForPeak(2.0f) < 0.6f)
        val buffer = FloatArray(1024) { if (it % 2 == 0) 2.5f else -2.5f }
        limiter.processInterleavedStereo(buffer)
        assertTrue(buffer.all { it in -1.0f..1.0f })
    }

    @Test
    fun lrcCodecParsesEnhancedLrcYrcAndExports() {
        val lrc = "[00:01.00]<00:01.00>Hello <00:01.50>world\n[00:12.00]After gap"
        val lines = LrcCodec.parseLrc(lrc)
        assertTrue(lines.any { it.isGap })
        val first = lines.first()
        assertEquals("Hello world", first.text)
        assertEquals(2, first.words.size)

        val exported = LrcCodec.exportLrc(lines, title = "Song", artist = "Artist", offsetMs = 250)
        assertTrue(exported.contains("[ti:Song]"))
        assertTrue(exported.contains("[offset:250]"))
        assertTrue(exported.contains("[00:01.00]Hello world"))

        val yrc = "[1000,2000](1000,500,0)Hi (1500,500,0)there"
        val yrcLines = LrcCodec.parseYrc(yrc)
        assertEquals(1, yrcLines.size)
        assertEquals(2, yrcLines.first().words.size)
    }

    @Test
    fun m3uCodecRoundTripAndSafeFilename() {
        val tracks = listOf(
            M3uTrack(title = "Track One", artist = "Alpha", durationSec = 180, location = "https://example.com/1.flac"),
            M3uTrack(title = "Track Two", artist = "Beta", durationSec = 240, location = "/music/2.mp3"),
        )
        val text = M3uCodec.export(tracks)
        val parsed = M3uCodec.parse(text)
        assertEquals(tracks, parsed)
        assertEquals("My_Playlist_1.m3u", M3uCodec.safeFilename("My:Playlist?1"))
    }

    @Test
    fun sleepTimerSupportsCountdownFadeAndEndOfTrack() {
        val timer = SleepTimerEngine(fadeWindowMs = 15_000L)
        timer.startMinutes(1, nowMs = 0L)
        assertEquals(1.0f, timer.tick(10_000L).gainMultiplier, 0.001f)
        val fading = timer.tick(52_500L)
        assertTrue(fading.gainMultiplier < 1.0f && fading.gainMultiplier > 0.0f)
        val done = timer.tick(60_000L)
        assertTrue(done.shouldPause)
        assertEquals(SleepTimerMode.OFF, timer.mode)

        timer.startEndOfTrack()
        assertTrue(timer.onTrackEnded())
        assertFalse(timer.onTrackEnded())
    }

    @Test
    fun queueHistoryDedupesAndContentFilterBlocks() {
        val history = QueueHistoryStore(maxSaved = 2, minTracks = 2)
        assertFalse(history.recordReplacedQueue(SavedQueueSnapshot("1", "Tiny", listOf("a"), 1L)))
        assertTrue(history.recordReplacedQueue(SavedQueueSnapshot("2", "Q1", listOf("a", "b", "c"), 2L)))
        assertTrue(history.recordReplacedQueue(SavedQueueSnapshot("3", "Q1b", listOf("a", "b", "d"), 3L)))
        assertEquals(1, history.listSaved().size)
        assertEquals("3", history.listSaved().first().id)

        history.pushUndo(listOf("x", "y"))
        assertEquals(listOf("x", "y"), history.popUndo())
        assertNull(history.popUndo())

        val filter = ContentFilterEngine(listOf("remix"), pureMusicMode = true)
        assertTrue(filter.shouldBlock("Cool Song (Official Video)"))
        assertTrue(filter.shouldBlock("Cool Song (Remix)"))
        assertFalse(filter.shouldBlock("Cool Song", "Artist", "Album"))
    }

    @Test
    fun offlineSyncCoordinatorCoalescesFlushesAndFallsBack() = runTest {
        val dir = Files.createTempDirectory("vault-test").toFile()
        val vault = OfflineSyncVault(dir.resolve("sync_vault.json"))
        val outbox = LibraryMutationOutbox()
        outbox.enqueue(OutboxMutation("op-1", MutationKind.LIKE, """{"id":"t1"}""", 100L))
        var serverRev = 2L
        var fetchCount = 0

        val coordinator = OfflineSyncCoordinator(
            vault = vault,
            outbox = outbox,
            fetchServerRevision = { serverRev },
            pushOutboxBatch = { batch -> batch.map { it.clientMutationId } },
            fetchSnapshot = {
                fetchCount++
                OfflineVaultSnapshot(revision = serverRev, payloadJson = """{"likes":["t1"]}""")
            },
            clockMs = { 9_999L },
        )

        val first = coordinator.fullSync()
        assertEquals(SyncStatus.SYNCED, first.status)
        assertTrue(first.updated)
        assertEquals(1, first.flushedMutations)
        assertEquals(0, outbox.size())
        assertEquals(1, fetchCount)

        val second = coordinator.fullSync()
        assertEquals(SyncStatus.SYNCED, second.status)
        assertFalse(second.updated)
        assertEquals(1, fetchCount)

        val offlineCoord = OfflineSyncCoordinator(
            vault = vault,
            outbox = outbox,
            fetchServerRevision = { error("offline") },
            pushOutboxBatch = { error("offline") },
            fetchSnapshot = { error("offline") },
        )
        val offlineRes = offlineCoord.fullSync()
        assertEquals(SyncStatus.OFFLINE_CACHED, offlineRes.status)
        assertEquals(2L, vault.read().revision)
    }
}
