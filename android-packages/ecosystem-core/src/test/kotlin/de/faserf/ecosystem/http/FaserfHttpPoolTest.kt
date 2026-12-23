// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.http

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class FaserfHttpPoolTest {
    @Test
    fun derivedClientsShareConnectionPoolAndDispatcher() {
        val a = FaserfHttpPool.client(connectTimeoutMs = 3_000, readTimeoutMs = 6_000)
        val b = FaserfHttpPool.websocketClient(pingIntervalMs = 20_000)
        assertSame(a.connectionPool, b.connectionPool)
        assertSame(a.dispatcher, b.dispatcher)
        assertEquals(3_000, a.connectTimeoutMillis)
        assertEquals(0, b.readTimeoutMillis)
        assertEquals(20_000, b.pingIntervalMillis)
    }
}
