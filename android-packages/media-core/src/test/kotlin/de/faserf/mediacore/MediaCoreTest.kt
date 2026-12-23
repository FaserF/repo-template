package de.faserf.mediacore

import de.faserf.mediacore.queue.QueueDragMath
import de.faserf.mediacore.sync.BackoffSchedule
import de.faserf.mediacore.sync.PlaybackSnapshot
import de.faserf.mediacore.sync.PlaybackStateReducer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaCoreTest {
    @Test
    fun `queue drag math holds optimistic move within grace window and clears on match`() {
        val expected = QueueDragMath.moveItem(listOf("a", "b", "c"), 0, 2)
        assertEquals(listOf("b", "c", "a"), expected)
        val pending = QueueDragMath.PendingMove(expected, createdAtMs = 1000L)
        val (kept, stillPending) = QueueDragMath.reconcile(listOf("a", "b", "c"), pending, nowMs = 1800L)
        assertEquals(expected, kept)
        assertEquals(pending.expectedOrder, stillPending?.expectedOrder)
        val (confirmed, cleared) = QueueDragMath.reconcile(expected, stillPending, nowMs = 2000L)
        assertEquals(expected, confirmed)
        assertNull(cleared)
        assertEquals(0f, QueueDragMath.edgeAutoScrollSpeed(0f, 800f), 0.01f)
        assertEquals(800f, QueueDragMath.edgeAutoScrollSpeed(1f, 800f), 0.01f)
    }

    @Test
    fun `backoff schedule and reducer work monotonically`() {
        assertEquals(1000L, BackoffSchedule.delayMs(0, jitterFactor = 0.0))
        assertEquals(30000L, BackoffSchedule.delayMs(10, jitterFactor = 0.0))
        val snap = PlaybackStateReducer.apply(
            PlaybackSnapshot(),
            JSONObject().put("type", "snapshot").put("rev", 3)
                .put("state", JSONObject().put("is_playing", true).put("user_queue", JSONArray().put(JSONObject().put("id", "t1")))),
        )
        assertTrue(snap.isPlaying)
        assertEquals(1, snap.queue.size)
        val stale = PlaybackStateReducer.apply(snap, JSONObject().put("type", "state").put("rev", 2).put("state", JSONObject().put("is_playing", false)))
        assertTrue(stale.isPlaying)
    }
}
