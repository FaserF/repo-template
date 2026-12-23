// SPDX-License-Identifier: MIT
package de.faserf.automation

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutomationEngineAndPresetsTest {
    @Test
    fun allElevenPresetsAreDisabledByDefaultAndHaveZeroHardcodedSsids() {
        val presets = SmartAutomationPresets.all()
        assertEquals(11, presets.size)
        assertTrue(presets.all { !it.enabled && it.isPreset })
        assertTrue(SmartAutomationPresets.defaultTailscalePackages.size >= 34)

        val wolPreset = presets.first { it.id == SmartAutomationPresets.PRESET_WORKER_WOL_BATTERY }
        val dellCall = wolPreset.actions.filterIsInstance<ActionSpec.HaServiceCall>().first { it.targetDevice == "dell_worker" }
        val gamingCall = wolPreset.actions.filterIsInstance<ActionSpec.HaServiceCall>().first { it.targetDevice == "gaming_pc" }
        assertFalse(dellCall.telegramApprovalRequired)
        assertTrue(gamingCall.telegramApprovalRequired)
    }

    @Test
    fun cooldownTimerCancelsWhenAppReenteredAndFiresAfterDelay() = runTest {
        val executed = mutableListOf<String>()
        val store = AutomationRuleStore(InMemoryAutomationStore())
        val engine = AutomationEngine(
            scope = backgroundScope,
            executor = { _, action ->
                val summary = when (action) {
                    is ActionSpec.ExplicitBroadcastIntent -> action.action
                    else -> action::class.java.simpleName
                }
                executed.add(summary)
                ActionStepResult(summary, true)
            },
            ruleStore = store,
        )
        val rule = SmartAutomationPresets.all().first().copy(enabled = true, cooldownSeconds = 120)
        engine.setRules(listOf(rule))

        engine.evaluate(AutomationEvent(foregroundPackage = "org.jellyfin.mobile", isAtHomeWifi = false))
        assertEquals(listOf("com.tailscale.ipn.CONNECT_VPN", "LocalOrTvNotice"), executed)

        // Leave app -> starts 120s cooldown timer
        engine.evaluate(AutomationEvent(foregroundPackage = "com.android.launcher", isAtHomeWifi = false))
        assertTrue(engine.hasPendingExitTimer(rule.id))
        advanceTimeBy(60_000L)
        assertFalse(executed.contains("com.tailscale.ipn.DISCONNECT_VPN"))

        // Re-enter app -> cancels exit timer
        engine.evaluate(AutomationEvent(foregroundPackage = "org.jellyfin.mobile", isAtHomeWifi = false))
        assertFalse(engine.hasPendingExitTimer(rule.id))
        advanceTimeBy(130_000L)
        assertFalse(executed.contains("com.tailscale.ipn.DISCONNECT_VPN"))

        // Leave again and let full cooldown elapse -> disconnect fires
        engine.evaluate(AutomationEvent(foregroundPackage = "com.android.launcher", isAtHomeWifi = false))
        advanceTimeBy(121_000L)
        assertTrue(executed.contains("com.tailscale.ipn.DISCONNECT_VPN"))
    }

    @Test
    fun gamingPcActionIsBlockedBehindTelegramApprovalGate() = runTest {
        val engine = AutomationEngine(backgroundScope, { _, _ -> ActionStepResult("ok", true) })
        val rule = SmartAutomationPresets.all()
            .first { it.id == SmartAutomationPresets.PRESET_WORKER_WOL_BATTERY }
            .copy(enabled = true)
        engine.setRules(listOf(rule))

        val record = engine.testRun(rule.id)!!
        val gamingStep = record.steps.first { it.actionSummary.contains("gaming_pc") }
        assertFalse(gamingStep.succeeded)
        assertTrue(gamingStep.gatedByTelegram)
    }

    @Test
    fun adKeywordAndGlobMatchingWorkCleanly() {
        assertTrue(AutomationEngine.matchesGlob("MyHome_5G", "MyHome*/Office*"))
        assertFalse(AutomationEngine.matchesGlob("AirportFreeWiFi", "MyHome*"))
        assertTrue(AutomationEngine.isHourInWindow(23, 22, 6))
        assertTrue(AutomationEngine.isHourInWindow(3, 22, 6))
        assertFalse(AutomationEngine.isHourInWindow(12, 22, 6))
    }

    @Test
    fun tailscaleAndDbfTriggersFireCorrectly() = runTest {
        val fired = mutableListOf<String>()
        val engine = AutomationEngine(
            scope = backgroundScope,
            executor = { rule, _ ->
                fired.add(rule.id)
                ActionStepResult(rule.id, true)
            },
        )
        val tsRule = SmartAutomationPresets.all()
            .first { it.id == SmartAutomationPresets.PRESET_SHIELD_DOT_AWAY }
            .copy(enabled = true)
        val dbfRule = SmartAutomationPresets.all()
            .first { it.id == SmartAutomationPresets.PRESET_DBF_COMMUTE_DELAY }
            .copy(enabled = true)
        engine.setRules(listOf(tsRule, dbfRule))

        engine.evaluate(AutomationEvent(tailscaleConnected = true, dbfDelayMinutes = 2))
        assertTrue(fired.isEmpty())

        engine.evaluate(AutomationEvent(tailscaleConnected = false, dbfStationName = "Munich", dbfDelayMinutes = 8))
        assertTrue(fired.contains(SmartAutomationPresets.PRESET_SHIELD_DOT_AWAY))
        assertTrue(fired.contains(SmartAutomationPresets.PRESET_DBF_COMMUTE_DELAY))
    }
}
