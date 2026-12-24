// SPDX-License-Identifier: MIT
package de.faserf.messaginghub.core

/**
 * Deterministic reducer merging OS notifications, conversation shortcuts, TDLib chats, and relay threads.
 */
object UnifiedInboxReducer {
    private const val MAX_MESSAGES_PER_THREAD = 50

    fun merge(
        osThreads: List<ConversationThread> = emptyList(),
        shortcutThreads: List<ConversationThread> = emptyList(),
        tdlibThreads: List<ConversationThread> = emptyList(),
        relayThreads: List<ConversationThread> = emptyList(),
        policy: MessagingPrivacyPolicy? = null,
        revealedThreadIds: Set<String> = emptySet(),
    ): List<ConversationThread> {
        val all = buildList {
            addAll(tdlibThreads)
            addAll(osThreads)
            addAll(relayThreads)
            addAll(shortcutThreads)
        }
        val grouped = LinkedHashMap<String, MutableList<ConversationThread>>()
        for (thread in all) {
            val key = canonicalKey(thread)
            grouped.getOrPut(key) { mutableListOf() }.add(thread)
        }
        val merged = grouped.values.map { candidates -> mergeGroup(candidates) }
            .sortedWith(
                compareByDescending<ConversationThread> { it.lastTimestampMs }
                    .thenBy { it.app.wireName }
                    .thenBy { it.title.lowercase() }
                    .thenBy { it.threadId },
            )
        return policy?.applyTo(merged, revealedThreadIds) ?: merged
    }

    internal fun canonicalKey(thread: ConversationThread): String {
        val app = thread.app.wireName
        thread.telegramUserId?.takeIf { it > 0L }?.let { return "$app:tg_uid:$it" }
        thread.phoneE164?.let { phone ->
            val digits = MessagingDeepLinkBuilder.normalizeE164Digits(phone)
            if (digits.length >= 6) return "$app:phone:$digits"
        }
        thread.shortcutId?.trim()?.takeIf { it.isNotEmpty() }?.let { return "$app:sc:$it" }
        val normalizedLabel = (thread.title.ifBlank { thread.sender }).trim().lowercase()
        return if (normalizedLabel.isNotEmpty()) "$app:name:$normalizedLabel" else "$app:id:${thread.threadId}"
    }

    private fun mergeGroup(candidates: List<ConversationThread>): ConversationThread {
        val ordered = candidates.sortedWith(
            compareByDescending<ConversationThread> { it.source.priority }
                .thenByDescending { it.lastTimestampMs }
                .thenBy { it.threadId },
        )
        val primary = ordered.first()
        val dedupedMessages = ordered
            .flatMap { it.messages }
            .distinctBy { msgKey(it) }
            .sortedWith(compareBy<ChatMessage> { it.timestampMs }.thenBy { it.id })
            .takeLast(MAX_MESSAGES_PER_THREAD)
        val lastTs = maxOf(
            ordered.maxOfOrNull { it.lastTimestampMs } ?: 0L,
            dedupedMessages.maxOfOrNull { it.timestampMs } ?: 0L,
        )
        val bestTitle = ordered.firstOrNull { it.title.isNotBlank() }?.title ?: primary.title
        val bestSender = ordered.firstOrNull { it.sender.isNotBlank() && !it.redacted }?.sender
            ?: ordered.firstOrNull { it.sender.isNotBlank() }?.sender
            ?: primary.sender
        val allRedacted = ordered.all { it.redacted }

        return primary.copy(
            title = bestTitle,
            sender = bestSender,
            shortcutId = ordered.firstNotNullOfOrNull { it.shortcutId?.takeIf(String::isNotBlank) },
            notificationKey = ordered.firstNotNullOfOrNull { it.notificationKey?.takeIf(String::isNotBlank) },
            phoneE164 = ordered.firstNotNullOfOrNull { it.phoneE164?.takeIf(String::isNotBlank) },
            telegramUsername = ordered.firstNotNullOfOrNull { it.telegramUsername?.takeIf(String::isNotBlank) },
            telegramUserId = ordered.firstNotNullOfOrNull { it.telegramUserId?.takeIf { id -> id > 0L } },
            messages = dedupedMessages,
            unreadCount = ordered.maxOfOrNull { it.unreadCount } ?: 0,
            hasInlineReply = ordered.any { it.hasInlineReply },
            hasMarkRead = ordered.any { it.hasMarkRead },
            lastTimestampMs = lastTs,
            redacted = allRedacted,
        )
    }

    private fun msgKey(msg: ChatMessage): String =
        "${msg.timestampMs}|${msg.sender.trim().lowercase()}|${msg.text.trim()}"
}
