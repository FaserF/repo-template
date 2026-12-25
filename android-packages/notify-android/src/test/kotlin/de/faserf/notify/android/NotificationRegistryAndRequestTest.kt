// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationRegistryAndRequestTest {
    @Test
    fun registryDefinesFiveGroupsAndAllCriticalChannels() {
        assertEquals(5, FaserfNotificationChannelRegistry.allGroups.size)
        assertTrue(FaserfNotificationChannelRegistry.allChannels.size >= 13)
        val critical = FaserfNotificationChannelRegistry.allChannels.first {
            it.id == FaserfNotificationChannelRegistry.CH_HA_CRITICAL
        }
        assertTrue(critical.bypassDnd)
        assertTrue(critical.alarmSound)
        assertTrue(critical.publicLockscreen)
    }

    @Test
    fun richRequestPreservesInlineReplyAndActions() {
        val req = RichNotificationRequest(
            notificationId = 99,
            tag = "ha_door",
            groupKey = "security",
            title = "Doorbell",
            body = "Visitor at front door",
            actions = listOf(
                RichNotificationAction("unlock", "Unlock", "lock.unlock"),
                RichNotificationAction("reply", "Reply", isInlineReply = true, replyHint = "Message"),
            ),
            promotedShortText = "Door",
        )
        assertEquals("ha_door", req.tag)
        assertEquals(2, req.actions.size)
        assertTrue(req.actions[1].isInlineReply)
    }
}
