// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FaserfNotificationChannelRegistryTest {
    @Test
    fun allGroupsAndChannelsHaveUniqueIdsAndValidGroupReferences() {
        val groupIds = FaserfNotificationChannelRegistry.allGroups.map { it.id }.toSet()
        assertEquals(6, groupIds.size)
        assertEquals(6, FaserfNotificationChannelRegistry.allGroups.size)

        val channelIds = FaserfNotificationChannelRegistry.allChannels.map { it.id }
        assertEquals(22, channelIds.size)
        assertEquals(22, channelIds.toSet().size)

        FaserfNotificationChannelRegistry.allChannels.forEach { spec ->
            assertTrue("Channel ${spec.id} references unknown group ${spec.groupId}", spec.groupId in groupIds)
            assertTrue(spec.nameEn.isNotBlank())
            assertTrue(spec.nameDe.isNotBlank())
            assertTrue(spec.descEn.isNotBlank())
            assertTrue(spec.descDe.isNotBlank())
        }
    }

    @Test
    fun onlyCriticalAlarmsBypassDndByDefault() {
        val dndBypassChannels = FaserfNotificationChannelRegistry.allChannels.filter { it.bypassDnd }
        assertEquals(listOf(FaserfNotificationChannelRegistry.CH_HA_CRITICAL), dndBypassChannels.map { it.id })

        val security = FaserfNotificationChannelRegistry.specFor(FaserfNotificationChannelRegistry.CH_HA_SECURITY)
        assertNotNull(security)
        assertFalse(security!!.bypassDnd)
        assertTrue(security.publicLockscreen)
    }

    @Test
    fun specAndGroupLookupsWork() {
        assertEquals(4, FaserfNotificationChannelRegistry.channelsForGroup(FaserfNotificationChannelRegistry.GROUP_SMARTHOME).size)
        assertEquals(3, FaserfNotificationChannelRegistry.channelsForGroup(FaserfNotificationChannelRegistry.GROUP_AUTOMATION).size)
        assertEquals(4, FaserfNotificationChannelRegistry.channelsForGroup(FaserfNotificationChannelRegistry.GROUP_WELLBEING).size)
        assertEquals(4, FaserfNotificationChannelRegistry.channelsForGroup(FaserfNotificationChannelRegistry.GROUP_MEDIA).size)
        assertEquals(3, FaserfNotificationChannelRegistry.channelsForGroup(FaserfNotificationChannelRegistry.GROUP_COMMS).size)
        assertEquals(4, FaserfNotificationChannelRegistry.channelsForGroup(FaserfNotificationChannelRegistry.GROUP_SYSTEM).size)
        assertNull(FaserfNotificationChannelRegistry.specFor("non_existent_channel"))
    }

    @Test
    fun legacyChannelIdsDoNotOverlapCanonicalIds() {
        val canonicalIds = FaserfNotificationChannelRegistry.allChannels.map { it.id }.toSet()
        val overlap = FaserfNotificationChannelRegistry.LEGACY_CHANNEL_IDS.intersect(canonicalIds)
        assertTrue("Legacy IDs must not overlap canonical IDs: $overlap", overlap.isEmpty())
    }
}
