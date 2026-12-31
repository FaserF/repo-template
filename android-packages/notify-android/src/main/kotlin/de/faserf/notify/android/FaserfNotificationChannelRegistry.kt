// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build

/**
 * Centralized Android NotificationChannelGroup & NotificationChannel registry for all FaserF apps.
 * Organizes notifications into 6 clean OS groups (22 semantic channels) modeled after Android
 * System UI / Home Assistant Companion: critical DND-bypass alarms (strictly `ha_critical`),
 * lockscreen-public security alerts, automation confirmations, wellbeing & digests,
 * Android 16–18 Promoted Live Updates, cast/media/downloads, AI/comms, and system/fleet channels.
 */
object FaserfNotificationChannelRegistry {
    private const val PREFS_MIGRATIONS = "faserf_notify_channel_migrations"
    private const val KEY_MIGRATION_V2 = "migration_v2_done"
    private const val KEY_MIGRATION_V3 = "migration_v3_done"

    // 6 Channel Groups
    const val GROUP_SMARTHOME = "group_smarthome"
    const val GROUP_AUTOMATION = "group_automation"
    const val GROUP_WELLBEING = "group_wellbeing"
    const val GROUP_MEDIA = "group_media"
    const val GROUP_COMMS = "group_comms"
    const val GROUP_SYSTEM = "group_system"

    // Smart Home & Home Assistant (4)
    const val CH_HA_CRITICAL = "ha_critical"
    const val CH_HA_SECURITY = "ha_security"
    const val CH_HA_ALERTS = "ha_alerts"
    const val CH_HA_STATUS = "ha_status"

    // Automations & Routines (3)
    const val CH_AUTO_CONFIRMATIONS = "auto_confirmations"
    const val CH_AUTO_ALERTS = "auto_alerts"
    const val CH_AUTO_SILENT = "auto_silent"

    // Wellbeing & Digests (4)
    const val CH_WELLBEING_URGENT = "wellbeing_urgent"
    const val CH_WELLBEING_REMINDERS = "wellbeing_reminders"
    const val CH_DIGEST_SILENT = "digest_silent"
    const val CH_DIGEST_SCHEDULED = "digest_scheduled"

    // Media, Cast & Live Updates (4)
    const val CH_LIVE_UPDATES = "live_updates"
    const val CH_MEDIA_PLAYBACK = "media_playback"
    const val CH_MEDIA_CAST = "media_cast"
    const val CH_MEDIA_DOWNLOADS = "media_downloads"

    // Messages & AI (3)
    const val CH_COMMS_URGENT = "comms_urgent"
    const val CH_COMMS_BUBBLES = "comms_bubbles"
    const val CH_COMMS_GENERAL = "comms_general"

    // Updates, Devices & System (4)
    const val CH_SYS_UPDATES = "sys_updates"
    const val CH_FLEET_UPDATES = "fleet_updates"
    const val CH_REDROID_BRIDGE = "redroid_bridge"
    const val CH_SYS_BRIDGE = "sys_bridge_quiet"

    /** Retired ad-hoc and legacy catch-all channel IDs removed during one-time migration. */
    val LEGACY_CHANNEL_IDS: Set<String> = setOf(
        "flick_home_assistant",
        "ha_connection",
        "faserf_mqtt_bridge",
        "ha_mqtt_bridge",
        "faserf_phone_link",
        "ambilight_capture",
        "faserf_phone_cast",
        "faserf_tv_cast",
        "cinema_downloads",
        "video_hub_downloads",
        "faserf_media_downloads",
        "virtual_android_bridge",
        "agy_agent_attention",
        "automation_confirmations",
        "automation_sim_failover",
        "automation_doorbell_chime",
        "launcher_ai_digest",
        "launcher_scheduled_summary",
        "faserf_ha_alerts",
        "faserf_ha_updates",
        "smarthome_alerts",
        "system_updates",
        "sys_bridge",
    )

    data class GroupSpec(val id: String, val nameEn: String, val nameDe: String)
    data class ChannelSpec(
        val id: String,
        val groupId: String,
        val nameEn: String,
        val nameDe: String,
        val descEn: String,
        val descDe: String,
        val importance: Int,
        val bypassDnd: Boolean = false,
        val vibrate: Boolean = false,
        val publicLockscreen: Boolean = false,
        val alarmSound: Boolean = false,
        val allowBubbles: Boolean = false,
        val silent: Boolean = false,
        val showBadge: Boolean = true,
    )

    val allGroups: List<GroupSpec> = listOf(
        GroupSpec(GROUP_SMARTHOME, "Smart Home & Home Assistant", "Smart Home & Home Assistant"),
        GroupSpec(GROUP_AUTOMATION, "Automations & Routines", "Automationen & Routinen"),
        GroupSpec(GROUP_WELLBEING, "Wellbeing & Digests", "Wohlbefinden & Zusammenfassungen"),
        GroupSpec(GROUP_MEDIA, "Media, Cast & Live Updates", "Medien, Cast & Live-Updates"),
        GroupSpec(GROUP_COMMS, "Messages & AI", "Nachrichten & KI"),
        GroupSpec(GROUP_SYSTEM, "Updates, Devices & System", "Updates, Geräte & System"),
    )

    val allChannels: List<ChannelSpec> = listOf(
        // Smart Home & Home Assistant
        ChannelSpec(CH_HA_CRITICAL, GROUP_SMARTHOME, "Critical Alarms (DND Bypass)", "Kritische Alarme (DND umgehen)", "Smoke, water leak, door alarms that bypass Do Not Disturb", "Rauch-, Wasser- und Türalarme, die Nicht stören umgehen", NotificationManager.IMPORTANCE_HIGH, bypassDnd = true, vibrate = true, publicLockscreen = true, alarmSound = true),
        ChannelSpec(CH_HA_SECURITY, GROUP_SMARTHOME, "Security & Doorbell", "Sicherheit & Klingel", "Camera snapshots, motion, and doorbell events", "Kamera-Snapshots, Bewegung und Türklingel", NotificationManager.IMPORTANCE_HIGH, vibrate = true, publicLockscreen = true),
        ChannelSpec(CH_HA_ALERTS, GROUP_SMARTHOME, "Home Alerts", "Smart-Home-Hinweise", "Standard Home Assistant notifications and reminders", "Standard-Hinweise und Erinnerungen aus Home Assistant", NotificationManager.IMPORTANCE_DEFAULT, vibrate = true),
        ChannelSpec(CH_HA_STATUS, GROUP_SMARTHOME, "Persistent HA Status", "Dauerhafter HA-Status", "Silent ongoing Home Assistant connection indicator", "Stille dauerhafte Home-Assistant-Verbindungsanzeige", NotificationManager.IMPORTANCE_MIN, silent = true, showBadge = false),
        // Automations & Routines
        ChannelSpec(CH_AUTO_CONFIRMATIONS, GROUP_AUTOMATION, "Routine Confirmations & Failover", "Routinen-Bestätigungen & Failover", "Action approvals and SIM failover alerts from automations", "Freigabeanfragen und SIM-Failover-Warnungen aus Automationen", NotificationManager.IMPORTANCE_HIGH, vibrate = true),
        ChannelSpec(CH_AUTO_ALERTS, GROUP_AUTOMATION, "Routine Alerts", "Routinen-Hinweise", "Interactive notifications triggered by routines", "Interaktive Hinweise aus Automationen und Routinen", NotificationManager.IMPORTANCE_DEFAULT, vibrate = true),
        ChannelSpec(CH_AUTO_SILENT, GROUP_AUTOMATION, "Routine Silent Log", "Stilles Routinen-Log", "Low-priority automation status notifications", "Unauffällige Status-Hinweise aus Automationen", NotificationManager.IMPORTANCE_LOW, silent = true, showBadge = false),
        // Wellbeing & Digests
        ChannelSpec(CH_WELLBEING_URGENT, GROUP_WELLBEING, "Urgent Break & Shorts Limits", "Dringende Pausen & Shorts-Limits", "Escalated break reminders and Shorts doomscroll alerts", "Eskalierte Pausen- und Shorts-Limit-Warnungen", NotificationManager.IMPORTANCE_HIGH, vibrate = true),
        ChannelSpec(CH_WELLBEING_REMINDERS, GROUP_WELLBEING, "Wellbeing & Posture Reminders", "Wohlbefinden & Haltung", "Stand-up, 20-20-20 eye care, and hydration nudges", "Aufsteh-, 20-20-20-Augen- und Trink-Erinnerungen", NotificationManager.IMPORTANCE_DEFAULT, vibrate = true),
        ChannelSpec(CH_DIGEST_SILENT, GROUP_WELLBEING, "Silent AI Digest", "Stille KI-Zusammenfassung", "Quietly grouped low-noise notifications and digests", "Lautlos gruppierte Hinweise und KI-Zusammenfassungen", NotificationManager.IMPORTANCE_LOW, silent = true, showBadge = true),
        ChannelSpec(CH_DIGEST_SCHEDULED, GROUP_WELLBEING, "Scheduled Summary", "Geplante Übersicht", "Periodic notification summaries at configured times", "Regelmäßige Benachrichtigungs-Übersichten zu festen Zeiten", NotificationManager.IMPORTANCE_DEFAULT, showBadge = true),
        // Media, Cast & Live Updates
        ChannelSpec(CH_LIVE_UPDATES, GROUP_MEDIA, "Live Updates", "Live-Updates", "Ongoing timers, transit countdowns, OTA progress, and handoff", "Laufende Timer, Abfahrten, Updates und Übergaben", NotificationManager.IMPORTANCE_DEFAULT, publicLockscreen = true),
        ChannelSpec(CH_MEDIA_PLAYBACK, GROUP_MEDIA, "Media Playback", "Medienwiedergabe", "Audio and video playback controls", "Wiedergabesteuerung für Audio und Video", NotificationManager.IMPORTANCE_LOW, silent = true, showBadge = false),
        ChannelSpec(CH_MEDIA_CAST, GROUP_MEDIA, "Screen Cast & Ambilight", "Screen-Cast & Ambilight", "Ongoing screen mirroring, TV cast, and Ambilight sync", "Laufendes Screen-Mirroring, TV-Cast und Ambilight-Sync", NotificationManager.IMPORTANCE_LOW, silent = true, showBadge = false),
        ChannelSpec(CH_MEDIA_DOWNLOADS, GROUP_MEDIA, "Offline Downloads", "Offline-Downloads", "Cinema, music, and video download progress", "Fortschritt für Cinema-, Musik- und Video-Downloads", NotificationManager.IMPORTANCE_LOW, silent = true, showBadge = false),
        // Messages & AI
        ChannelSpec(CH_COMMS_URGENT, GROUP_COMMS, "Urgent AI & Approvals", "Dringende KI- & Freigabe-Prompts", "Agent attention, Telegram/Hermes approvals, and urgent alerts", "Agenten-Eingaben, Freigabeanfragen und wichtige Hinweise", NotificationManager.IMPORTANCE_HIGH, vibrate = true),
        ChannelSpec(CH_COMMS_BUBBLES, GROUP_COMMS, "Chat Bubbles", "Chat-Bubbles", "Bubble-enabled conversations and quick replies", "Konversationen mit Bubble-Unterstützung und Schnellantworten", NotificationManager.IMPORTANCE_HIGH, vibrate = true, allowBubbles = true),
        ChannelSpec(CH_COMMS_GENERAL, GROUP_COMMS, "Hermes & Messages", "Hermes & Nachrichten", "Standard assistant replies and push messages", "Standard-Antworten des Assistenten und Push-Nachrichten", NotificationManager.IMPORTANCE_DEFAULT),
        // Updates, Devices & System
        ChannelSpec(CH_SYS_UPDATES, GROUP_SYSTEM, "App & System Updates", "App- & System-Updates", "Available launcher updates and install confirmations", "Verfügbare Launcher-Updates und Installationsbestätigungen", NotificationManager.IMPORTANCE_DEFAULT),
        ChannelSpec(CH_FLEET_UPDATES, GROUP_SYSTEM, "Fleet & Managed App Updates", "Flotten- & App-Updates", "Available Morphe, catalog, plugin, and fleet updates", "Verfügbare Morphe-, Katalog-, Plugin- und Flotten-Updates", NotificationManager.IMPORTANCE_DEFAULT),
        ChannelSpec(CH_REDROID_BRIDGE, GROUP_SYSTEM, "Cloud Phone & Redroid", "Cloud Phone & Redroid", "Translated notifications from virtual Redroid devices", "Übersetzte Benachrichtigungen aus virtuellen Redroid-Geräten", NotificationManager.IMPORTANCE_DEFAULT),
        ChannelSpec(CH_SYS_BRIDGE, GROUP_SYSTEM, "Background Bridge & Link", "Hintergrund-Bridge & Link", "Silent persistent MQTT bridge and Phone Link status (hidden when healthy)", "Stiller MQTT-Bridge- & Phone-Link-Status (im Statusbalken ausgeblendet)", NotificationManager.IMPORTANCE_MIN, silent = true, showBadge = false),
    )

    private val channelsById: Map<String, ChannelSpec> = allChannels.associateBy { it.id }
    private val groupsById: Map<String, GroupSpec> = allGroups.associateBy { it.id }

    fun specFor(channelId: String): ChannelSpec? = channelsById[channelId.trim()]

    fun groupSpecFor(groupId: String): GroupSpec? = groupsById[groupId.trim()]

    fun channelsForGroup(groupId: String): List<ChannelSpec> = allChannels.filter { it.groupId == groupId }

    fun registerAll(context: Context, isGerman: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        allGroups.forEach { g ->
            nm.createNotificationChannelGroup(NotificationChannelGroup(g.id, if (isGerman) g.nameDe else g.nameEn))
        }
        allChannels.forEach { spec ->
            nm.createNotificationChannel(buildChannel(spec, isGerman))
        }
    }

    /** Ensures a canonical channel exists with its proper OS group, or falls back to a custom Tasker channel. */
    fun ensureChannel(context: Context, channelId: String, isGerman: Boolean = false): String {
        val safeId = channelId.trim().ifBlank { CH_AUTO_ALERTS }
        val spec = specFor(safeId) ?: return ensureCustomChannel(context, safeId, safeId)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return safeId
            groupSpecFor(spec.groupId)?.let { g ->
                nm.createNotificationChannelGroup(NotificationChannelGroup(g.id, if (isGerman) g.nameDe else g.nameEn))
            }
            if (nm.getNotificationChannel(spec.id) == null) {
                nm.createNotificationChannel(buildChannel(spec, isGerman))
            }
        }
        return spec.id
    }

    /** Dynamically creates or returns a Tasker/user-defined channel under `group_automation`. */
    fun ensureCustomChannel(
        context: Context,
        channelId: String,
        name: String,
        importance: Int = NotificationManager.IMPORTANCE_DEFAULT,
        bypassDnd: Boolean = false,
    ): String {
        val safeId = channelId.trim().ifBlank { CH_AUTO_ALERTS }
        if (specFor(safeId) != null) {
            return ensureChannel(context, safeId)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return safeId
            if (nm.getNotificationChannel(safeId) == null) {
                nm.createNotificationChannelGroup(NotificationChannelGroup(GROUP_AUTOMATION, "Automations & Routines"))
                nm.createNotificationChannel(
                    NotificationChannel(safeId, name.ifBlank { safeId }, importance.coerceIn(NotificationManager.IMPORTANCE_MIN, NotificationManager.IMPORTANCE_HIGH)).apply {
                        group = GROUP_AUTOMATION
                        if (bypassDnd) setBypassDnd(true)
                    },
                )
            }
        }
        return safeId
    }

    /**
     * One-time idempotent startup migration deleting retired ad-hoc channel IDs and
     * (optionally) pre-registered unused `vapp_*` channels and groups.
     */
    fun pruneLegacyChannels(
        context: Context,
        extraLegacyIds: Collection<String> = emptyList(),
        pruneUnusedVirtualApps: Boolean = true,
    ): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return 0
        val prefs = context.getSharedPreferences(PREFS_MIGRATIONS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_MIGRATION_V3, false)) return 0
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return 0
        val toDelete = LinkedHashSet<String>()
        toDelete.addAll(LEGACY_CHANNEL_IDS)
        toDelete.addAll(extraLegacyIds)
        if (pruneUnusedVirtualApps && !prefs.getBoolean(KEY_MIGRATION_V2, false)) {
            VirtualAppNotificationRegistry.defaultSpecs.forEach { toDelete.add(it.channelId) }
        }
        var deleted = 0
        toDelete.forEach { id ->
            if (id !in channelsById && runCatching { nm.getNotificationChannel(id) != null }.getOrDefault(false)) {
                runCatching {
                    nm.deleteNotificationChannel(id)
                    deleted++
                }
            }
        }
        if (pruneUnusedVirtualApps && !prefs.getBoolean(KEY_MIGRATION_V2, false)) {
            runCatching { nm.deleteNotificationChannelGroup(VirtualAppNotificationRegistry.GROUP_VAPP_CORE) }
            runCatching { nm.deleteNotificationChannelGroup(VirtualAppNotificationRegistry.GROUP_VAPP_HERMES) }
        }
        prefs.edit().putBoolean(KEY_MIGRATION_V2, true).putBoolean(KEY_MIGRATION_V3, true).apply()
        return deleted
    }

    private fun buildChannel(spec: ChannelSpec, isGerman: Boolean): NotificationChannel =
        NotificationChannel(spec.id, if (isGerman) spec.nameDe else spec.nameEn, spec.importance).apply {
            group = spec.groupId
            description = if (isGerman) spec.descDe else spec.descEn
            setShowBadge(spec.showBadge)
            if (spec.silent) {
                setSound(null, null)
                enableLights(false)
                enableVibration(false)
            } else {
                enableVibration(spec.vibrate)
            }
            if (spec.bypassDnd) setBypassDnd(true)
            if (spec.publicLockscreen) lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            if (spec.allowBubbles && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setAllowBubbles(true)
            }
            if (spec.alarmSound && !spec.silent) {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                setSound(uri, attrs)
            }
        }
}
