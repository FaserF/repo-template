// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.TriageTier

/**
 * Pure, deterministic resolver mapping incoming [NotificationEnvelope]s and raw
 * hub/push payloads onto canonical [FaserfNotificationChannelRegistry] channel IDs.
 */
object NotificationChannelRouter {
    private val LEGACY_ALIASES: Map<String, String> = mapOf(
        "updates" to FaserfNotificationChannelRegistry.CH_SYS_UPDATES,
        "system_updates" to FaserfNotificationChannelRegistry.CH_SYS_UPDATES,
        "faserf_ha_updates" to FaserfNotificationChannelRegistry.CH_SYS_UPDATES,
        "fleet" to FaserfNotificationChannelRegistry.CH_FLEET_UPDATES,
        "fleet_updates" to FaserfNotificationChannelRegistry.CH_FLEET_UPDATES,
        "doorbell" to FaserfNotificationChannelRegistry.CH_HA_SECURITY,
        "security" to FaserfNotificationChannelRegistry.CH_HA_SECURITY,
        "camera" to FaserfNotificationChannelRegistry.CH_HA_SECURITY,
        "automation_doorbell_chime" to FaserfNotificationChannelRegistry.CH_HA_SECURITY,
        "digest" to FaserfNotificationChannelRegistry.CH_DIGEST_SILENT,
        "launcher_ai_digest" to FaserfNotificationChannelRegistry.CH_DIGEST_SILENT,
        "scheduled_summary" to FaserfNotificationChannelRegistry.CH_DIGEST_SCHEDULED,
        "launcher_scheduled_summary" to FaserfNotificationChannelRegistry.CH_DIGEST_SCHEDULED,
        "downloads" to FaserfNotificationChannelRegistry.CH_MEDIA_DOWNLOADS,
        "cinema_downloads" to FaserfNotificationChannelRegistry.CH_MEDIA_DOWNLOADS,
        "video_hub_downloads" to FaserfNotificationChannelRegistry.CH_MEDIA_DOWNLOADS,
        "faserf_media_downloads" to FaserfNotificationChannelRegistry.CH_MEDIA_DOWNLOADS,
        "cast" to FaserfNotificationChannelRegistry.CH_MEDIA_CAST,
        "ambilight" to FaserfNotificationChannelRegistry.CH_MEDIA_CAST,
        "ambilight_capture" to FaserfNotificationChannelRegistry.CH_MEDIA_CAST,
        "faserf_phone_cast" to FaserfNotificationChannelRegistry.CH_MEDIA_CAST,
        "faserf_tv_cast" to FaserfNotificationChannelRegistry.CH_MEDIA_CAST,
        "redroid" to FaserfNotificationChannelRegistry.CH_REDROID_BRIDGE,
        "virtual_android" to FaserfNotificationChannelRegistry.CH_REDROID_BRIDGE,
        "virtual_android_bridge" to FaserfNotificationChannelRegistry.CH_REDROID_BRIDGE,
        "confirm" to FaserfNotificationChannelRegistry.CH_AUTO_CONFIRMATIONS,
        "confirmation" to FaserfNotificationChannelRegistry.CH_AUTO_CONFIRMATIONS,
        "automation_confirmations" to FaserfNotificationChannelRegistry.CH_AUTO_CONFIRMATIONS,
        "sim_failover" to FaserfNotificationChannelRegistry.CH_AUTO_CONFIRMATIONS,
        "automation_sim_failover" to FaserfNotificationChannelRegistry.CH_AUTO_CONFIRMATIONS,
        "agent" to FaserfNotificationChannelRegistry.CH_COMMS_URGENT,
        "agy_agent_attention" to FaserfNotificationChannelRegistry.CH_COMMS_URGENT,
        "approval" to FaserfNotificationChannelRegistry.CH_COMMS_URGENT,
        "eye_care" to FaserfNotificationChannelRegistry.CH_WELLBEING_REMINDERS,
        "wellbeing" to FaserfNotificationChannelRegistry.CH_WELLBEING_REMINDERS,
        "flick_home_assistant" to FaserfNotificationChannelRegistry.CH_HA_STATUS,
        "ha_connection" to FaserfNotificationChannelRegistry.CH_HA_STATUS,
        "faserf_mqtt_bridge" to FaserfNotificationChannelRegistry.CH_SYS_BRIDGE,
        "ha_mqtt_bridge" to FaserfNotificationChannelRegistry.CH_SYS_BRIDGE,
        "faserf_phone_link" to FaserfNotificationChannelRegistry.CH_SYS_BRIDGE,
    )

    private val GENERIC_CHANNEL_HINTS: Set<String> = setOf(
        "", "alerts", "smarthome_alerts", "faserf_ha_alerts", "default", "general",
    )

    /** Resolves a canonical channel ID for [envelope], optionally honoring [explicitChannel]. */
    fun resolve(envelope: NotificationEnvelope, explicitChannel: String = ""): String {
        val ext = Android18StyleBuilder.extractExtras(envelope)
        val candidate = explicitChannel.trim()
            .ifBlank { ext.channelId.trim() }
            .ifBlank { envelope.channel.trim() }
        val isCritical = envelope.triageTier == TriageTier.CRITICAL || envelope.escalation?.requireAck == true
        val hasLiveCardProgress = envelope.liveCard?.progress in 0..99
        val isLive = ext.promotedLiveUpdate || hasLiveCardProgress
        val hasCamera = envelope.cameraEntityId.isNotBlank() || envelope.snapshotUrl.isNotBlank()
        val isSilent = envelope.isSilentHud || envelope.triageTier == TriageTier.SILENT || envelope.triageTier == TriageTier.AMBIENT
        return resolve(
            explicitChannel = candidate,
            topic = envelope.topic,
            badge = envelope.badge,
            triageTier = envelope.triageTier,
            isCriticalEscalation = isCritical,
            isLiveUpdate = isLive,
            isBubble = ext.bubble,
            hasCameraOrSnapshot = hasCamera,
            isSilent = isSilent,
            sourceSurface = envelope.sourceSurface,
            sourcePluginId = envelope.sourcePluginId,
        )
    }

    /**
     * Resolves a canonical channel ID from raw metadata.
     * Note: [explicitChannel] values that are not generic hints, not legacy aliases, and not
     * canonical IDs are passed through verbatim only when requested via [resolveWithCustomPassthrough].
     */
    fun resolve(
        explicitChannel: String,
        topic: String,
        badge: String,
        triageTier: TriageTier,
        isCriticalEscalation: Boolean = false,
        isLiveUpdate: Boolean = false,
        isBubble: Boolean = false,
        hasCameraOrSnapshot: Boolean = false,
        isSilent: Boolean = false,
        sourceSurface: String = "",
        sourcePluginId: String = "",
    ): String {
        // 1. Critical alarms always bypass DND via ha_critical.
        if (triageTier == TriageTier.CRITICAL || isCriticalEscalation) {
            return FaserfNotificationChannelRegistry.CH_HA_CRITICAL
        }

        val cleanExplicit = explicitChannel.trim().lowercase()

        // 2. Canonical registry channel ID passthrough.
        if (cleanExplicit.isNotEmpty() && FaserfNotificationChannelRegistry.specFor(cleanExplicit) != null) {
            return cleanExplicit
        }

        // 3. Legacy alias mapping.
        LEGACY_ALIASES[cleanExplicit]?.let { return it }

        // 4. Rich capability promotion.
        if (isLiveUpdate) return FaserfNotificationChannelRegistry.CH_LIVE_UPDATES
        if (isBubble) return FaserfNotificationChannelRegistry.CH_COMMS_BUBBLES

        // 5. Semantic keyword classification.
        val corpus = "$topic $badge $sourceSurface $sourcePluginId".lowercase()
        val isQuiet = isSilent || triageTier == TriageTier.SILENT || triageTier == TriageTier.AMBIENT

        if (hasCameraOrSnapshot || corpus.containsAny("doorbell", "klingel", "security", "sicherheit", "camera", "kamera", "motion", "alarm", "lock", "intrusion")) {
            return FaserfNotificationChannelRegistry.CH_HA_SECURITY
        }
        if (corpus.containsAny("wellbeing", "eyecare", "eye_care", "posture", "hydration", "shorts_limit", "break")) {
            return if (triageTier == TriageTier.URGENT) {
                FaserfNotificationChannelRegistry.CH_WELLBEING_URGENT
            } else {
                FaserfNotificationChannelRegistry.CH_WELLBEING_REMINDERS
            }
        }
        if (triageTier == TriageTier.DIGEST || corpus.containsAny("digest", "summary", "noise_janitor")) {
            return if (corpus.contains("scheduled")) {
                FaserfNotificationChannelRegistry.CH_DIGEST_SCHEDULED
            } else {
                FaserfNotificationChannelRegistry.CH_DIGEST_SILENT
            }
        }
        if (corpus.containsAny("fleet", "morphe", "plugin_update", "catalog")) {
            return FaserfNotificationChannelRegistry.CH_FLEET_UPDATES
        }
        if (corpus.containsAny("update", "ota", "release")) {
            return FaserfNotificationChannelRegistry.CH_SYS_UPDATES
        }
        if (corpus.containsAny("download", "offline_sync")) {
            return FaserfNotificationChannelRegistry.CH_MEDIA_DOWNLOADS
        }
        if (corpus.containsAny("cast", "ambilight", "screen_mirror")) {
            return FaserfNotificationChannelRegistry.CH_MEDIA_CAST
        }
        if (corpus.containsAny("media", "music", "playback", "cinema", "video")) {
            return FaserfNotificationChannelRegistry.CH_MEDIA_PLAYBACK
        }
        if (corpus.containsAny("redroid", "virtual_android", "cloud_phone")) {
            return FaserfNotificationChannelRegistry.CH_REDROID_BRIDGE
        }
        if (corpus.containsAny("confirm", "failover", "sim_")) {
            return FaserfNotificationChannelRegistry.CH_AUTO_CONFIRMATIONS
        }
        if (corpus.containsAny("routine", "automation", "tasker")) {
            return if (isQuiet) {
                FaserfNotificationChannelRegistry.CH_AUTO_SILENT
            } else {
                FaserfNotificationChannelRegistry.CH_AUTO_ALERTS
            }
        }
        if (corpus.containsAny("agent", "antigravity", "approval", "hermes", "telegram", "chat", "message", "comms", "ai")) {
            return if (triageTier == TriageTier.URGENT || corpus.containsAny("approval", "agent", "attention")) {
                FaserfNotificationChannelRegistry.CH_COMMS_URGENT
            } else {
                FaserfNotificationChannelRegistry.CH_COMMS_GENERAL
            }
        }

        return if (isQuiet) {
            FaserfNotificationChannelRegistry.CH_HA_STATUS
        } else {
            FaserfNotificationChannelRegistry.CH_HA_ALERTS
        }
    }

    /**
     * Same as [resolve], but preserves an explicit user/Tasker custom channel ID that is
     * neither a generic hint nor a retired legacy alias.
     */
    fun resolveWithCustomPassthrough(envelope: NotificationEnvelope, explicitChannel: String = ""): String {
        val isCritical = envelope.triageTier == TriageTier.CRITICAL || envelope.escalation?.requireAck == true
        if (isCritical) return FaserfNotificationChannelRegistry.CH_HA_CRITICAL
        val ext = Android18StyleBuilder.extractExtras(envelope)
        val raw = explicitChannel.trim()
            .ifBlank { ext.channelId.trim() }
            .ifBlank { envelope.channel.trim() }
        val lower = raw.lowercase()
        if (lower.isNotEmpty() && lower !in GENERIC_CHANNEL_HINTS &&
            lower !in LEGACY_ALIASES && FaserfNotificationChannelRegistry.specFor(lower) == null
        ) {
            return raw
        }
        return resolve(envelope, explicitChannel)
    }

    /** Human-readable group title for summary notifications derived from a canonical channel ID. */
    fun groupTitleForChannel(channelId: String, isGerman: Boolean = false): String {
        val spec = FaserfNotificationChannelRegistry.specFor(channelId)
        val group = spec?.let { FaserfNotificationChannelRegistry.groupSpecFor(it.groupId) }
        return if (group != null) {
            if (isGerman) group.nameDe else group.nameEn
        } else {
            if (isGerman) "Automationen & Routinen" else "Automations & Routines"
        }
    }

    private fun String.containsAny(vararg needles: String): Boolean = needles.any { this.contains(it) }
}
