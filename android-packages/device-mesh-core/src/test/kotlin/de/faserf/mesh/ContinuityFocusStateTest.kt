// SPDX-License-Identifier: MIT
package de.faserf.mesh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class ContinuityFocusStateTest {
    @Test
    fun packetRoundTripsJson() {
        val packet = ContinuityFocusPacket(
            seq = 7L,
            updatedAtMs = 1_700_000_000_000L,
            originDeviceId = "pixel-10",
            originDeviceName = "Pixel 10 Pro",
            focusActive = true,
            focusMode = "sleep",
            inWindDown = false,
            calmHomeActive = true,
            visualCalmActive = true,
            reason = "schedule_weekday",
            nextTransitionAtIso = "2026-12-29T07:00:00Z",
            wellbeingSuppressed = true,
            activeHandoffId = "ho-42",
            handoffQuietVolumeCapPct = 20,
            pendingDigestCount = 4,
            dismissedNotificationIds = listOf("n1", "n2"),
        )
        val restored = ContinuityFocusPacket.fromJson(packet.toJson())
        assertEquals(packet, restored)

        val minimal = ContinuityFocusPacket.fromJson(ContinuityFocusPacket().toJson())
        assertNull(minimal.activeHandoffId)
        assertEquals("off", minimal.focusMode)
    }

    @Test
    fun mergerUsesMonotonicSeqAndTimestampTieBreak() {
        val local = ContinuityFocusPacket(seq = 5L, updatedAtMs = 1_000L, originDeviceName = "TV")
        val lowerSeq = ContinuityFocusPacket(seq = 4L, updatedAtMs = 9_999L, originDeviceName = "Old")
        val higherSeq = ContinuityFocusPacket(seq = 6L, updatedAtMs = 500L, originDeviceName = "Phone")
        val sameSeqNewer = ContinuityFocusPacket(seq = 5L, updatedAtMs = 2_000L, originDeviceName = "Tablet")
        val sameSeqOlder = ContinuityFocusPacket(seq = 5L, updatedAtMs = 500L, originDeviceName = "Stale")

        assertEquals(local, ContinuityFocusMerger.merge(null, local))
        assertEquals(local, ContinuityFocusMerger.merge(local, lowerSeq))
        assertEquals(higherSeq, ContinuityFocusMerger.merge(local, higherSeq))
        assertEquals(sameSeqNewer, ContinuityFocusMerger.merge(local, sameSeqNewer))
        assertEquals(local, ContinuityFocusMerger.merge(local, sameSeqOlder))
    }

    @Test
    fun badgesAndCommsHintsFormatEnglishAndGerman() {
        val active = ContinuityFocusPacket(
            originDeviceName = "Pixel 10 Pro",
            focusActive = true,
            nextTransitionAtIso = "2026-12-29T07:00:00Z",
        )
        assertEquals(
            "Focus active on Pixel 10 Pro · until 07:00",
            active.formatBadge(german = false, zone = ZoneOffset.UTC),
        )
        assertEquals(
            "Fokus aktiv auf Pixel 10 Pro · bis 07:00",
            active.formatBadge(german = true, zone = ZoneOffset.UTC),
        )
        assertEquals(
            "Currently in Focus until 07:00",
            active.formatCommsAutoHint(german = false, zone = ZoneOffset.UTC),
        )
        assertEquals(
            "Gerade im Fokus bis 07:00",
            active.formatCommsAutoHint(german = true, zone = ZoneOffset.UTC),
        )

        val inactive = ContinuityFocusPacket(focusActive = false, inWindDown = false)
        assertTrue(inactive.formatBadge().isEmpty())
        assertTrue(inactive.formatCommsAutoHint().isEmpty())
    }
}
