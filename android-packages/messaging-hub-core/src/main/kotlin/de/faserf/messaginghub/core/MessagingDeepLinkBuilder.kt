// SPDX-License-Identifier: MIT
package de.faserf.messaginghub.core

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Target platform determining preferred URI schemes for messenger handoff.
 */
enum class TargetPlatform {
    ANDROID,
    WINDOWS_DESKTOP,
    WEB,
}

/**
 * Constructs sanitized Telegram & WhatsApp deep links for Android, Windows Desktop, and Web.
 */
object MessagingDeepLinkBuilder {
    fun normalizeE164Digits(phone: String): String {
        val raw = phone.trim().replace(Regex("[^+0-9]"), "")
        val withoutPrefix = when {
            raw.startsWith("+") -> raw.substring(1)
            raw.startsWith("00") -> raw.substring(2)
            else -> raw
        }
        return withoutPrefix.filter { it.isDigit() }
    }

    fun telegramResolve(
        username: String,
        text: String? = null,
        platform: TargetPlatform = TargetPlatform.ANDROID,
    ): String {
        val cleanUser = username.trim().removePrefix("@").replace(Regex("[^A-Za-z0-9_]"), "")
        require(cleanUser.isNotEmpty()) { "Telegram username must not be blank" }
        val encodedText = encodeQuery(text)
        return when (platform) {
            TargetPlatform.WEB -> buildString {
                append("https://t.me/").append(cleanUser)
                if (encodedText != null) append("?text=").append(encodedText)
            }
            TargetPlatform.ANDROID, TargetPlatform.WINDOWS_DESKTOP -> buildString {
                append("tg://resolve?domain=").append(cleanUser)
                if (encodedText != null) append("&text=").append(encodedText)
            }
        }
    }

    fun telegramOpenMessage(
        userId: Long,
        messageId: Long? = null,
        platform: TargetPlatform = TargetPlatform.ANDROID,
    ): String {
        require(userId > 0L) { "Telegram userId must be positive" }
        val base = when (platform) {
            TargetPlatform.WEB -> "https://web.telegram.org/k/#$userId"
            TargetPlatform.ANDROID, TargetPlatform.WINDOWS_DESKTOP -> buildString {
                append("tg://openmessage?user_id=").append(userId)
                if (messageId != null && messageId > 0L) append("&message_id=").append(messageId)
            }
        }
        return base
    }

    fun whatsappWaMe(phoneE164: String, text: String? = null): String {
        val digits = normalizeE164Digits(phoneE164)
        require(digits.length >= 6) { "WhatsApp phone number must contain at least 6 digits" }
        val encodedText = encodeQuery(text)
        return buildString {
            append("https://wa.me/").append(digits)
            if (encodedText != null) append("?text=").append(encodedText)
        }
    }

    fun whatsappSend(
        phoneE164: String,
        text: String? = null,
        platform: TargetPlatform = TargetPlatform.ANDROID,
    ): String {
        val digits = normalizeE164Digits(phoneE164)
        require(digits.length >= 6) { "WhatsApp phone number must contain at least 6 digits" }
        val encodedText = encodeQuery(text)
        return when (platform) {
            TargetPlatform.WEB -> whatsappWaMe(digits, text)
            TargetPlatform.ANDROID, TargetPlatform.WINDOWS_DESKTOP -> buildString {
                append("whatsapp://send?phone=").append(digits)
                if (encodedText != null) append("&text=").append(encodedText)
            }
        }
    }

    /**
     * Returns an ordered fallback chain of deep links for opening [thread] on [platform].
     */
    fun buildForThread(
        thread: ConversationThread,
        draftText: String? = null,
        platform: TargetPlatform = TargetPlatform.ANDROID,
    ): List<String> = buildList {
        when (thread.app) {
            MessengerApp.TELEGRAM -> {
                thread.telegramUserId?.takeIf { it > 0L }?.let { userId ->
                    add(telegramOpenMessage(userId = userId, platform = platform))
                }
                thread.telegramUsername?.takeIf { it.isNotBlank() }?.let { handle ->
                    add(telegramResolve(username = handle, text = draftText, platform = platform))
                    if (platform == TargetPlatform.WINDOWS_DESKTOP) {
                        add(telegramResolve(username = handle, text = draftText, platform = TargetPlatform.WEB))
                    }
                }
                if (isEmpty()) {
                    add(if (platform == TargetPlatform.WEB) "https://web.telegram.org/" else "tg://resolve")
                }
            }
            MessengerApp.WHATSAPP -> {
                val digits = thread.phoneE164?.let(::normalizeE164Digits).orEmpty()
                if (digits.length >= 6) {
                    if (platform == TargetPlatform.WINDOWS_DESKTOP || platform == TargetPlatform.ANDROID) {
                        add(whatsappSend(digits, draftText, platform))
                    }
                    add(whatsappWaMe(digits, draftText))
                } else {
                    add(if (platform == TargetPlatform.WEB) "https://web.whatsapp.com/" else "whatsapp://send")
                }
            }
        }
    }.distinct()

    private fun encodeQuery(value: String?): String? {
        val clean = value?.trim().orEmpty()
        if (clean.isEmpty()) return null
        return URLEncoder.encode(clean, StandardCharsets.UTF_8)
    }
}
