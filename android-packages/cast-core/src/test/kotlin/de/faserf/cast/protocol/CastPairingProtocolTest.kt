package de.faserf.cast.protocol

import de.faserf.cast.crypto.CastCrypto
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastEvent
import de.faserf.cast.model.CastItem
import de.faserf.cast.model.CastMessageCodec
import de.faserf.cast.model.CastPlaybackSnapshot
import de.faserf.cast.model.CastPlaybackState
import de.faserf.cast.model.CastQueueEntry
import de.faserf.cast.model.CastServerAccess
import de.faserf.cast.model.CastServerKind
import de.faserf.cast.model.CastTrackInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CastPairingProtocolTest {
    @Test
    fun ecdhCommitmentPairingProducesMatchingSixDigitCodeAndSessionKeys() {
        val sender = SenderPairingHandshake("sender-1", "Controller")
        val pairMsg = sender.createPairMessage()

        val receiver = ReceiverPairingHandshake("recv-1", "Living Room TV", pairMsg)
        val pairKey = receiver.createPairKeyMessage()

        val (reveal, senderResult) = sender.processPairKey(pairKey)
        val receiverResult = receiver.verifyReveal(reveal)

        assertEquals(6, senderResult.verificationCode.length)
        assertTrue(senderResult.verificationCode.all { it.isDigit() })
        assertEquals(senderResult.verificationCode, receiverResult.verificationCode)
        assertEquals(senderResult.sessionKeys, receiverResult.sessionKeys)

        // Verify cross-encryption with derived keys.
        val payload = "hello-receiver".toByteArray(Charsets.UTF_8)
        val frame = CastCrypto.encryptFrame(
            senderResult.sessionKeys.senderToReceiverKey,
            payload,
            CastDirection.SENDER_TO_RECEIVER.wire,
            1L,
        )
        val decrypted = CastCrypto.decryptFrame(
            receiverResult.sessionKeys.senderToReceiverKey,
            frame,
            CastDirection.SENDER_TO_RECEIVER.wire,
            0L,
        )
        assertEquals("hello-receiver", decrypted.payload.toString(Charsets.UTF_8))
    }

    @Test
    fun receiverRejectsTamperedCommitmentAndMismatchedCode() {
        val sender = SenderPairingHandshake("sender-1", "Controller")
        val pairMsg = sender.createPairMessage()
        val receiver = ReceiverPairingHandshake("recv-1", "TV", pairMsg)
        val pairKey = receiver.createPairKeyMessage()
        val (reveal, _) = sender.processPairKey(pairKey)

        // Tampered nonce breaks HMAC-SHA256 commitment verification.
        val badNonceReveal = reveal.copy(senderNonce = CastCrypto.encodeBase64(CastCrypto.randomBytes(32)))
        assertThrowsSecurity { receiver.verifyReveal(badNonceReveal) }

        // Wrong 6-digit confirmation code is rejected.
        val wrongCode = if (reveal.verificationCode == "000000") "999999" else "000000"
        assertThrowsSecurity { receiver.verifyReveal(reveal.copy(verificationCode = wrongCode)) }
    }

    @Test
    fun handshakeCodecRoundTripsAllVariants() {
        val messages = listOf(
            CastHandshakeMessage.Hello("s1", "Sender", 1, "secp256r1", "bm9uY2U=", true),
            CastHandshakeMessage.Auth("r1", "bm9uY2U=", "cHJvb2Y=", "cHVi"),
            CastHandshakeMessage.Unknown("r1", "Receiver", "bm9uY2U=", "not_paired"),
            CastHandshakeMessage.Pair("s1", "Sender", "Y29tbWl0", "secp256r1"),
            CastHandshakeMessage.PairKey("r1", "Receiver", "cHVi", "bm9uY2U="),
            CastHandshakeMessage.PairReveal("cHVi", "bm9uY2U=", "482910"),
            CastHandshakeMessage.Refused("pairing_rejected"),
            CastHandshakeMessage.Welcome("r1", "Receiver", 1, setOf("video", "live_tv", "music_queue")),
        )
        messages.forEach { original ->
            val decoded = CastHandshakeCodec.decode(CastHandshakeCodec.encode(original))
            assertEquals(original, decoded)
        }
    }

    @Test
    fun messageCodecRoundTripsAllCommandsEventsAndItems() {
        val access = CastServerAccess(
            kind = CastServerKind.EMBY,
            serverId = "emby-1",
            name = "Home Emby",
            baseUrls = listOf("http://server.local:8096"),
            token = "tok-ephemeral",
            userId = "u1",
            userName = "Sam",
            deviceId = "d1",
        )
        val commands = listOf(
            CastCommand.Load(access, CastItem.Video("vid-1", startMs = 15_000L, mediaIndex = 1, mediaSourceId = "ms-1", strict = true)),
            CastCommand.Load(access, CastItem.LiveTv("ch-5", channelNumber = "5", startFromBeginning = true)),
            CastCommand.Load(access, CastItem.MusicQueue(listOf("t1", "t2", "t3"), startIndex = 1, startMs = 2_000L, title = "Mix", context = "album:9", shuffle = true)),
            CastCommand.Play,
            CastCommand.Pause,
            CastCommand.Seek(45_000L),
            CastCommand.Stop,
            CastCommand.SetRate(1.25f),
            CastCommand.SetVolume(0.75f, muted = false),
            CastCommand.SelectAudioTrack(2, "aud-de"),
            CastCommand.SelectSubtitleTrack(null, null),
            CastCommand.QueueNext,
            CastCommand.QueuePrev,
            CastCommand.QueueJump(2),
            CastCommand.QueueReorder(0, 2),
            CastCommand.QueueRemove(1),
            CastCommand.QueueShuffle(true),
            CastCommand.RequestSnapshot,
            CastCommand.Disconnect("done"),
        )
        commands.forEach { cmd ->
            val decoded = CastMessageCodec.decodeCommand(CastMessageCodec.encodeCommand(cmd))
            assertEquals(cmd, decoded)
        }

        val queue = listOf(CastQueueEntry("t1", "Track 1", "Artist", "http://art/1.jpg", 180_000L))
        val snapshot = CastPlaybackSnapshot(
            state = CastPlaybackState.PLAYING,
            positionMs = 12_345L,
            durationMs = 180_000L,
            volume = 0.8f,
            rate = 1.0f,
            muted = false,
            title = "Track 1",
            subtitle = "Artist",
            artworkUrl = "http://art/1.jpg",
            audioTracks = listOf(CastTrackInfo("a0", 0, "English 5.1", "en", "eac3", true, true, false)),
            subtitleTracks = listOf(CastTrackInfo("s0", 0, "German", "de", "srt", false, false, true)),
            queueItems = queue,
            activeQueueIndex = 0,
            isLive = false,
            itemId = "t1",
            updatedAtMs = 9999L,
        )
        val events = listOf(
            CastEvent.Welcome("r1", "TV", 1, setOf("video", "music_queue")),
            CastEvent.Snapshot(snapshot),
            CastEvent.Error("E_MEDIA", "Source unavailable", recoverable = false),
            CastEvent.Unpaired("removed_by_owner"),
            CastEvent.QueueUpdated(queue, 0, shuffled = true),
        )
        events.forEach { evt ->
            val decoded = CastMessageCodec.decodeEvent(CastMessageCodec.encodeEvent(evt))
            assertEquals(evt, decoded)
        }
    }

    private fun assertThrowsSecurity(block: () -> Unit) {
        var threw = false
        try {
            block()
        } catch (e: SecurityException) {
            threw = true
        }
        assertTrue("Expected SecurityException", threw)
    }
}
