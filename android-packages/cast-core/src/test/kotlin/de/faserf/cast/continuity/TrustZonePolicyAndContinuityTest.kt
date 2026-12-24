package de.faserf.cast.continuity

import de.faserf.cast.crypto.TrustZone
import de.faserf.cast.crypto.TrustZonePolicy
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrustZonePolicyAndContinuityTest {
    @Test
    fun trustZoneClassifiesLanAndWanAddressesStrictly() {
        assertEquals(TrustZone.HOME_LAN, TrustZonePolicy.classify("/192.168.1.42:48640"))
        assertEquals(TrustZone.HOME_LAN, TrustZonePolicy.classify("10.0.0.5:1234"))
        assertEquals(TrustZone.HOME_LAN, TrustZonePolicy.classify("172.16.10.2"))
        assertEquals(TrustZone.HOME_LAN, TrustZonePolicy.classify("172.31.255.254"))
        assertEquals(TrustZone.HOME_LAN, TrustZonePolicy.classify("127.0.0.1:8080"))
        assertEquals(TrustZone.HOME_LAN, TrustZonePolicy.classify("localhost"))
        assertEquals(TrustZone.HOME_LAN, TrustZonePolicy.classify("169.254.12.34"))
        assertEquals(TrustZone.HOME_LAN, TrustZonePolicy.classify("[::1]:48640"))
        assertEquals(TrustZone.HOME_LAN, TrustZonePolicy.classify("fe80::1%eth0"))
        assertEquals(TrustZone.HOME_LAN, TrustZonePolicy.classify("fd12:3456::1"))
        assertEquals(TrustZone.HOME_LAN, TrustZonePolicy.classify("::ffff:192.168.1.10"))

        // Construct RFC6598 CGNAT addresses via raw octets.
        val cgnatLow = InetAddress.getByAddress(byteArrayOf(100, 64, 0, 1))
        val cgnatHigh = InetAddress.getByAddress(byteArrayOf(100, 127, 255.toByte(), 254.toByte()))
        val cgnatMapped = InetAddress.getByAddress(
            byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF.toByte(), 0xFF.toByte(), 100, 64, 1, 2),
        )
        assertEquals(TrustZone.REMOTE_WAN, TrustZonePolicy.classify(cgnatLow))
        assertEquals(TrustZone.REMOTE_WAN, TrustZonePolicy.classify(cgnatHigh))
        assertEquals(TrustZone.REMOTE_WAN, TrustZonePolicy.classify(cgnatMapped))
        assertEquals(TrustZone.REMOTE_WAN, TrustZonePolicy.classify("172.32.0.1"))
        assertEquals(TrustZone.REMOTE_WAN, TrustZonePolicy.classify("100.128.0.1"))
        assertEquals(TrustZone.REMOTE_WAN, TrustZonePolicy.classify("203.0.113.10:48640"))
        assertEquals(TrustZone.REMOTE_WAN, TrustZonePolicy.classify("unknown-host"))
        assertEquals(TrustZone.REMOTE_WAN, TrustZonePolicy.classify(null))

        assertFalse(TrustZonePolicy.requiresExplicitApproval("192.168.1.20", hubFingerprintMatches = true))
        assertTrue(TrustZonePolicy.requiresExplicitApproval("192.168.1.20", hubFingerprintMatches = false))
        assertTrue(TrustZonePolicy.requiresExplicitApproval(cgnatLow.hostAddress, hubFingerprintMatches = true))
        assertTrue(TrustZonePolicy.requiresExplicitApproval("203.0.113.10", hubFingerprintMatches = true))
    }

    @Test
    fun clipboardPrivacyFilterBlocksSecretsAndAllowsSafeText() {
        assertFalse(ClipboardPrivacyFilter.isAllowed("sk-1234567890abcdef1234"))
        assertFalse(ClipboardPrivacyFilter.isAllowed("Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.abcdefghijkl.mnop"))
        assertFalse(ClipboardPrivacyFilter.isAllowed("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U"))
        assertFalse(ClipboardPrivacyFilter.isAllowed("password=mySuperSecretValue"))
        assertFalse(ClipboardPrivacyFilter.isAllowed("Your verification code is 482910"))
        assertFalse(ClipboardPrivacyFilter.isAllowed("PIN: 1234"))
        assertFalse(ClipboardPrivacyFilter.isAllowed("-----BEGIN OPENSSH PRIVATE KEY-----"))
        assertFalse(ClipboardPrivacyFilter.isAllowed("hello world", isSensitive = true))
        assertFalse(ClipboardPrivacyFilter.isAllowed("hello world", kidsMode = true))
        assertFalse(ClipboardPrivacyFilter.isAllowed("   "))

        val ok = ClipboardPrivacyFilter.evaluate("https://example.org/watch?v=12345")
        assertTrue(ok.allowed)
        assertNull(ok.reason)
        assertTrue(ClipboardPrivacyFilter.isAllowed("Meet at 18:30 in the living room"))
    }

    @Test
    fun nfcHandoffUriCodecRoundTripsAndRejectsInvalidUris() {
        val req = NfcHandoffRequest(target = "peer:tv living", room = "Living Room", mode = NfcHandoffUriCodec.MODE_PUSH)
        val encoded = NfcHandoffUriCodec.encode(req)
        assertTrue(encoded.startsWith("faserf-handoff://tap?"))
        val parsed = NfcHandoffUriCodec.parse(encoded)
        assertNotNull(parsed)
        assertEquals(req, parsed)

        val defaultMode = NfcHandoffUriCodec.parse("faserf-handoff://tap?target=tv1&mode=invalid")
        assertEquals(NfcHandoffUriCodec.MODE_TOGGLE, defaultMode?.mode)
        assertNull(defaultMode?.room)

        assertNull(NfcHandoffUriCodec.parse("https://example.org/tap?target=tv1"))
        assertNull(NfcHandoffUriCodec.parse("faserf-handoff://other?target=tv1"))
        assertNull(NfcHandoffUriCodec.parse("faserf-handoff://tap?room=kitchen"))
        assertNull(NfcHandoffUriCodec.parse(""))
    }
}
