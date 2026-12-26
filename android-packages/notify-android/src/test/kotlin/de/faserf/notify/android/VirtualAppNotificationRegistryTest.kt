// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualAppNotificationRegistryTest {
    @Test
    fun `registry exposes 25 unique per-virtual-app channels matching core and hermes groups`() {
        val specs = VirtualAppNotificationRegistry.defaultSpecs
        assertEquals(25, specs.size)
        assertEquals(25, specs.map { it.appId }.toSet().size)
        assertEquals(25, specs.map { it.channelId }.toSet().size)
        assertEquals(13, specs.count { it.groupId == VirtualAppNotificationRegistry.GROUP_VAPP_CORE })
        assertEquals(12, specs.count { it.groupId == VirtualAppNotificationRegistry.GROUP_VAPP_HERMES })
        assertEquals("vapp_music", VirtualAppNotificationRegistry.channelIdFor("music"))
        assertNotNull(VirtualAppNotificationRegistry.specFor("messaging_hub"))
        assertTrue(VirtualAppNotificationRegistry.specFor("messaging_hub")!!.supportsBubbles)
        assertTrue(VirtualAppNotificationRegistry.specFor("coding_fleet")!!.supportsLiveUpdates)
    }

    @Test
    fun `badge state transitions increment set and clear cleanly`() {
        VirtualAppNotificationRegistry.resetAllBadges()
        VirtualAppNotificationRegistry.incrementBadge("messaging_hub", 2)
        assertEquals(2, VirtualAppNotificationRegistry.badgeCountFor("messaging_hub"))
        VirtualAppNotificationRegistry.incrementBadge("messaging_hub")
        assertEquals(3, VirtualAppNotificationRegistry.badgeCountFor("messaging_hub"))
        VirtualAppNotificationRegistry.setBadgeCount("chats", 5)
        assertEquals(5, VirtualAppNotificationRegistry.badgeCountFor("chats"))
        VirtualAppNotificationRegistry.clearBadge("messaging_hub")
        assertEquals(0, VirtualAppNotificationRegistry.badgeCountFor("messaging_hub"))
        assertEquals(5, VirtualAppNotificationRegistry.badgeCountFor("chats"))
        VirtualAppNotificationRegistry.resetAllBadges()
    }

    @Test
    fun `notification builder produces deterministic group and locus keys`() {
        assertEquals("vapp_group_music", VirtualAppNotificationBuilder.groupKeyFor("Music"))
        assertEquals("locus:vapp_chats", VirtualAppNotificationBuilder.locusIdFor("CHATS"))
    }
}
