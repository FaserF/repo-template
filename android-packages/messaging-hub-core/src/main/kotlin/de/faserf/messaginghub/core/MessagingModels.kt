// SPDX-License-Identifier: MIT
package de.faserf.messaginghub.core

/**
 * Supported messaging applications in the unified Messaging Hub.
 */
enum class MessengerApp(
    val wireName: String,
    val displayName: String,
    val packages: Set<String>,
) {
    TELEGRAM(
        wireName = "telegram",
        displayName = "Telegram",
        packages = setOf(
            "org.telegram.messenger",
            "org.telegram.messenger.web",
            "org.thunderdog.challegram",
            "tw.nekomimi.nekogram",
        ),
    ),
    WHATSAPP(
        wireName = "whatsapp",
        displayName = "WhatsApp",
        packages = setOf(
            "com.whatsapp",
            "com.whatsapp.w4b",
        ),
    ),
    ;

    val primaryPackage: String
        get() = packages.first()

    companion object {
        val ALL_PACKAGES: Set<String> = entries.flatMap { it.packages }.toSet()

        fun fromPackage(packageName: String?): MessengerApp? {
            val clean = packageName?.trim().orEmpty()
            if (clean.isEmpty()) return null
            return entries.firstOrNull { clean in it.packages }
        }

        fun fromWire(value: String?): MessengerApp? {
            val clean = value?.trim().orEmpty()
            if (clean.isEmpty()) return null
            return entries.firstOrNull { it.wireName.equals(clean, ignoreCase = true) }
        }
    }
}

/**
 * Origin of a conversation thread, ordered by merge richness priority.
 */
enum class MessagingSource(val wireName: String, val priority: Int) {
    TDLIB("tdlib", 4),
    OS_NOTIFICATION("os_notification", 3),
    RELAY("relay", 2),
    SHORTCUT("shortcut", 1),
    ;

    companion object {
        fun fromWire(value: String?): MessagingSource =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: RELAY
    }
}

/**
 * Single message entry inside a [ConversationThread].
 */
data class ChatMessage(
    val id: String,
    val sender: String,
    val text: String,
    val timestampMs: Long,
    val isOutgoing: Boolean = false,
)

/**
 * Normalized conversation model shared across OS notifications, shortcuts, TDLib, and relay.
 */
data class ConversationThread(
    val threadId: String,
    val app: MessengerApp,
    val packageName: String,
    val title: String,
    val sender: String,
    val shortcutId: String? = null,
    val notificationKey: String? = null,
    val phoneE164: String? = null,
    val telegramUsername: String? = null,
    val telegramUserId: Long? = null,
    val messages: List<ChatMessage> = emptyList(),
    val unreadCount: Int = 0,
    val hasInlineReply: Boolean = false,
    val hasMarkRead: Boolean = false,
    val lastTimestampMs: Long = 0L,
    val source: MessagingSource = MessagingSource.OS_NOTIFICATION,
    val redacted: Boolean = false,
) {
    val latestMessage: ChatMessage?
        get() = messages.maxByOrNull { it.timestampMs }

    val previewText: String
        get() = latestMessage?.text.orEmpty()
}

/**
 * Runtime capabilities advertised by a [MessagingTransportDriver].
 */
data class MessagingCapabilities(
    val canReadNotifications: Boolean = false,
    val canInlineReply: Boolean = false,
    val canMarkRead: Boolean = false,
    val canOpenConversation: Boolean = true,
    val supportsTdlib: Boolean = false,
    val supportsRelay: Boolean = false,
    val supportsShortcuts: Boolean = false,
    val supportsWidgets: Boolean = false,
)

/**
 * Privacy and access-control policy enforced across UI, relay encoding, and command dispatch.
 */
data class MessagingPrivacyPolicy(
    val tvPrivacyBlur: Boolean = true,
    val kidsProfileBlocked: Boolean = true,
    val allowedPackages: Set<String> = MessengerApp.ALL_PACKAGES,
    val allowedDeviceIds: Set<String> = emptySet(),
    val isKidsProfileActive: Boolean = false,
    val isTvDevice: Boolean = false,
) {
    fun isAccessBlocked(): Boolean = kidsProfileBlocked && isKidsProfileActive

    fun isPackageAllowed(packageName: String): Boolean {
        val clean = packageName.trim()
        return clean.isNotEmpty() && clean in allowedPackages
    }

    fun isDeviceAllowed(deviceId: String): Boolean {
        if (allowedDeviceIds.isEmpty()) return true
        val clean = deviceId.trim()
        return clean.isNotEmpty() && clean in allowedDeviceIds
    }

    fun shouldRedact(threadId: String, revealedThreadIds: Set<String> = emptySet()): Boolean =
        tvPrivacyBlur && isTvDevice && threadId !in revealedThreadIds

    fun redactThread(thread: ConversationThread): ConversationThread {
        if (thread.redacted) return thread
        val redactedMessages = thread.messages.mapIndexed { idx, msg ->
            msg.copy(
                id = msg.id.ifBlank { "redacted_$idx" },
                sender = if (msg.isOutgoing) "You" else REDACTED_SENDER,
                text = REDACTED_PREVIEW,
            )
        }
        return thread.copy(
            sender = REDACTED_SENDER,
            messages = redactedMessages,
            redacted = true,
        )
    }

    fun applyTo(
        threads: List<ConversationThread>,
        revealedThreadIds: Set<String> = emptySet(),
    ): List<ConversationThread> {
        if (isAccessBlocked()) return emptyList()
        return threads
            .filter { isPackageAllowed(it.packageName) }
            .map { thread ->
                if (shouldRedact(thread.threadId, revealedThreadIds)) redactThread(thread) else thread
            }
    }

    companion object {
        const val REDACTED_PREVIEW = "Message hidden for privacy"
        const val REDACTED_SENDER = "Protected contact"
    }
}
