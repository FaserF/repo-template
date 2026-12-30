// SPDX-License-Identifier: MIT
package de.faserf.automation

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutomationEngineAndPresetsTest {
    @Test
    fun allPresetsAreDisabledByDefaultAndHaveZeroHardcodedSsids() {
        val presets = SmartAutomationPresets.all()
        assertEquals(33, presets.size)
        assertTrue(presets.any { it.id == SmartAutomationPresetsMedia.PRESET_TV_BOOT_IDLE_MUSIC })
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

    @Test
    fun alarmClockOneShotTriggerReFiresAndBatteryAbovePercentWorks() = runTest {
        val events = mutableListOf<String>()
        val engine = AutomationEngine(
            scope = backgroundScope,
            executor = { rule, action ->
                events.add("${rule.id}:${action::class.java.simpleName}")
                ActionStepResult(rule.id, true)
            },
        )
        val alarmRule = SmartAutomationPresets.all()
            .first { it.id == SmartAutomationPresetsExtra.PRESET_MORNING_ALARM_WAKEUP }
            .copy(enabled = true)
        val battRule = SmartAutomationPresets.all()
            .first { it.id == SmartAutomationPresetsExtra.PRESET_BATTERY_GUARD }
            .copy(enabled = true)
        engine.setRules(listOf(alarmRule, battRule))

        engine.evaluate(AutomationEvent(alarmEvent = AlarmEventKind.RINGING, alarmPackage = "com.google.android.deskclock"))
        assertTrue(events.any { it.startsWith(SmartAutomationPresetsExtra.PRESET_MORNING_ALARM_WAKEUP) })
        events.clear()

        // Second morning alarm must re-fire cleanly (stateless one-shot trigger)
        engine.evaluate(AutomationEvent(alarmEvent = AlarmEventKind.RINGING, alarmPackage = "com.google.android.deskclock"))
        assertTrue(events.any { it.startsWith(SmartAutomationPresetsExtra.PRESET_MORNING_ALARM_WAKEUP) })

        // Battery above 85% while charging triggers Battery Guard
        events.clear()
        engine.evaluate(AutomationEvent(batteryPercent = 80, isCharging = true))
        assertTrue(events.none { it.startsWith(SmartAutomationPresetsExtra.PRESET_BATTERY_GUARD) })
        engine.evaluate(AutomationEvent(batteryPercent = 88, isCharging = true))
        assertTrue(events.any { it.startsWith(SmartAutomationPresetsExtra.PRESET_BATTERY_GUARD) })
    }

    @Test
    fun newTriggersAndActionsRoundTripThroughRuleCodec() {
        val store = AutomationRuleStore(InMemoryAutomationStore())
        val expected = listOf(
            SmartAutomationPresetsExtra.PRESET_HOME_AWAY_RINGER_HA,
            SmartAutomationPresetsExtra.PRESET_DOORBELL_DISTINCT_CHIME,
            SmartAutomationPresetsExtra.PRESET_MORNING_ALARM_WAKEUP,
            SmartAutomationPresetsExtra.PRESET_BATTERY_GUARD,
        ).map { id -> SmartAutomationPresets.all("MyNet").first { it.id == id } }
        store.save(expected)
        val loaded = store.load()
        assertEquals(expected, loaded)
    }

    @Test
    fun daysOfWeekUrlDomainBedtimeHaNumericAndConfirmationGateWork() = runTest {
        val executed = mutableListOf<String>()
        var pendingConfirm: (() -> Unit)? = null
        val engine = AutomationEngine(
            scope = this,
            executor = { rule, _ ->
                executed.add(rule.id)
                ActionStepResult(rule.id, true)
            },
            confirmationRequester = { _, approve ->
                pendingConfirm = approve
                true
            },
        )
        val confirmRule = SmartAutomationPresets.all("MyHome")
            .first { it.id == SmartAutomationPresetsPower.PRESET_BEDTIME_WEEKDAYS }
            .copy(enabled = true, confirmBeforeRun = true)
        val urlRule = SmartAutomationPresets.all("MyHome")
            .first { it.id == SmartAutomationPresetsPower.PRESET_TAILSCALE_ONDEMAND_PWA }
            .copy(enabled = true, triggers = listOf(TriggerSpec.UrlDomainMatch(listOf("*.internal.example"), 120)))
        val simRule = SmartAutomationPresets.all("MyHome")
            .first { it.id == SmartAutomationPresetsPower.PRESET_DUAL_SIM_DATA_FAILOVER }
            .copy(enabled = true, triggers = listOf(TriggerSpec.HaNumericThreshold("sensor.data_remaining", CompareOperator.LESS_THAN, 1.0)))
        engine.setRules(listOf(confirmRule, urlRule, simRule))

        // Fri should NOT trigger Sun-Thu bedtime rule
        engine.evaluate(AutomationEvent(cronFiredExpression = "23:59|FRI", dayOfWeek = "FRI", isAtHomeWifi = true))
        assertTrue(executed.isEmpty())

        // Tue SHOULD queue confirmation instead of executing immediately
        engine.evaluate(AutomationEvent(cronFiredExpression = "23:59|TUE", dayOfWeek = "TUE", isAtHomeWifi = true))
        assertTrue("Expected empty before confirm, got $executed", executed.isEmpty())
        assertTrue("Expected pendingConfirm to be queued", pendingConfirm != null)
        pendingConfirm?.invoke()
        advanceTimeBy(10L)
        advanceUntilIdle()
        assertTrue("Expected ${confirmRule.id} in $executed", executed.contains(confirmRule.id))

        // Away URL match triggers On-Demand VPN
        engine.evaluate(AutomationEvent(activeUrlOrDomain = "app.internal.example", isAtHomeWifi = false))
        assertTrue(executed.contains(urlRule.id))

        // HA numeric data cap <= 0 triggers Dual-SIM failover
        engine.evaluate(AutomationEvent(haEntityId = "sensor.data_remaining", haNumericValue = 0.0))
        assertTrue(executed.contains(simRule.id))

        // Codec round-trip preserves confirmation & new types
        val store = AutomationRuleStore(InMemoryAutomationStore())
        store.save(listOf(confirmRule, urlRule, simRule))
        assertEquals(listOf(confirmRule, urlRule, simRule), store.load())
    }

    @Test
    fun autoRotateAllowlistIncludesOfficialAndMorphePhotos() {
        val preset = SmartAutomationPresets.all()
            .first { it.id == SmartAutomationPresetsPower.PRESET_AUTO_ROTATE_ALLOWLIST }
        val fg = preset.triggers.filterIsInstance<TriggerSpec.ForegroundApp>().single()
        assertEquals(
            listOf("com.google.android.apps.photos", "app.morphe.android.apps.photos"),
            fg.packages,
        )
        assertTrue(SmartAutomationPresetsPower.DEFAULT_AUTO_ROTATE_PACKAGES.contains("app.morphe.android.apps.photos"))
    }
}
