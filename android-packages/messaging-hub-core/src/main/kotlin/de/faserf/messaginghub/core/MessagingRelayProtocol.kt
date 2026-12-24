// SPDX-License-Identifier: MIT
package de.faserf.messaginghub.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * Cross-device relay payload carrying an inbox snapshot from Phone to TV or Desktop.
 */
data class InboxSyncMessage(
    val sourceDeviceId: String,
    val timestampMs: Long,
    val threads: List<ConversationThread>,
    val blockedByPolicy: Boolean = false,
    val redactedForTv: Boolean = false,
)

/**
 * Remote inline-reply command dispatched from TV or Desktop back to the Phone.
 */
data class ReplyCommand(
    val commandId: String,
    val sourceDeviceId: String,
    val threadId: String,
    val app: MessengerApp,
    val replyText: String,
    val timestampMs: Long,
)

/**
 * Remote mark-as-read command dispatched from TV or Desktop back to the Phone.
 */
data class MarkReadCommand(
    val commandId: String,
    val sourceDeviceId: String,
    val threadId: String,
    val app: MessengerApp,
    val timestampMs: Long,
)

/**
 * Acknowledgement returned by the Phone after executing a remote reply or mark-read command.
 */
data class ReplyAck(
    val commandId: String,
    val threadId: String,
    val success: Boolean,
    val message: String = "",
    val errorCode: String? = null,
    val timestampMs: Long,
)

/**
 * JSON codec for cross-device messaging relay packets with privacy, app, device, and Kids-profile gates.
 */
object MessagingRelayProtocol {
    const val RELAY_NAMESPACE = "messaging"
    const val SUBTOPIC_INBOX_SYNC = "inbox_sync"
    const val SUBTOPIC_REPLY_CMD = "reply_cmd"
    const val SUBTOPIC_MARK_READ_CMD = "mark_read_cmd"
    const val SUBTOPIC_REPLY_ACK = "reply_ack"
    const val SCHEMA_VERSION = 1

    private const val MAX_MESSAGES_PER_THREAD = 10
    private const val MAX_REPLY_CHARS = 2000

    fun parseDeviceAllowlist(csv: String?): Set<String> = csv
        .orEmpty()
        .split(',', ';', '\n')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toSet()

    fun encodeInboxSync(
        threads: List<ConversationThread>,
        sourceDeviceId: String,
        policy: MessagingPrivacyPolicy,
        timestampMs: Long = System.currentTimeMillis(),
        revealedThreadIds: Set<String> = emptySet(),
    ): String {
        val blocked = policy.isAccessBlocked()
        val safeThreads = if (blocked) emptyList() else policy.applyTo(threads, revealedThreadIds)
        val redactFlag = !blocked && policy.tvPrivacyBlur && policy.isTvDevice
        val root = JSONObject()
            .put("v", SCHEMA_VERSION)
            .put("type", SUBTOPIC_INBOX_SYNC)
            .put("source_device_id", sourceDeviceId.trim())
            .put("ts", timestampMs)
            .put("blocked", blocked)
            .put("redacted", redactFlag)
            .put("threads", JSONArray().apply { safeThreads.forEach { put(encodeThread(it)) } })
        return root.toString()
    }

    fun decodeInboxSync(
        json: String,
        policy: MessagingPrivacyPolicy,
    ): InboxSyncMessage? {
        val obj = parseObject(json) ?: return null
        if (obj.optString("type") != SUBTOPIC_INBOX_SYNC) return null
        val sourceDeviceId = obj.optString("source_device_id").trim()
        if (!policy.isDeviceAllowed(sourceDeviceId)) return null
        val ts = obj.optLong("ts", 0L)
        if (policy.isAccessBlocked() || obj.optBoolean("blocked", false)) {
            return InboxSyncMessage(
                sourceDeviceId = sourceDeviceId,
                timestampMs = ts,
                threads = emptyList(),
                blockedByPolicy = true,
                redactedForTv = false,
            )
        }
        val rawArr = obj.optJSONArray("threads") ?: JSONArray()
        val decoded = buildList {
            for (i in 0 until rawArr.length()) {
                val item = rawArr.optJSONObject(i) ?: continue
                decodeThread(item)?.let { add(it) }
            }
        }
        val filtered = policy.applyTo(decoded)
        val anyRedacted = obj.optBoolean("redacted", false) || filtered.any { it.redacted }
        return InboxSyncMessage(
            sourceDeviceId = sourceDeviceId,
            timestampMs = ts,
            threads = filtered,
            blockedByPolicy = false,
            redactedForTv = anyRedacted,
        )
    }

    fun encodeReplyCommand(cmd: ReplyCommand): String = JSONObject()
        .put("v", SCHEMA_VERSION)
        .put("type", SUBTOPIC_REPLY_CMD)
        .put("command_id", cmd.commandId.trim())
        .put("source_device_id", cmd.sourceDeviceId.trim())
        .put("thread_id", cmd.threadId.trim())
        .put("app", cmd.app.wireName)
        .put("reply_text", cmd.replyText.take(MAX_REPLY_CHARS))
        .put("ts", cmd.timestampMs)
        .toString()

    fun decodeReplyCommand(
        json: String,
        policy: MessagingPrivacyPolicy,
    ): ReplyCommand? {
        if (policy.isAccessBlocked()) return null
        val obj = parseObject(json) ?: return null
        if (obj.optString("type") != SUBTOPIC_REPLY_CMD) return null
        val sourceDeviceId = obj.optString("source_device_id").trim()
        if (!policy.isDeviceAllowed(sourceDeviceId)) return null
        val commandId = obj.optString("command_id").trim()
        val threadId = obj.optString("thread_id").trim()
        val replyText = obj.optString("reply_text").trim().take(MAX_REPLY_CHARS)
        val app = MessengerApp.fromWire(obj.optString("app")) ?: return null
        if (commandId.isEmpty() || threadId.isEmpty() || replyText.isEmpty()) return null
        if (app.packages.none { policy.isPackageAllowed(it) }) return null
        return ReplyCommand(
            commandId = commandId,
            sourceDeviceId = sourceDeviceId,
            threadId = threadId,
            app = app,
            replyText = replyText,
            timestampMs = obj.optLong("ts", 0L),
        )
    }

    fun encodeMarkReadCommand(cmd: MarkReadCommand): String = JSONObject()
        .put("v", SCHEMA_VERSION)
        .put("type", SUBTOPIC_MARK_READ_CMD)
        .put("command_id", cmd.commandId.trim())
        .put("source_device_id", cmd.sourceDeviceId.trim())
        .put("thread_id", cmd.threadId.trim())
        .put("app", cmd.app.wireName)
        .put("ts", cmd.timestampMs)
        .toString()

    fun decodeMarkReadCommand(
        json: String,
        policy: MessagingPrivacyPolicy,
    ): MarkReadCommand? {
        if (policy.isAccessBlocked()) return null
        val obj = parseObject(json) ?: return null
        if (obj.optString("type") != SUBTOPIC_MARK_READ_CMD) return null
        val sourceDeviceId = obj.optString("source_device_id").trim()
        if (!policy.isDeviceAllowed(sourceDeviceId)) return null
        val commandId = obj.optString("command_id").trim()
        val threadId = obj.optString("thread_id").trim()
        val app = MessengerApp.fromWire(obj.optString("app")) ?: return null
        if (commandId.isEmpty() || threadId.isEmpty()) return null
        if (app.packages.none { policy.isPackageAllowed(it) }) return null
        return MarkReadCommand(
            commandId = commandId,
            sourceDeviceId = sourceDeviceId,
            threadId = threadId,
            app = app,
            timestampMs = obj.optLong("ts", 0L),
        )
    }

    fun encodeReplyAck(ack: ReplyAck): String = JSONObject()
        .put("v", SCHEMA_VERSION)
        .put("type", SUBTOPIC_REPLY_ACK)
        .put("command_id", ack.commandId.trim())
        .put("thread_id", ack.threadId.trim())
        .put("success", ack.success)
        .put("message", ack.message.take(500))
        .put("error_code", ack.errorCode ?: JSONObject.NULL)
        .put("ts", ack.timestampMs)
        .toString()

    fun decodeReplyAck(json: String): ReplyAck? {
        val obj = parseObject(json) ?: return null
        if (obj.optString("type") != SUBTOPIC_REPLY_ACK) return null
        val commandId = obj.optString("command_id").trim()
        if (commandId.isEmpty()) return null
        val errCode = if (obj.isNull("error_code")) null else obj.optString("error_code").ifBlank { null }
        return ReplyAck(
            commandId = commandId,
            threadId = obj.optString("thread_id").trim(),
            success = obj.optBoolean("success", false),
            message = obj.optString("message"),
            errorCode = errCode,
            timestampMs = obj.optLong("ts", 0L),
        )
    }

    private fun encodeThread(thread: ConversationThread): JSONObject = JSONObject().apply {
        put("thread_id", thread.threadId)
        put("app", thread.app.wireName)
        put("package_name", thread.packageName)
        put("title", thread.title)
        put("sender", thread.sender)
        put("shortcut_id", thread.shortcutId ?: JSONObject.NULL)
        put("notification_key", thread.notificationKey ?: JSONObject.NULL)
        put("phone_e164", thread.phoneE164 ?: JSONObject.NULL)
        put("telegram_username", thread.telegramUsername ?: JSONObject.NULL)
        put("telegram_user_id", thread.telegramUserId ?: JSONObject.NULL)
        put("unread_count", thread.unreadCount)
        put("has_inline_reply", thread.hasInlineReply)
        put("has_mark_read", thread.hasMarkRead)
        put("last_ts", thread.lastTimestampMs)
        put("source", thread.source.wireName)
        put("redacted", thread.redacted)
        put("messages", JSONArray().apply {
            thread.messages.takeLast(MAX_MESSAGES_PER_THREAD).forEach { msg ->
                put(
                    JSONObject()
                        .put("id", msg.id)
                        .put("sender", msg.sender)
                        .put("text", msg.text)
                        .put("ts", msg.timestampMs)
                        .put("outgoing", msg.isOutgoing),
                )
            }
        })
    }

    private fun decodeThread(obj: JSONObject): ConversationThread? {
        val threadId = obj.optString("thread_id").trim()
        val packageName = obj.optString("package_name").trim()
        val app = MessengerApp.fromWire(obj.optString("app")) ?: MessengerApp.fromPackage(packageName) ?: return null
        if (threadId.isEmpty() || packageName.isEmpty()) return null
        val msgArr = obj.optJSONArray("messages") ?: JSONArray()
        val messages = buildList {
            for (i in 0 until msgArr.length()) {
                val m = msgArr.optJSONObject(i) ?: continue
                add(
                    ChatMessage(
                        id = m.optString("id", "m_$i"),
                        sender = m.optString("sender"),
                        text = m.optString("text"),
                        timestampMs = m.optLong("ts", 0L),
                        isOutgoing = m.optBoolean("outgoing", false),
                    ),
                )
            }
        }
        return ConversationThread(
            threadId = threadId,
            app = app,
            packageName = packageName,
            title = obj.optString("title"),
            sender = obj.optString("sender"),
            shortcutId = obj.optNullableString("shortcut_id"),
            notificationKey = obj.optNullableString("notification_key"),
            phoneE164 = obj.optNullableString("phone_e164"),
            telegramUsername = obj.optNullableString("telegram_username"),
            telegramUserId = if (obj.isNull("telegram_user_id")) null else obj.optLong("telegram_user_id").takeIf { it > 0L },
            messages = messages,
            unreadCount = obj.optInt("unread_count", 0).coerceAtLeast(0),
            hasInlineReply = obj.optBoolean("has_inline_reply", false),
            hasMarkRead = obj.optBoolean("has_mark_read", false),
            lastTimestampMs = obj.optLong("last_ts", 0L),
            source = MessagingSource.fromWire(obj.optString("source")),
            redacted = obj.optBoolean("redacted", false),
        )
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (isNull(key)) null else optString(key).trim().ifEmpty { null }

    private fun parseObject(raw: String): JSONObject? =
        try {
            if (raw.isBlank()) null else JSONObject(raw)
        } catch (_: Exception) {
            null
        }
}
