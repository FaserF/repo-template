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
 * Organizes notifications into 5 clean OS groups with Tasker + Home Assistant parity
 * (critical DND-bypass alarms, lockscreen-public security alerts, custom Tasker channels,
 * Android 16–18 Promoted Live Updates, media, AI/comms, and system/fleet channels).
 */
object FaserfNotificationChannelRegistry {
    // 5 Channel Groups
    const val GROUP_SMARTHOME = "group_smarthome"
    const val GROUP_AUTOMATION = "group_automation"
    const val GROUP_MEDIA = "group_media"
    const val GROUP_COMMS = "group_comms"
    const val GROUP_SYSTEM = "group_system"

    // Smart Home & Home Assistant
    const val CH_HA_CRITICAL = "ha_critical"
    const val CH_HA_SECURITY = "ha_security"
    const val CH_HA_ALERTS = "ha_alerts"
    const val CH_HA_STATUS = "ha_status"

    // Tasker & Automations
    const val CH_AUTO_ALERTS = "auto_alerts"
    const val CH_AUTO_SILENT = "auto_silent"

    // Media & Live Updates
    const val CH_LIVE_UPDATES = "live_updates"
    const val CH_MEDIA_PLAYBACK = "media_playback"
    const val CH_MEDIA_DOWNLOADS = "media_downloads"

    // Wellbeing & Ergonomics
    const val CH_WELLBEING_REMINDERS = "wellbeing_reminders"
    const val CH_WELLBEING_URGENT = "wellbeing_urgent"

    // Messages & AI
    const val CH_COMMS_URGENT = "comms_urgent"
    const val CH_COMMS_GENERAL = "comms_general"
    const val CH_COMMS_BUBBLES = "comms_bubbles"

    // Fleet, Redroid & System
    const val CH_REDROID_BRIDGE = "redroid_bridge"
    const val CH_SYS_UPDATES = "sys_updates"
    const val CH_FLEET_UPDATES = "fleet_updates"
    const val CH_SYS_BRIDGE = "sys_bridge"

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
    )

    val allGroups: List<GroupSpec> = listOf(
        GroupSpec(GROUP_SMARTHOME, "Smart Home & Home Assistant", "Smart Home & Home Assistant"),
        GroupSpec(GROUP_AUTOMATION, "Tasker & Automations", "Tasker & Automationen"),
        GroupSpec(GROUP_MEDIA, "Media & Live Updates", "Medien & Live-Updates"),
        GroupSpec(GROUP_COMMS, "Messages & AI", "Nachrichten & KI"),
        GroupSpec(GROUP_SYSTEM, "Fleet & System", "Flotte & System"),
    )

    val allChannels: List<ChannelSpec> = listOf(
        ChannelSpec(CH_HA_CRITICAL, GROUP_SMARTHOME, "Critical Alarms (DND Bypass)", "Kritische Alarme (DND umgehen)", "Smoke, water leak, door alarms that bypass Do Not Disturb", "Rauch-, Wasser- und Türalarme, die Nicht stören umgehen", NotificationManager.IMPORTANCE_HIGH, bypassDnd = true, vibrate = true, publicLockscreen = true, alarmSound = true),
        ChannelSpec(CH_HA_SECURITY, GROUP_SMARTHOME, "Security & Doorbell", "Sicherheit & Klingel", "Camera snapshots, motion, and doorbell events", "Kamera-Snapshots, Bewegung und Türklingel", NotificationManager.IMPORTANCE_HIGH, vibrate = true, publicLockscreen = true),
        ChannelSpec(CH_HA_ALERTS, GROUP_SMARTHOME, "Home Alerts", "Smart-Home-Hinweise", "Standard Home Assistant notifications and reminders", "Standard-Hinweise und Erinnerungen aus Home Assistant", NotificationManager.IMPORTANCE_DEFAULT, vibrate = true),
        ChannelSpec(CH_HA_STATUS, GROUP_SMARTHOME, "Persistent HA Status", "Dauerhafter HA-Status", "Silent ongoing Home Assistant connection indicator", "Stille dauerhafte Home-Assistant-Verbindungsanzeige", NotificationManager.IMPORTANCE_MIN),
        ChannelSpec(CH_AUTO_ALERTS, GROUP_AUTOMATION, "Routine Alerts", "Routinen-Hinweise", "Interactive notifications triggered by routines", "Interaktive Hinweise aus Automationen und Routinen", NotificationManager.IMPORTANCE_DEFAULT, vibrate = true),
        ChannelSpec(CH_AUTO_SILENT, GROUP_AUTOMATION, "Routine Silent Log", "Stilles Routinen-Log", "Low-priority automation status notifications", "Unauffällige Status-Hinweise aus Automationen", NotificationManager.IMPORTANCE_LOW),
        ChannelSpec(CH_LIVE_UPDATES, GROUP_MEDIA, "Live Updates", "Live-Updates", "Ongoing timers, transit countdowns, OTA progress, and handoff", "Laufende Timer, Abfahrten, Updates und Übergaben", NotificationManager.IMPORTANCE_DEFAULT, publicLockscreen = true),
        ChannelSpec(CH_MEDIA_PLAYBACK, GROUP_MEDIA, "Media Playback & Cast", "Medienwiedergabe & Cast", "Playback controls, casting, and Ambilight sync", "Wiedergabesteuerung, Cast und Ambilight-Sync", NotificationManager.IMPORTANCE_LOW),
        ChannelSpec(CH_MEDIA_DOWNLOADS, GROUP_MEDIA, "Offline Downloads", "Offline-Downloads", "Cinema, music, and media download progress", "Fortschritt für Cinema-, Musik- und Medien-Downloads", NotificationManager.IMPORTANCE_LOW),
        ChannelSpec(CH_WELLBEING_REMINDERS, GROUP_AUTOMATION, "Wellbeing & Posture Reminders", "Wohlbefinden & Haltung", "Stand-up, 20-20-20 eye care, and hydration nudges", "Aufsteh-, 20-20-20-Augen- und Trink-Erinnerungen", NotificationManager.IMPORTANCE_DEFAULT, vibrate = true),
        ChannelSpec(CH_WELLBEING_URGENT, GROUP_AUTOMATION, "Urgent Break & Shorts Limits", "Dringende Pausen & Shorts-Limits", "Escalated break reminders and Shorts doomscroll alerts", "Eskalierte Pausen- und Shorts-Limit-Warnungen", NotificationManager.IMPORTANCE_HIGH, vibrate = true),
        ChannelSpec(CH_COMMS_URGENT, GROUP_COMMS, "Urgent AI & Approvals", "Dringende KI- & Freigabe-Prompts", "Telegram/Hermes approval requests and urgent alerts", "Dringende Freigabeanfragen und wichtige Hinweise", NotificationManager.IMPORTANCE_HIGH, vibrate = true),
        ChannelSpec(CH_COMMS_GENERAL, GROUP_COMMS, "Hermes & Messages", "Hermes & Nachrichten", "Standard assistant replies and push messages", "Standard-Antworten des Assistenten und Push-Nachrichten", NotificationManager.IMPORTANCE_DEFAULT),
        ChannelSpec(CH_COMMS_BUBBLES, GROUP_COMMS, "Chat Bubbles", "Chat-Bubbles", "Bubble-enabled conversations and quick replies", "Konversationen mit Bubble-Unterstützung und Schnellantworten", NotificationManager.IMPORTANCE_HIGH, vibrate = true, allowBubbles = true),
        ChannelSpec(CH_REDROID_BRIDGE, GROUP_SYSTEM, "Redroid Virtual Android", "Redroid Virtuelles Android", "Translated notifications from virtual Redroid testbeds", "Übersetzte Benachrichtigungen aus virtuellen Redroid-Geräten", NotificationManager.IMPORTANCE_DEFAULT),
        ChannelSpec(CH_SYS_UPDATES, GROUP_SYSTEM, "App & System Updates", "App- & System-Updates", "Available launcher updates and install confirmations", "Verfügbare Launcher-Updates und Installationsbestätigungen", NotificationManager.IMPORTANCE_DEFAULT),
        ChannelSpec(CH_FLEET_UPDATES, GROUP_SYSTEM, "Fleet & Managed App Updates", "Flotten- & App-Updates", "Available Morphe, catalog, plugin, and fleet updates", "Verfügbare Morphe-, Katalog-, Plugin- und Flotten-Updates", NotificationManager.IMPORTANCE_DEFAULT),
        ChannelSpec(CH_SYS_BRIDGE, GROUP_SYSTEM, "Background Bridge & Link", "Hintergrund-Bridge & Link", "Persistent MQTT bridge and Phone Link foreground service", "Dauerhafte MQTT-Bridge und Phone-Link-Hintergrunddienst", NotificationManager.IMPORTANCE_LOW),
    )

    fun registerAll(context: Context, isGerman: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        allGroups.forEach { g ->
            nm.createNotificationChannelGroup(NotificationChannelGroup(g.id, if (isGerman) g.nameDe else g.nameEn))
        }
        allChannels.forEach { spec ->
            val ch = NotificationChannel(spec.id, if (isGerman) spec.nameDe else spec.nameEn, spec.importance).apply {
                group = spec.groupId
                description = if (isGerman) spec.descDe else spec.descEn
                enableVibration(spec.vibrate)
                if (spec.bypassDnd) setBypassDnd(true)
                if (spec.publicLockscreen) lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                if (spec.allowBubbles && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setAllowBubbles(true)
                }
                if (spec.alarmSound) {
                    val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    setSound(uri, attrs)
                }
            }
            nm.createNotificationChannel(ch)
        }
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return safeId
            if (nm.getNotificationChannel(safeId) == null) {
                nm.createNotificationChannelGroup(NotificationChannelGroup(GROUP_AUTOMATION, "Tasker & Automations"))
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
}
