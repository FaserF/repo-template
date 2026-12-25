// SPDX-License-Identifier: MIT
package de.faserf.updater

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class LocalNetworkGuardTest {
    @Test
    fun classifiesLocalOverlayAndPublicAddresses() {
        assertTrue(LocalNetworkGuard.isLocalAddress(InetAddress.getByName("192.0.2.1").let { InetAddress.getByName("192.168.1.10") }))
        assertTrue(LocalNetworkGuard.isLocalAddress(InetAddress.getByName("10.0.0.5")))
        assertTrue(LocalNetworkGuard.isLocalAddress(InetAddress.getByName("172.16.4.2")))
        assertTrue(LocalNetworkGuard.isLocalAddress(InetAddress.getByName("100.64.0.1"))) // RFC 6598 CGNAT
        assertTrue(LocalNetworkGuard.isLocalAddress(InetAddress.getByName("100.127.255.254")))
        assertTrue(LocalNetworkGuard.isLocalAddress(InetAddress.getByName("169.254.1.2")))
        assertTrue(LocalNetworkGuard.isLocalAddress(InetAddress.getByName("127.0.0.1")))
        assertTrue(LocalNetworkGuard.isLocalAddress(InetAddress.getByName("fd00::1"))) // IPv6 ULA
        assertFalse(LocalNetworkGuard.isLocalAddress(InetAddress.getByName("100.128.0.1")))
        assertFalse(LocalNetworkGuard.isLocalAddress(InetAddress.getByName("1.1.1.1")))
    }

    @Test
    fun skipsPublicCodeHostsAndDetectsMdns() {
        assertFalse(LocalNetworkGuard.isLocalUrl("https://api.github.com/repos/example/app/releases"))
        assertTrue(LocalNetworkGuard.isLocalUrl("http://my-server.local:8123"))
        assertTrue(LocalNetworkGuard.isLocalUrl("http://localhost:8080"))
    }
}
