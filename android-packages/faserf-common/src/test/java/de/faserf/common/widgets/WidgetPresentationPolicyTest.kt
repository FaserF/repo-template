// SPDX-License-Identifier: MIT
package de.faserf.common.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetPresentationPolicyTest {
    @Test
    fun marksAtAGlanceRedundantOnlyWhenTopHeaderActive() {
        assertTrue(WidgetPresentationPolicy.isRedundantOnPhoneHeader(WidgetSnapshotId.AT_A_GLANCE, topHeaderActive = true))
        assertFalse(WidgetPresentationPolicy.isRedundantOnPhoneHeader(WidgetSnapshotId.AT_A_GLANCE, topHeaderActive = false))
        assertFalse(WidgetPresentationPolicy.isRedundantOnPhoneHeader(WidgetSnapshotId.WEATHER, topHeaderActive = true))
    }

    @Test
    fun defaultsUseSlimOneRowHeight() {
        val ids = listOf(
            WidgetSnapshotId.AT_A_GLANCE,
            WidgetSnapshotId.LIVE_UPDATES,
            WidgetSnapshotId.MEDIA_NOW_PLAYING,
            WidgetSnapshotId.HOME_CONTROLS,
            WidgetSnapshotId.WEATHER,
            WidgetSnapshotId.DBF_DEPARTURES,
            WidgetSnapshotId.JELLYFIN_PICKS,
            WidgetSnapshotId.HERMES_AI,
        )
        for (id in ids) {
            val (sx, sy) = WidgetPresentationPolicy.defaultSpanFor(id, gridColumns = 4)
            assertTrue("Expected spanX >= 2 for $id", sx >= 2)
            assertEquals("Expected slim spanY == 1 for $id", 1, sy)
        }
    }

    @Test
    fun compactsStatusAndBadgesAndPostersByWidth() {
        val offline = WidgetSnapshot(
            id = WidgetSnapshotId.WEATHER,
            title = "Weather",
            health = WidgetHealth.OFFLINE,
        )
        assertTrue(WidgetPresentationPolicy.shouldRenderCompactStatus(offline))
        assertTrue(WidgetPresentationPolicy.shouldCollapseBadgeToDot(160))
        assertFalse(WidgetPresentationPolicy.shouldCollapseBadgeToDot(220))
        assertEquals(1, WidgetPresentationPolicy.maxMediaPosterCount(180))
        assertEquals(2, WidgetPresentationPolicy.maxMediaPosterCount(260))
        assertEquals(3, WidgetPresentationPolicy.maxMediaPosterCount(360))
    }
}
