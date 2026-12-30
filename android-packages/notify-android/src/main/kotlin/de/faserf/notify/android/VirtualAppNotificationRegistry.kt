// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Pure descriptor allowing `notify-android` to register dedicated per-Virtual-App
 * `NotificationChannel`s and track unread badges without depending on `virtual-apps-core`.
 */
data class VirtualAppChannelSpec(
    val appId: String,
    val titleEn: String,
    val titleDe: String,
    val channelId: String = "vapp_$appId",
    val groupId: String = VirtualAppNotificationRegistry.GROUP_VAPP_CORE,
    val importance: Int = NotificationManager.IMPORTANCE_DEFAULT,
    val supportsLiveUpdates: Boolean = false,
    val supportsBubbles: Boolean = false,
    val supportsBadge: Boolean = true,
    val accentColorArgb: Int = 0xFF0F172A.toInt(),
)

/**
 * Manages per-Virtual-App `NotificationChannelGroup`s (`group_vapp_core`, `group_vapp_hermes`),
 * dedicated channels (`vapp_<id>`) for all 25 Virtual Apps, and live unread badge counts.
 */
object VirtualAppNotificationRegistry {
    const val GROUP_VAPP_CORE = "group_vapp_core"
    const val GROUP_VAPP_HERMES = "group_vapp_hermes"

    val defaultSpecs: List<VirtualAppChannelSpec> = listOf(
        // 13 Core Virtual Apps
        VirtualAppChannelSpec("settings", "Settings", "Einstellungen", importance = NotificationManager.IMPORTANCE_LOW, accentColorArgb = 0xFF334155.toInt()),
        VirtualAppChannelSpec("tv_remote", "Remote", "Fernbedienung", importance = NotificationManager.IMPORTANCE_LOW, supportsBadge = false, accentColorArgb = 0xFF0891B2.toInt()),
        VirtualAppChannelSpec("media", "Media", "Medien", supportsLiveUpdates = true, accentColorArgb = 0xFF4F46E5.toInt()),
        VirtualAppChannelSpec("music", "Music", "Musik", importance = NotificationManager.IMPORTANCE_LOW, supportsLiveUpdates = true, accentColorArgb = 0xFF059669.toInt()),
        VirtualAppChannelSpec("shorts", "Shorts", "Shorts", accentColorArgb = 0xFFE11D48.toInt()),
        VirtualAppChannelSpec("hermes", "Hermes", "Hermes", importance = NotificationManager.IMPORTANCE_HIGH, supportsBubbles = true, accentColorArgb = 0xFF2563EB.toInt()),
        VirtualAppChannelSpec("agents", "Agents", "Agenten", accentColorArgb = 0xFF7C3AED.toInt()),
        VirtualAppChannelSpec("integrations", "Plugins", "Plugins", importance = NotificationManager.IMPORTANCE_LOW, accentColorArgb = 0xFF0D9488.toInt()),
        VirtualAppChannelSpec("updates", "Updates", "Updates", supportsLiveUpdates = true, accentColorArgb = 0xFF16A34A.toInt()),
        VirtualAppChannelSpec("store", "Store", "Store", accentColorArgb = 0xFF1D4ED8.toInt()),
        VirtualAppChannelSpec("messaging_hub", "Messages", "Nachrichten", importance = NotificationManager.IMPORTANCE_HIGH, supportsBubbles = true, accentColorArgb = 0xFF0284C7.toInt()),
        VirtualAppChannelSpec("google_home", "Google Home", "Google Home", accentColorArgb = 0xFF0EA5E9.toInt()),
        VirtualAppChannelSpec("virtual_android", "Cloud Phone", "Cloud Phone", accentColorArgb = 0xFF3B82F6.toInt()),
        // 12 Hermes Domain Virtual Apps
        VirtualAppChannelSpec("chats", "Chats", "Chats", groupId = GROUP_VAPP_HERMES, importance = NotificationManager.IMPORTANCE_HIGH, supportsBubbles = true, accentColorArgb = 0xFF2563EB.toInt()),
        VirtualAppChannelSpec("monitor", "Monitor", "Monitor", groupId = GROUP_VAPP_HERMES, supportsLiveUpdates = true, accentColorArgb = 0xFF0891B2.toInt()),
        VirtualAppChannelSpec("automations", "Routines", "Routinen", groupId = GROUP_VAPP_HERMES, accentColorArgb = 0xFFD97706.toInt()),
        VirtualAppChannelSpec("news", "News", "Nachrichten & Feed", groupId = GROUP_VAPP_HERMES, importance = NotificationManager.IMPORTANCE_LOW, accentColorArgb = 0xFF6366F1.toInt()),
        VirtualAppChannelSpec("coding_fleet", "Coding", "Coding", groupId = GROUP_VAPP_HERMES, supportsLiveUpdates = true, accentColorArgb = 0xFF9333EA.toInt()),
        VirtualAppChannelSpec("team_agora", "Agora", "Agora", groupId = GROUP_VAPP_HERMES, accentColorArgb = 0xFF4338CA.toInt()),
        VirtualAppChannelSpec("knowledge_memory", "Memory", "Wissen & Memory", groupId = GROUP_VAPP_HERMES, importance = NotificationManager.IMPORTANCE_LOW, accentColorArgb = 0xFF0F766E.toInt()),
        VirtualAppChannelSpec("finance", "Finance", "Finanzen", groupId = GROUP_VAPP_HERMES, accentColorArgb = 0xFF15803D.toInt()),
        VirtualAppChannelSpec("nexscore", "NexScore", "NexScore", groupId = GROUP_VAPP_HERMES, supportsLiveUpdates = true, accentColorArgb = 0xFF03A14A.toInt()),
        VirtualAppChannelSpec("omnidesk", "OmniDesk", "OmniDesk", groupId = GROUP_VAPP_HERMES, importance = NotificationManager.IMPORTANCE_LOW, supportsBadge = false, accentColorArgb = 0xFF06B6D4.toInt()),
        VirtualAppChannelSpec("pwa_host", "Web Apps", "Web-Apps", groupId = GROUP_VAPP_HERMES, importance = NotificationManager.IMPORTANCE_LOW, accentColorArgb = 0xFF475569.toInt()),
    )

    private val _unreadBadges = MutableStateFlow<Map<String, Int>>(emptyMap())
    val unreadBadges: StateFlow<Map<String, Int>> = _unreadBadges.asStateFlow()

    fun channelIdFor(appId: String): String =
        specFor(appId)?.channelId ?: "vapp_${appId.trim().lowercase()}"

    fun specFor(appId: String): VirtualAppChannelSpec? {
        val clean = appId.trim().lowercase()
        return defaultSpecs.firstOrNull { it.appId == clean }
    }

    fun registerAll(
        context: Context,
        specs: List<VirtualAppChannelSpec> = defaultSpecs,
        isGerman: Boolean = false,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.createNotificationChannelGroup(
            NotificationChannelGroup(GROUP_VAPP_CORE, if (isGerman) "Sub-Apps (Core)" else "Sub-Apps (Core)"),
        )
        nm.createNotificationChannelGroup(
            NotificationChannelGroup(GROUP_VAPP_HERMES, if (isGerman) "Sub-Apps (Hermes)" else "Sub-Apps (Hermes)"),
        )
        specs.forEach { spec ->
            val ch = NotificationChannel(
                spec.channelId,
                if (isGerman) spec.titleDe else spec.titleEn,
                spec.importance,
            ).apply {
                group = spec.groupId
                description = if (isGerman) {
                    "Benachrichtigungen für ${spec.titleDe}"
                } else {
                    "Notifications for ${spec.titleEn}"
                }
                setShowBadge(spec.supportsBadge)
                if (spec.supportsBubbles && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setAllowBubbles(true)
                }
            }
            nm.createNotificationChannel(ch)
        }
    }

    /** Lazily registers a single Virtual App notification channel & its parent group on demand. */
    fun ensureChannelFor(
        context: Context,
        appId: String,
        isGerman: Boolean = false,
    ): String {
        val spec = specFor(appId)
        val channelId = spec?.channelId ?: channelIdFor(appId)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return channelId
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return channelId
        if (nm.getNotificationChannel(channelId) != null) return channelId
        val groupId = spec?.groupId ?: GROUP_VAPP_CORE
        val groupLabel = if (groupId == GROUP_VAPP_HERMES) "Sub-Apps (Hermes)" else "Sub-Apps (Core)"
        nm.createNotificationChannelGroup(NotificationChannelGroup(groupId, groupLabel))
        val title = when {
            spec != null && isGerman -> spec.titleDe
            spec != null -> spec.titleEn
            else -> appId.trim().ifBlank { "App" }
        }
        val ch = NotificationChannel(
            channelId,
            title,
            spec?.importance ?: NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            group = groupId
            description = if (isGerman) "Benachrichtigungen für $title" else "Notifications for $title"
            setShowBadge(spec?.supportsBadge ?: true)
            if (spec?.supportsBubbles == true && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setAllowBubbles(true)
            }
        }
        nm.createNotificationChannel(ch)
        return channelId
    }

    fun incrementBadge(appId: String, delta: Int = 1) {
        val clean = appId.trim().lowercase()
        if (clean.isEmpty() || delta <= 0) return
        _unreadBadges.update { cur -> cur + (clean to ((cur[clean] ?: 0) + delta)) }
    }

    fun setBadgeCount(appId: String, count: Int) {
        val clean = appId.trim().lowercase()
        if (clean.isEmpty()) return
        _unreadBadges.update { cur ->
            if (count <= 0) cur - clean else cur + (clean to count)
        }
    }

    fun clearBadge(appId: String) = setBadgeCount(appId, 0)

    fun badgeCountFor(appId: String): Int = _unreadBadges.value[appId.trim().lowercase()] ?: 0

    fun resetAllBadges() {
        _unreadBadges.value = emptyMap()
    }
}
