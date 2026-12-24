// SPDX-License-Identifier: MIT
package de.faserf.messaginghub.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessagingCoreTest {
    private val sampleWa = ConversationThread(
        threadId = "wa_1",
        app = MessengerApp.WHATSAPP,
        packageName = "com.whatsapp",
        title = "Alice",
        sender = "Alice",
        shortcutId = "sc_alice",
        notificationKey = "0|com.whatsapp|1|null|101",
        phoneE164 = "+49 170 1234567",
        messages = listOf(ChatMessage("m1", "Alice", "Are we still on?", 1_000L)),
        unreadCount = 2,
        hasInlineReply = true,
        hasMarkRead = true,
        lastTimestampMs = 1_000L,
        source = MessagingSource.OS_NOTIFICATION,
    )

    private val sampleTg = ConversationThread(
        threadId = "tg_1",
        app = MessengerApp.TELEGRAM,
        packageName = "org.telegram.messenger",
        title = "Dev Chat",
        sender = "Bob",
        telegramUsername = "@bob_dev",
        telegramUserId = 424242L,
        messages = listOf(ChatMessage("m2", "Bob", "PR merged", 2_000L)),
        unreadCount = 1,
        hasInlineReply = false,
        lastTimestampMs = 2_000L,
        source = MessagingSource.TDLIB,
    )

    @Test
    fun relayCodecRoundTripsAndRedactsForTvPrivacy() {
        val tvPolicy = MessagingPrivacyPolicy(
            tvPrivacyBlur = true,
            kidsProfileBlocked = true,
            allowedDeviceIds = setOf("phone-1"),
            isTvDevice = true,
        )
        val encoded = MessagingRelayProtocol.encodeInboxSync(
            threads = listOf(sampleWa, sampleTg),
            sourceDeviceId = "phone-1",
            policy = tvPolicy,
            timestampMs = 5_000L,
        )
        val decoded = MessagingRelayProtocol.decodeInboxSync(encoded, tvPolicy)
        assertNotNull(decoded)
        assertFalse(decoded!!.blockedByPolicy)
        assertTrue(decoded.redactedForTv)
        assertEquals(2, decoded.threads.size)
        assertTrue(decoded.threads.all { it.redacted })
        assertTrue(decoded.threads.all { it.previewText == MessagingPrivacyPolicy.REDACTED_PREVIEW })
        assertTrue(decoded.threads.all { it.sender == MessagingPrivacyPolicy.REDACTED_SENDER })
    }

    @Test
    fun relayBlocksUnknownDevicesAndKidsProfile() {
        val kidsPolicy = MessagingPrivacyPolicy(
            kidsProfileBlocked = true,
            isKidsProfileActive = true,
            allowedDeviceIds = setOf("phone-1"),
        )
        val encoded = MessagingRelayProtocol.encodeInboxSync(
            threads = listOf(sampleWa),
            sourceDeviceId = "phone-1",
            policy = kidsPolicy,
        )
        val decoded = MessagingRelayProtocol.decodeInboxSync(encoded, kidsPolicy)
        assertNotNull(decoded)
        assertTrue(decoded!!.blockedByPolicy)
        assertTrue(decoded.threads.isEmpty())

        val strictPolicy = MessagingPrivacyPolicy(allowedDeviceIds = setOf("trusted-phone"))
        assertNull(MessagingRelayProtocol.decodeInboxSync(encoded, strictPolicy))

        val cmdJson = MessagingRelayProtocol.encodeReplyCommand(
            ReplyCommand("c1", "phone-1", "wa_1", MessengerApp.WHATSAPP, "On my way", 9_000L),
        )
        assertNull(MessagingRelayProtocol.decodeReplyCommand(cmdJson, kidsPolicy))
        assertNull(MessagingRelayProtocol.decodeReplyCommand(cmdJson, strictPolicy))
        assertNotNull(
            MessagingRelayProtocol.decodeReplyCommand(
                cmdJson,
                MessagingPrivacyPolicy(allowedDeviceIds = setOf("phone-1")),
            ),
        )
    }

    @Test
    fun unifiedInboxReducerMergesDeterministically() {
        val shortcutWa = sampleWa.copy(
            threadId = "sc_wa",
            notificationKey = null,
            messages = emptyList(),
            unreadCount = 0,
            hasInlineReply = false,
            lastTimestampMs = 500L,
            source = MessagingSource.SHORTCUT,
        )
        val relayWa = sampleWa.copy(
            threadId = "relay_wa",
            notificationKey = null,
            messages = listOf(
                ChatMessage("m1", "Alice", "Are we still on?", 1_000L),
                ChatMessage("m3", "Alice", "Ping!", 3_000L),
            ),
            unreadCount = 3,
            hasInlineReply = false,
            lastTimestampMs = 3_000L,
            source = MessagingSource.RELAY,
        )
        val merged = UnifiedInboxReducer.merge(
            osThreads = listOf(sampleWa),
            shortcutThreads = listOf(shortcutWa),
            tdlibThreads = listOf(sampleTg),
            relayThreads = listOf(relayWa),
        )
        assertEquals(2, merged.size)
        assertEquals("Alice", merged[0].title)
        assertEquals(3_000L, merged[0].lastTimestampMs)
        assertEquals(2, merged[0].messages.size)
        assertEquals(3, merged[0].unreadCount)
        assertTrue(merged[0].hasInlineReply)
        assertEquals("0|com.whatsapp|1|null|101", merged[0].notificationKey)
        assertEquals("Dev Chat", merged[1].title)
    }

    @Test
    fun deepLinkBuilderFormatsTelegramAndWhatsappUris() {
        assertEquals(
            "tg://resolve?domain=bob_dev&text=Hello+world",
            MessagingDeepLinkBuilder.telegramResolve("@bob_dev", "Hello world"),
        )
        assertEquals(
            "tg://openmessage?user_id=424242&message_id=7",
            MessagingDeepLinkBuilder.telegramOpenMessage(424242L, 7L),
        )
        assertEquals(
            "https://wa.me/491701234567?text=Hi",
            MessagingDeepLinkBuilder.whatsappWaMe("+49 170 1234567", "Hi"),
        )
        assertEquals(
            "whatsapp://send?phone=491701234567&text=Hi",
            MessagingDeepLinkBuilder.whatsappSend("0049 170 1234567", "Hi", TargetPlatform.WINDOWS_DESKTOP),
        )
        val desktopLinks = MessagingDeepLinkBuilder.buildForThread(sampleTg, "Hey", TargetPlatform.WINDOWS_DESKTOP)
        assertTrue(desktopLinks.any { it.startsWith("tg://openmessage?user_id=424242") })
        assertTrue(desktopLinks.any { it.startsWith("https://t.me/bob_dev") })
    }
}
