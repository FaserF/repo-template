// SPDX-License-Identifier: MIT
package de.faserf.tvremote

import de.faserf.tvremote.transport.ConnectionState
import de.faserf.tvremote.transport.DualTransportCoordinator
import de.faserf.tvremote.transport.MqttFallbackBridge
import de.faserf.tvremote.transport.RemoteKey
import de.faserf.tvremote.transport.ShellResult
import de.faserf.tvremote.transport.TransportKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DualTransportTest {
    @Test
    fun routesKeysToWsFastPathAndShellToAdb() = runTest {
        val adb = FakeTvTransport(kind = TransportKind.ADB_DIRECT) { Result.success(ShellResult("ok")) }
        val ws = FakeTvTransport(kind = TransportKind.COMPANION_WS)
        val coord = DualTransportCoordinator(adb = adb, companionWs = ws)

        assertEquals(TransportKind.COMPANION_WS, coord.kind)
        assertTrue(coord.sendKey(RemoteKey.DPAD_UP).isSuccess)
        assertEquals(listOf(RemoteKey.DPAD_UP), ws.keys)
        assertTrue(adb.keys.isEmpty())

        val shell = coord.shell("echo hi").getOrThrow()
        assertEquals("ok", shell.stdout)
        assertEquals(listOf("echo hi"), adb.commands)
    }

    @Test
    fun fallsBackToAdbWhenWsFailsAndMqttWhenBothOffline() = runTest {
        val adb = FakeTvTransport(kind = TransportKind.ADB_DIRECT)
        val ws = FakeTvTransport(kind = TransportKind.COMPANION_WS).apply { failKeys = true }
        val mqttLog = mutableListOf<String>()
        val mqtt = MqttFallbackBridge { suffix, payload ->
            mqttLog.add("$suffix:$payload")
            Result.success(Unit)
        }
        val coord = DualTransportCoordinator(adb = adb, companionWs = ws, mqttFallback = mqtt)

        assertTrue(coord.sendKey(RemoteKey.HOME).isSuccess)
        assertEquals(listOf(RemoteKey.HOME), adb.keys)

        ws.setState(ConnectionState.DISCONNECTED)
        adb.setState(ConnectionState.DISCONNECTED)
        assertTrue(coord.sendKey(RemoteKey.BACK).isSuccess)
        assertEquals(1, mqttLog.size)
        assertTrue(mqttLog.single().startsWith("key:"))
    }
}
