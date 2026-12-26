// SPDX-License-Identifier: MIT
package de.faserf.plugin

/** Access mode descriptor for modular notification source plugins. */
data class PluginNotificationSourceCapabilities(
    val accessMode: String = "full_access", // "read_only" | "full_access"
    val canDismissRemote: Boolean = accessMode == "full_access",
    val canInlineReply: Boolean = false,
    val canExecuteActions: Boolean = accessMode == "full_access",
    val canMarkRead: Boolean = accessMode == "full_access",
    val canConfigure: Boolean = true,
)

/** Result of a remote source action/dismiss/reply/mark_read call. */
data class NotificationSourceOpResult(
    val ok: Boolean,
    val error: String = "",
    val detail: String = "",
)

/**
 * Universal modular SPI for `kind: notification_source` plugins.
 * Implemented by core OS/HA/Redroid/Wellbeing/System sources AND opt-in HA domain
 * sources (MyDealz, Foodsharing, Mail Hub, Kadermanager).
 */
interface NotificationSourceProvider {
    val sourcePluginId: String
    val displayName: String
    fun capabilities(): PluginNotificationSourceCapabilities = PluginNotificationSourceCapabilities()
    suspend fun pollNotifications(userContextJson: String): List<String> = emptyList()
    suspend fun dismissRemote(notificationId: String, osKey: String): NotificationSourceOpResult =
        NotificationSourceOpResult(ok = false, error = "unsupported")
    suspend fun executeRemoteAction(notificationId: String, actionId: String, paramsJson: String): NotificationSourceOpResult =
        NotificationSourceOpResult(ok = false, error = "unsupported")
    suspend fun replyRemote(notificationId: String, replyText: String): NotificationSourceOpResult =
        NotificationSourceOpResult(ok = false, error = "unsupported")
    suspend fun markReadRemote(notificationId: String): NotificationSourceOpResult =
        NotificationSourceOpResult(ok = false, error = "unsupported")
}
