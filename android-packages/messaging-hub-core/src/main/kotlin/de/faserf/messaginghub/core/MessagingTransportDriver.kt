// SPDX-License-Identifier: MIT
package de.faserf.messaginghub.core

import kotlinx.coroutines.flow.StateFlow

/**
 * Structured outcome of executing a messaging transport command.
 */
data class MessagingCommandResult(
    val success: Boolean,
    val message: String = "",
    val errorCode: String? = null,
) {
    companion object {
        fun ok(message: String = "OK"): MessagingCommandResult =
            MessagingCommandResult(success = true, message = message)

        fun fail(message: String, errorCode: String? = null): MessagingCommandResult =
            MessagingCommandResult(success = false, message = message, errorCode = errorCode)
    }
}

/**
 * Common transport abstraction implemented by OS Notification, Relay, and optional TDLib drivers.
 */
interface MessagingTransportDriver {
    val driverId: String
    val threadsFlow: StateFlow<List<ConversationThread>>
    val capabilities: StateFlow<MessagingCapabilities>

    suspend fun sendReply(threadId: String, text: String): MessagingCommandResult
    suspend fun markRead(threadId: String): MessagingCommandResult
    suspend fun openConversation(threadId: String): MessagingCommandResult
}
