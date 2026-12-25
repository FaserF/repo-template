// SPDX-License-Identifier: MIT
package de.faserf.cast.transport

import de.faserf.cast.crypto.CastCrypto
import de.faserf.cast.crypto.CastPairedPeer
import de.faserf.cast.crypto.CastPairedPeerStore
import de.faserf.cast.crypto.CastSessionKeys
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.model.CastEvent
import de.faserf.cast.model.CastMessageCodec
import de.faserf.cast.protocol.CastDirection
import de.faserf.cast.protocol.CastHandshakeCodec
import de.faserf.cast.protocol.CastHandshakeMessage
import de.faserf.cast.protocol.CastPairingResult
import de.faserf.cast.protocol.CastProtocol
import de.faserf.cast.protocol.SenderPairingHandshake
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * WebSocket listener driving Cast returning-peer auth, ECDH pairing, and encrypted event framing.
 */
internal class CastSenderHandshakeListener(
    private val target: CastServiceAnnouncement,
    private val senderId: String,
    private val senderName: String,
    private val hubFingerprint: String?,
    private val peerStore: CastPairedPeerStore,
    private val scope: CoroutineScope,
    private val onPairingConfirm: suspend (CastSessionState.PairingRequired) -> Boolean,
    private val onState: (CastSessionState) -> Unit,
    private val currentState: () -> CastSessionState,
    private val onKeys: (CastSessionKeys) -> Unit,
    private val currentKeys: () -> CastSessionKeys?,
    private val onEvent: (CastEvent) -> Unit,
    private val onLastRecvSequence: (Long) -> Unit,
    private val currentLastRecvSequence: () -> Long,
    private val onManualStop: () -> Unit,
    private val onHandshakeComplete: () -> Unit,
    private val onCleanup: () -> Unit,
    private val onScheduleReconnect: () -> Unit,
) : WebSocketListener() {
    private val clientNonce = CastCrypto.randomBytes(CastProtocol.NONCE_BYTES)
    private var handshakeDone = false
    private var activePairing: SenderPairingHandshake? = null
    private var pendingPairingResult: CastPairingResult? = null
    private var pendingAuthSecret: ByteArray? = null
    private var pendingReceiverId: String? = null
    private var pendingReceiverName: String? = null

    override fun onOpen(webSocket: WebSocket, response: Response) {
        onState(CastSessionState.Handshaking(target.id))
        val hello = CastHandshakeMessage.Hello(
            peerId = senderId,
            peerName = senderName,
            protocolVersion = CastProtocol.PROTOCOL_VERSION,
            curve = CastCrypto.CURVE_SECP256R1,
            clientNonce = CastCrypto.encodeBase64(clientNonce),
            hubFingerprint = hubFingerprint,
        )
        webSocket.send(CastHandshakeCodec.encode(hello))
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        if (handshakeDone) {
            webSocket.close(1008, "Unexpected plaintext frame")
            onState(CastSessionState.Error("Unexpected plaintext frame after handshake"))
            return
        }
        try {
            handleHandshakeMessage(webSocket, CastHandshakeCodec.decode(text))
        } catch (e: Exception) {
            pendingPairingResult?.let {
                CastCrypto.secureWipe(it.sharedSecret)
                it.sessionKeys.wipe()
            }
            pendingAuthSecret?.let { CastCrypto.secureWipe(it) }
            onState(CastSessionState.Error(e.message ?: "Handshake failure"))
            webSocket.close(1008, "Handshake error")
        }
    }

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
        val keys = currentKeys() ?: return
        try {
            val decrypted = CastCrypto.decryptFrame(
                key = keys.receiverToSenderKey,
                frame = bytes.toByteArray(),
                expectedDirection = CastDirection.RECEIVER_TO_SENDER.wire,
                minExclusiveSequence = currentLastRecvSequence(),
            )
            onLastRecvSequence(decrypted.sequence)
            val event = CastMessageCodec.decodeEvent(decrypted.payload)
            if (event is CastEvent.Unpaired) {
                onManualStop()
                pendingReceiverId?.let { peerStore.remove(it) }
                peerStore.remove(target.id)
                onState(CastSessionState.Refused(event.reason))
            }
            onEvent(event)
        } catch (e: Exception) {
            onState(CastSessionState.Error(e.message ?: "Frame decryption error"))
            webSocket.close(1008, "Decryption failure")
        }
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(code, reason)
    }

    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        onCleanup()
        if (currentState() !is CastSessionState.Refused && currentState() !is CastSessionState.Error) {
            onState(CastSessionState.Disconnected)
        }
        onScheduleReconnect()
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        onCleanup()
        if (currentState() !is CastSessionState.Refused) {
            onState(CastSessionState.Error(t.message ?: "WebSocket connection failed"))
        }
        onScheduleReconnect()
    }

    private fun handleHandshakeMessage(webSocket: WebSocket, message: CastHandshakeMessage) {
        when (message) {
            is CastHandshakeMessage.Auth -> handleAuthChallenge(webSocket, message)
            is CastHandshakeMessage.Unknown -> {
                pendingReceiverId = message.receiverId
                pendingReceiverName = message.receiverName
                startPairing(webSocket)
            }
            is CastHandshakeMessage.PairKey -> handlePairKey(webSocket, message)
            is CastHandshakeMessage.Welcome -> completeWelcome(message)
            is CastHandshakeMessage.Refused -> {
                onManualStop()
                pendingPairingResult?.let {
                    CastCrypto.secureWipe(it.sharedSecret)
                    it.sessionKeys.wipe()
                }
                onState(CastSessionState.Refused(message.reason))
                webSocket.close(1008, message.reason)
            }
            else -> throw SecurityException("Unexpected handshake message: $message")
        }
    }

    private fun handleAuthChallenge(webSocket: WebSocket, auth: CastHandshakeMessage.Auth) {
        pendingReceiverId = auth.peerId
        val knownPeer = peerStore.get(auth.peerId)?.takeUnless { it.revoked }
        if (knownPeer == null) {
            startPairing(webSocket)
            return
        }
        val storedSecret = knownPeer.decodedSecret()
        val serverNonce = CastCrypto.decodeBase64(auth.nonce)
        val expectedReceiverProof = CastCrypto.computeAuthProof(
            storedSecret = storedSecret,
            roleLabel = CastProtocol.AUTH_ROLE_RECEIVER,
            localNonce = serverNonce,
            remoteNonce = clientNonce,
            localPeerId = auth.peerId,
            remotePeerId = senderId,
        )
        if (!CastCrypto.verifyAuthProof(expectedReceiverProof, CastCrypto.decodeBase64(auth.proof))) {
            CastCrypto.secureWipe(storedSecret)
            startPairing(webSocket)
            return
        }

        val ephemeralKeyPair = CastCrypto.generateEphemeralKeyPair(CastCrypto.CURVE_SECP256R1)
        val serverPub = CastCrypto.decodePublicKey(auth.ephemeralPublicKey, CastCrypto.CURVE_SECP256R1)
        val ecdhSecret = CastCrypto.deriveSharedSecret(ephemeralKeyPair.private, serverPub, CastCrypto.CURVE_SECP256R1)
        onKeys(CastCrypto.deriveSessionKeys(storedSecret + ecdhSecret, clientNonce + serverNonce))
        CastCrypto.secureWipe(ecdhSecret)
        val senderProof = CastCrypto.computeAuthProof(
            storedSecret = storedSecret,
            roleLabel = CastProtocol.AUTH_ROLE_SENDER,
            localNonce = clientNonce,
            remoteNonce = serverNonce,
            localPeerId = senderId,
            remotePeerId = auth.peerId,
        )
        pendingAuthSecret = storedSecret
        webSocket.send(
            CastHandshakeCodec.encode(
                CastHandshakeMessage.Auth(
                    peerId = senderId,
                    nonce = CastCrypto.encodeBase64(clientNonce),
                    proof = CastCrypto.encodeBase64(senderProof),
                    ephemeralPublicKey = CastCrypto.encodePublicKey(ephemeralKeyPair.public),
                ),
            ),
        )
    }

    private fun startPairing(webSocket: WebSocket) {
        val pairing = SenderPairingHandshake(senderId, senderName)
        activePairing = pairing
        webSocket.send(CastHandshakeCodec.encode(pairing.createPairMessage()))
    }

    private fun handlePairKey(webSocket: WebSocket, pairKey: CastHandshakeMessage.PairKey) {
        val pairing = activePairing ?: throw SecurityException("Received PairKey without active pairing")
        val (reveal, result) = pairing.processPairKey(pairKey)
        pendingReceiverId = result.peerId
        pendingReceiverName = result.peerName
        val prompt = CastSessionState.PairingRequired(
            receiverId = result.peerId,
            receiverName = result.peerName,
            verificationCode = result.verificationCode,
        )
        onState(prompt)
        scope.launch {
            val approved = onPairingConfirm(prompt)
            if (!approved) {
                onManualStop()
                CastCrypto.secureWipe(result.sharedSecret)
                result.sessionKeys.wipe()
                onState(CastSessionState.Refused("sender_rejected_code"))
                webSocket.close(1008, "sender_rejected_code")
                return@launch
            }
            pendingPairingResult = result
            onKeys(result.sessionKeys)
            webSocket.send(CastHandshakeCodec.encode(reveal))
        }
    }

    private fun completeWelcome(welcome: CastHandshakeMessage.Welcome) {
        pendingPairingResult?.let { result ->
            val now = System.currentTimeMillis()
            peerStore.upsert(
                CastPairedPeer(
                    peerId = welcome.receiverId,
                    peerName = welcome.receiverName,
                    sharedSecretBase64 = CastCrypto.encodeBase64(result.sharedSecret),
                    pairedAtMs = now,
                    lastSeenMs = now,
                ),
            )
            CastCrypto.secureWipe(result.sharedSecret)
            pendingPairingResult = null
        } ?: peerStore.touch(welcome.receiverId)
        pendingAuthSecret?.let { CastCrypto.secureWipe(it) }
        pendingAuthSecret = null
        handshakeDone = true
        onHandshakeComplete()
        onState(
            CastSessionState.Connected(
                receiverId = welcome.receiverId,
                receiverName = welcome.receiverName,
                protocolVersion = welcome.protocolVersion,
                capabilities = welcome.capabilities,
            ),
        )
    }
}
