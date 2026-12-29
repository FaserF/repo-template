// SPDX-License-Identifier: MIT
package de.faserf.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MqttClientManagerSleepTest {
    @Test
    fun sleepsOnlyWhenCellularDischargingNoBurstAndPolicyEnabled() {
        val alwaysSleep: (Boolean, Boolean) -> Boolean = { cellular, charging -> cellular && !charging }
        val neverSleep: (Boolean, Boolean) -> Boolean = { _, _ -> false }

        // Sleeps when discharging on cellular and burst expired
        assertTrue(MqttClientManager.shouldSleepOnCellularEval(true, false, 2_000L, 1_000L, alwaysSleep))
        // Does NOT sleep on Wi-Fi/Ethernet
        assertFalse(MqttClientManager.shouldSleepOnCellularEval(false, false, 2_000L, 0L, alwaysSleep))
        // Does NOT sleep while charging
        assertFalse(MqttClientManager.shouldSleepOnCellularEval(true, true, 2_000L, 0L, alwaysSleep))
        // Does NOT sleep during active wake burst
        assertFalse(MqttClientManager.shouldSleepOnCellularEval(true, false, 2_000L, 62_000L, alwaysSleep))
        // Does NOT sleep when policy disables it (e.g. UnifiedPush not registered)
        assertFalse(MqttClientManager.shouldSleepOnCellularEval(true, false, 2_000L, 0L, neverSleep))
    }
}
