// SPDX-License-Identifier: MIT
package de.faserf.notify

import org.json.JSONObject

/** Access level exposed by a modular notification source plugin. */
enum class NotificationAccessMode(val wireName: String) {
    READ_ONLY("read_only"),
    FULL_ACCESS("full_access"),
    ;

    companion object {
        fun fromWire(raw: String?): NotificationAccessMode =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: FULL_ACCESS
    }
}

/** Granular capability descriptor for a modular notification source plugin. */
data class NotificationSourceCapabilities(
    val accessMode: NotificationAccessMode = NotificationAccessMode.FULL_ACCESS,
    val canDismissRemote: Boolean = accessMode == NotificationAccessMode.FULL_ACCESS,
    val canInlineReply: Boolean = false,
    val canExecuteActions: Boolean = accessMode == NotificationAccessMode.FULL_ACCESS,
    val canMarkRead: Boolean = accessMode == NotificationAccessMode.FULL_ACCESS,
    val canConfigure: Boolean = true,
) {
    val isReadOnly: Boolean get() = accessMode == NotificationAccessMode.READ_ONLY

    fun toJson(): JSONObject = JSONObject()
        .put("access_mode", accessMode.wireName)
        .put("can_dismiss_remote", canDismissRemote)
        .put("can_inline_reply", canInlineReply)
        .put("can_execute_actions", canExecuteActions)
        .put("can_mark_read", canMarkRead)
        .put("can_configure", canConfigure)

    companion object {
        val READ_ONLY = NotificationSourceCapabilities(
            accessMode = NotificationAccessMode.READ_ONLY,
            canDismissRemote = false,
            canInlineReply = false,
            canExecuteActions = false,
            canMarkRead = false,
            canConfigure = true,
        )

        fun fromJson(obj: JSONObject): NotificationSourceCapabilities {
            val mode = NotificationAccessMode.fromWire(obj.optString("access_mode"))
            val full = mode == NotificationAccessMode.FULL_ACCESS
            return NotificationSourceCapabilities(
                accessMode = mode,
                canDismissRemote = obj.optBoolean("can_dismiss_remote", full),
                canInlineReply = obj.optBoolean("can_inline_reply", false),
                canExecuteActions = obj.optBoolean("can_execute_actions", full),
                canMarkRead = obj.optBoolean("can_mark_read", full),
                canConfigure = obj.optBoolean("can_configure", true),
            )
        }
    }
}
