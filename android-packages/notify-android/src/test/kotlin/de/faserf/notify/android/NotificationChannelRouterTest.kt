// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.TriageTier
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationChannelRouterTest {
    @Test
    fun criticalAlwaysRoutesToHaCritical() {
        val env = NotificationEnvelope(
            id = "c1",
            title = "Smoke",
            topic = "hermes",
            channel = FaserfNotificationChannelRegistry.CH_COMMS_GENERAL,
            triageTier = TriageTier.CRITICAL,
        )
        assertEquals(FaserfNotificationChannelRegistry.CH_HA_CRITICAL, NotificationChannelRouter.resolve(env))
        assertEquals(
            FaserfNotificationChannelRegistry.CH_HA_CRITICAL,
            NotificationChannelRouter.resolveWithCustomPassthrough(env, "custom_tasker_ch"),
        )
    }

    @Test
    fun canonicalAndLegacyAliasesResolveCorrectly() {
        assertEquals(
            FaserfNotificationChannelRegistry.CH_FLEET_UPDATES,
            NotificationChannelRouter.resolve("fleet_updates", "general", "", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_SYS_UPDATES,
            NotificationChannelRouter.resolve("faserf_ha_updates", "general", "", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_HA_SECURITY,
            NotificationChannelRouter.resolve("automation_doorbell_chime", "general", "", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_MEDIA_CAST,
            NotificationChannelRouter.resolve("ambilight_capture", "general", "", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_MEDIA_DOWNLOADS,
            NotificationChannelRouter.resolve("cinema_downloads", "general", "", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_DIGEST_SILENT,
            NotificationChannelRouter.resolve("launcher_ai_digest", "general", "", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_DIGEST_SCHEDULED,
            NotificationChannelRouter.resolve("launcher_scheduled_summary", "general", "", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_AUTO_CONFIRMATIONS,
            NotificationChannelRouter.resolve("automation_confirmations", "general", "", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_COMMS_URGENT,
            NotificationChannelRouter.resolve("agy_agent_attention", "general", "", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_REDROID_BRIDGE,
            NotificationChannelRouter.resolve("virtual_android_bridge", "general", "", TriageTier.NORMAL),
        )
    }

    @Test
    fun semanticDomainClassificationRoutesAllDomains() {
        assertEquals(
            FaserfNotificationChannelRegistry.CH_HA_SECURITY,
            NotificationChannelRouter.resolve("", "front_door", "Camera", TriageTier.NORMAL, hasCameraOrSnapshot = true),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_WELLBEING_URGENT,
            NotificationChannelRouter.resolve("", "eye_care", "Break", TriageTier.URGENT),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_WELLBEING_REMINDERS,
            NotificationChannelRouter.resolve("", "posture", "", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_DIGEST_SILENT,
            NotificationChannelRouter.resolve("", "noise_janitor", "", TriageTier.DIGEST),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_DIGEST_SCHEDULED,
            NotificationChannelRouter.resolve("", "scheduled_digest", "", TriageTier.DIGEST),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_FLEET_UPDATES,
            NotificationChannelRouter.resolve("", "morphe", "Fleet", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_SYS_UPDATES,
            NotificationChannelRouter.resolve("", "ota_check", "", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_MEDIA_DOWNLOADS,
            NotificationChannelRouter.resolve("", "cinema", "download", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_MEDIA_CAST,
            NotificationChannelRouter.resolve("", "ambilight", "", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_MEDIA_PLAYBACK,
            NotificationChannelRouter.resolve("", "music", "playback", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_AUTO_SILENT,
            NotificationChannelRouter.resolve("", "routine", "", TriageTier.AMBIENT, isSilent = true),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_AUTO_ALERTS,
            NotificationChannelRouter.resolve("", "automation", "", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_COMMS_URGENT,
            NotificationChannelRouter.resolve("", "hermes", "approval", TriageTier.URGENT),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_COMMS_GENERAL,
            NotificationChannelRouter.resolve("", "hermes", "Chat", TriageTier.NORMAL),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_HA_STATUS,
            NotificationChannelRouter.resolve("", "smarthome", "", TriageTier.SILENT, isSilent = true),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_HA_ALERTS,
            NotificationChannelRouter.resolve("alerts", "smarthome", "HA", TriageTier.NORMAL),
        )
    }

    @Test
    fun customTaskerChannelPassesThroughWhenNotGenericOrLegacy() {
        val env = NotificationEnvelope(id = "t1", channel = "my_tasker_washing_machine", topic = "routine")
        assertEquals("my_tasker_washing_machine", NotificationChannelRouter.resolveWithCustomPassthrough(env))
        val generic = NotificationEnvelope(id = "t2", channel = "alerts", topic = "hermes")
        assertEquals(FaserfNotificationChannelRegistry.CH_COMMS_GENERAL, NotificationChannelRouter.resolveWithCustomPassthrough(generic))
    }

    @Test
    fun liveUpdateAndBubbleTakePrecedenceOverKeywords() {
        assertEquals(
            FaserfNotificationChannelRegistry.CH_LIVE_UPDATES,
            NotificationChannelRouter.resolve("", "smarthome", "", TriageTier.NORMAL, isLiveUpdate = true),
        )
        assertEquals(
            FaserfNotificationChannelRegistry.CH_COMMS_BUBBLES,
            NotificationChannelRouter.resolve("", "smarthome", "", TriageTier.NORMAL, isBubble = true),
        )
    }
}
