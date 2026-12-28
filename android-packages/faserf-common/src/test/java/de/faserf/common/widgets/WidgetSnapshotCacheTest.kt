// SPDX-License-Identifier: MIT
package de.faserf.common.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class WidgetSnapshotCacheTest {
    @Test
    fun roundTripsEncodedSnapshotLosslessly() {
        val original = WidgetSnapshot(
            id = WidgetSnapshotId.OPENWRT,
            title = "OpenWrt",
            headline = "Router healthy",
            subtitle = "18 clients online",
            badge = "OK",
            heroValue = "18",
            metrics = listOf(WidgetMetric("CPU", "12%"), WidgetMetric("WAN", "Up", isAlert = false)),
            actions = listOf(WidgetActionSpec("wol", "Wake-on-LAN", "power", isPrimary = true)),
            health = WidgetHealth.OK,
            updatedAtEpochMs = 123_456_789L,
            isConfigured = true,
            progressPercent = 12,
            extraLines = listOf("Uptime 14d"),
            category = WidgetCategory.COMMUTE_AND_NETWORK,
            defaultSpan = WidgetSpanHint.COMPACT,
        )
        val encoded = WidgetSnapshotCache.encodeSnapshot(original)
        val decoded = WidgetSnapshotCache.decodeSnapshot(encoded)
        assertNotNull(decoded)
        assertEquals(original, decoded)
    }
}
