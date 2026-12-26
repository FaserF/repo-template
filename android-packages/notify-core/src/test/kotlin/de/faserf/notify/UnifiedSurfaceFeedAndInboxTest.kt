// SPDX-License-Identifier: MIT
package de.faserf.notify

import de.faserf.notify.feed.AmbientStatusPill
import de.faserf.notify.feed.AmbientSurfaceItem
import de.faserf.notify.feed.AmbientSurfaceKind
import de.faserf.notify.feed.SurfaceRotationController
import de.faserf.notify.feed.SurfaceSourceToggles
import de.faserf.notify.feed.UnifiedSurfaceFeedEngine
import de.faserf.notify.inbox.InboxMutation
import de.faserf.notify.inbox.QuietHoursOverlayPolicy
import de.faserf.notify.inbox.UnifiedNotificationInbox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedSurfaceFeedAndInboxTest {
    @Test
    fun inboxCoalescesExpiresSnoozesAndEmitsOrigins() {
        var now = 1_000_000L
        val mutations = mutableListOf<InboxMutation>()
        val inbox = UnifiedNotificationInbox(clockMs = { now }, onMutation = { mutations += it })

        inbox.upsert(
            NotificationEnvelope(id = "n1", replaceTag = "tag1", topic = "smarthome", title = "Washer", message = "Step 1"),
            origin = UnifiedNotificationInbox.ORIGIN_HA,
        )
        inbox.upsert(
            NotificationEnvelope(id = "n1b", replaceTag = "tag1", topic = "smarthome", title = "Washer", message = "Step 2"),
            origin = UnifiedNotificationInbox.ORIGIN_HA,
        )
        assertEquals(1, inbox.items.value.size)
        assertEquals("Step 2", inbox.items.value.first().message)

        inbox.upsert(
            NotificationEnvelope(id = "exp", topic = "smarthome", title = "Old", message = "Gone", expiresAtMs = now + 500),
        )
        now += 1000
        inbox.pruneExpired(now)
        assertEquals(1, inbox.items.value.size)

        inbox.snoozeTopic("smarthome", 3_600_000L, origin = UnifiedNotificationInbox.ORIGIN_LOCAL)
        assertTrue(inbox.items.value.isEmpty())
        assertTrue(mutations.any { it is InboxMutation.Snoozed && it.origin == UnifiedNotificationInbox.ORIGIN_LOCAL })

        inbox.upsert(
            NotificationEnvelope(id = "crit", topic = "smarthome", triageTier = TriageTier.CRITICAL, title = "Smoke", message = "Kitchen"),
        )
        assertEquals(1, inbox.items.value.size)
    }

    @Test
    fun quietHoursGuardSuppressesNormalDuringCinemaOrNightOnly() {
        val normal = NotificationEnvelope(id = "n", topic = "smarthome", triageTier = TriageTier.NORMAL, title = "Mail", message = "New mail")
        val urgent = NotificationEnvelope(id = "u", topic = "smarthome", triageTier = TriageTier.URGENT, title = "Doorbell", message = "Ring")
        assertTrue(QuietHoursOverlayPolicy.shouldShowInterruptiveOverlay(normal, isCinemaPlaying = false, isNightOrDnd = false))
        assertFalse(QuietHoursOverlayPolicy.shouldShowInterruptiveOverlay(normal, isCinemaPlaying = true, isNightOrDnd = false))
        assertFalse(QuietHoursOverlayPolicy.shouldShowInterruptiveOverlay(normal, isCinemaPlaying = false, isNightOrDnd = true))
        assertTrue(QuietHoursOverlayPolicy.shouldShowInterruptiveOverlay(urgent, isCinemaPlaying = true, isNightOrDnd = true))
    }

    @Test
    fun adaptiveStageSplitsOnlyOnUrgentOrLiveAndRedactsChats() {
        val now = 1_800_000_000_000L
        val chat = NotificationEnvelope(
            id = "c1",
            topic = "comms",
            title = "Alice",
            message = "Secret PIN 4321",
            occurrenceCount = 3,
            timestampMs = now,
        )
        val calmStage = UnifiedSurfaceFeedEngine.selectScreensaverStage(
            notices = listOf(chat),
            extraItems = listOf(
                AmbientSurfaceItem("b1", AmbientSurfaceKind.AI_BRIEFING, TriageTier.AMBIENT, "BRIEFING", "✦", "Good evening", createdAtMs = now),
                AmbientSurfaceItem("f1", AmbientSurfaceKind.FLEET_CRITICAL, TriageTier.NORMAL, "FLEET", "🤖", "26/26 up", createdAtMs = now),
            ),
            statusPills = listOf(
                AmbientStatusPill("p1", "⚡ 220 W"),
                AmbientStatusPill("p2", "💡 2 lights"),
                AmbientStatusPill("p3", "📅 Sync 14:00"),
                AmbientStatusPill("p4", "Overflow"),
            ),
            fleetPillLabel = "🤖 1 task",
            toggles = SurfaceSourceToggles(livingRoomChatPrivacy = true),
            nowMs = now,
        )
        assertFalse(calmStage.hasPinnedAlert)
        assertNotNull(calmStage.primaryCard)
        assertNull(calmStage.secondaryCard)
        assertEquals(3, calmStage.statusPills.size)
        assertTrue(calmStage.allItems.none { it.title == "26/26 up" })
        val projectedChat = calmStage.allItems.first { it.id == "c1" }
        assertFalse(projectedChat.subtitle.contains("4321"))
        assertTrue(projectedChat.subtitle.contains("3 new messages"))

        val liveStage = UnifiedSurfaceFeedEngine.selectScreensaverStage(
            appliances = listOf(ScreensaverApplianceCard("w1", "Washer", "Running", progressPercent = 55, etaLabel = "20m")),
            extraItems = listOf(
                AmbientSurfaceItem("n1", AmbientSurfaceKind.NEWS, TriageTier.AMBIENT, "NEWS", "📰", "Headline", createdAtMs = now),
            ),
            nowMs = now,
        )
        assertTrue(liveStage.hasPinnedAlert)
        assertEquals(AmbientSurfaceKind.LIVE_APPLIANCE, liveStage.primaryCard?.kind)
        assertNotNull(liveStage.secondaryCard)
        assertEquals(2f, liveStage.primaryCard?.dwellMultiplier ?: 0f, 0.01f)
    }

    @Test
    fun rotationControllerSupportsManualPauseAndDoubleDwell() {
        val rot = SurfaceRotationController(defaultManualPauseMs = 20_000L)
        val urgent = AmbientSurfaceItem("u", AmbientSurfaceKind.CAMERA_ALERT, TriageTier.URGENT, "CAM", "📷", "Door", dwellMultiplier = 2f)
        assertEquals(40_000L, SurfaceRotationController.dwellDurationMs(20, urgent))
        rot.step(1, 3, nowMs = 1_000L)
        assertEquals(1, rot.index)
        assertFalse(rot.autoAdvanceIfDue(3, urgent, baseIntervalSec = 10, nowMs = 15_000L))
        assertFalse(rot.autoAdvanceIfDue(3, urgent, baseIntervalSec = 10, nowMs = 20_999L))
        assertTrue(rot.autoAdvanceIfDue(3, urgent, baseIntervalSec = 10, nowMs = 21_500L))
        assertEquals(2, rot.index)
    }
}
