// SPDX-License-Identifier: MIT
package de.faserf.tvremote

import de.faserf.tvremote.devices.InMemoryTvKeyValueStore
import de.faserf.tvremote.devices.TvAccessManager
import de.faserf.tvremote.transport.AdbWirelessPairing
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvAccessParserTest {
    @Test
    fun parsesKeysMarksMineAndRefusesToRevokeOwnKey() = runTest {
        val store = InMemoryTvKeyValueStore()
        val manager = TvAccessManager(store)
        val ownLine = "QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVo= phone@faserf"
        val otherLine = "WlZYV1ZVVFNSUVBPTk1MTEtKSUhHRkVEQ0I= laptop@other"
        val ownFp = AdbWirelessPairing.computeAdbKeyFingerprint(ownLine)

        val parsed = manager.parseAuthorizedKeys(listOf(ownLine, otherLine), ownFp)
        assertEquals(2, parsed.size)
        assertTrue(parsed.first { it.label == "phone@faserf" }.isMine)
        assertFalse(parsed.first { it.label == "laptop@other" }.isMine)

        val transport = FakeTvTransport().apply {
            adbKeysStore = mutableListOf(ownLine, otherLine)
        }
        val revokeOwn = manager.revokeKey(transport, parsed, ownFp, ownFp)
        assertTrue(revokeOwn.isFailure)

        val revokedCount = manager.revokeOthers(transport, parsed, ownFp).getOrThrow()
        assertEquals(1, revokedCount)
        assertEquals(listOf(ownLine), transport.adbKeysStore)
    }

    @Test
    fun pairingPacketRoundTripsHeader() {
        val frame = AdbWirelessPairing.encodePairingPacket(
            AdbWirelessPairing.PACKET_SPAKE2_MSG,
            byteArrayOf(1, 2, 3, 4),
        )
        val header = AdbWirelessPairing.decodePairingHeader(frame)
        assertEquals(AdbWirelessPairing.PROTOCOL_VERSION, header.version)
        assertEquals(AdbWirelessPairing.PACKET_SPAKE2_MSG, header.type)
        assertEquals(4, header.payloadSize)
    }
}
