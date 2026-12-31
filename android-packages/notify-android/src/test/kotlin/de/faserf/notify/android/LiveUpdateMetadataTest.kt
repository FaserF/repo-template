// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveUpdateMetadataTest {
    @Test
    fun promotesOngoingNotificationWithSegmentsAndShortPillOnApi36Plus() {
        val req = RichNotificationRequest(
            notificationId = 42,
            title = "ICE 522 to Berlin",
            body = "Arriving in 14 min",
            ongoing = true,
            progress = 75,
            promotedShortText = "14m • Gl 4 EXTENDED",
            progressSegments = listOf(
                ProgressSegmentSpec(length = 40, colorArgb = 0xFF00AA00.toInt()),
                ProgressSegmentSpec(length = 60, colorArgb = 0xFF0055FF.toInt()),
            ),
            progressPoints = listOf(
                ProgressPointSpec(position = 40),
                ProgressPointSpec(position = 80),
            ),
        )
        val meta = RichNotificationDispatcher.buildLiveUpdateMetadata(req, apiLevel = 37)
        assertTrue(meta.isPromoted)
        assertEquals(7, meta.shortCriticalText.length)
        assertEquals(100, meta.totalSegmentLength)
        assertEquals(75, meta.clampedProgress)

        val legacy = RichNotificationDispatcher.buildLiveUpdateMetadata(req, apiLevel = 35)
        assertFalse(legacy.isPromoted)
        assertEquals("", legacy.shortCriticalText)
    }

    @Test
    fun clampsProgressToTotalSegmentLengthAndSkipsNonOngoing() {
        val req = RichNotificationRequest(
            notificationId = 43,
            title = "Washer",
            body = "Spinning",
            ongoing = false,
            progress = 200,
            promotedShortText = "5m",
            progressSegments = listOf(ProgressSegmentSpec(30), ProgressSegmentSpec(50)),
        )
        val meta = RichNotificationDispatcher.buildLiveUpdateMetadata(req, apiLevel = 38)
        assertFalse(meta.isPromoted)
        assertEquals(80, meta.totalSegmentLength)
        assertEquals(80, meta.clampedProgress)
    }

    @Test
    fun refusesPromotionForSensitiveOrBlankTitleNotifications() {
        val sensitive = RichNotificationRequest(
            notificationId = 44,
            title = "OTP Code",
            body = "123456",
            ongoing = true,
            sensitive = true,
            promotedShortText = "OTP",
        )
        assertFalse(RichNotificationDispatcher.buildLiveUpdateMetadata(sensitive, apiLevel = 36).isPromoted)

        val blankTitle = RichNotificationRequest(
            notificationId = 45,
            title = "   ",
            body = "Running",
            ongoing = true,
            promotedShortText = "1h",
        )
        assertFalse(RichNotificationDispatcher.buildLiveUpdateMetadata(blankTitle, apiLevel = 36).isPromoted)
    }
}
