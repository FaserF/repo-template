// SPDX-License-Identifier: MIT
package de.faserf.notify

import de.faserf.notify.feed.SmartChannelCategory
import de.faserf.notify.feed.SmartChannelNotificationAggregator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartChannelNotificationAggregatorTest {
    @Test
    fun `filters generic AI filler cards`() {
        assertTrue(SmartChannelNotificationAggregator.isGenericFillerCard("omni_tip", "Check lights", "Dynamic suggestion for right now"))
        assertTrue(SmartChannelNotificationAggregator.isGenericFillerCard("custom", "", "Some subtitle"))
        assertFalse(SmartChannelNotificationAggregator.isGenericFillerCard("ha_washer", "Washer done", "Cycle finished 3m ago"))
    }

    @Test
    fun `aggregates multiple inbox items into hub summary plus topic clusters`() {
        val items = listOf(
            NotificationEnvelope(id = "1", topic = "door", title = "Front Door Motion", message = "Camera detected motion", triageTier = TriageTier.URGENT, timestampMs = 3000L),
            NotificationEnvelope(id = "2", topic = "home", title = "Washer Complete", message = "Spin finished", triageTier = TriageTier.NORMAL, timestampMs = 2000L),
            NotificationEnvelope(id = "3", topic = "home", title = "Dryer Complete", message = "Ready to fold", triageTier = TriageTier.NORMAL, timestampMs = 1000L),
        )
        val cards = SmartChannelNotificationAggregator.buildClusterCards(items, maxClusters = 3)
        val hub = cards.firstOrNull { it.id == "hub_summary" }
        assertEquals("3", hub?.metricBadge)
        assertEquals(SmartChannelCategory.ALERT, hub?.category)
        assertTrue(hub!!.title.contains("1 priority"))
        val homeCluster = cards.firstOrNull { it.id == "hub_cluster_home" }
        assertEquals("2", homeCluster?.metricBadge)
        assertTrue(homeCluster!!.actions.any { it.actionType == "snooze_topic" })
    }

    @Test
    fun `empty or cleared inbox returns empty list`() {
        val cleared = listOf(NotificationEnvelope(id = "1", title = "Old", clearNotification = true))
        assertTrue(SmartChannelNotificationAggregator.buildClusterCards(cleared).isEmpty())
    }
}
