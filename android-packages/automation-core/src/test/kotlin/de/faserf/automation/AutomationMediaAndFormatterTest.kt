// SPDX-License-Identifier: MIT
package de.faserf.automation

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutomationMediaAndFormatterTest {
    @Test
    fun mediaOneShotTriggersReFireAndCastSessionHandlesEnterExit() = runTest {
        val fired = mutableListOf<String>()
        val engine = AutomationEngine(
            scope = this,
            executor = { rule, action ->
                fired.add("${rule.id}:${action::class.java.simpleName}")
                ActionStepResult(rule.id, true)
            },
        )
        val movieRule = SmartAutomationPresets.all()
            .first { it.id == SmartAutomationPresetsMedia.PRESET_CINEMA_MOVIE_START }
            .copy(enabled = true, exitActions = emptyList())
        val sponsorRule = SmartAutomationPresets.all()
            .first { it.id == SmartAutomationPresetsMedia.PRESET_SPONSORBLOCK_NOTIFY }
            .copy(enabled = true)
        val sleepRule = SmartAutomationPresets.all()
            .first { it.id == SmartAutomationPresetsMedia.PRESET_SLEEP_TIMER_SHUTDOWN }
            .copy(enabled = true)
        val castRule = SmartAutomationPresets.all()
            .first { it.id == SmartAutomationPresetsMedia.PRESET_CAST_HANDOFF_CINEMA }
            .copy(enabled = true)
        engine.setRules(listOf(movieRule, sponsorRule, sleepRule, castRule))

        engine.evaluate(AutomationEvent(mediaLifecycle = MediaLifecycleKind.STARTED, mediaSource = "video_tv", hourOfDay = 21))
        engine.evaluate(AutomationEvent(mediaLifecycle = MediaLifecycleKind.STARTED, mediaSource = "video_tv", hourOfDay = 21))
        assertEquals(2, fired.count { it == "${movieRule.id}:SwitchAmbilightPreset" })

        engine.evaluate(AutomationEvent(sponsorBlockCategory = "sponsor"))
        engine.evaluate(AutomationEvent(sponsorBlockCategory = "sponsor"))
        assertEquals(2, fired.count { it.startsWith(sponsorRule.id) })

        engine.evaluate(AutomationEvent(sleepTimerFinished = true))
        assertTrue(fired.any { it.startsWith(sleepRule.id) })

        fired.clear()
        engine.evaluate(AutomationEvent(castConnected = true, castTargetName = "Living Room TV"))
        assertTrue(fired.any { it.startsWith(castRule.id) })
        assertEquals("Living Room TV", engine.variables.get("CAST_TARGET"))

        fired.clear()
        engine.evaluate(AutomationEvent(castConnected = false, castTargetName = "Living Room TV"))
        advanceUntilIdle()
        assertTrue(fired.any { it == "${castRule.id}:SwitchAmbilightPreset" })
    }

    @Test
    fun mediaTriggersActionsAndFleetSyncCodecRoundTripLosslessly() {
        val custom = AutomationRule(
            id = "media_roundtrip_1",
            name = "Cinema Sync",
            domain = AutomationDomain.LAUNCHER,
            enabled = true,
            triggers = listOf(
                TriggerSpec.MediaPlaybackLifecycle(MediaLifecycleKind.STARTED, "video"),
                TriggerSpec.SponsorBlockTriggered("intro"),
                TriggerSpec.SleepTimerFinished,
                TriggerSpec.CastSessionChanged(connected = true, targetName = "TV"),
            ),
            actions = listOf(
                ActionSpec.PlayMediaTarget("media://movie/42", mode = "video", deviceTarget = "tv"),
                ActionSpec.SwitchAudioVideoMode("cinema"),
                ActionSpec.SetAudioEqProfile("bass_boost"),
                ActionSpec.SwitchAmbilightPreset("dynamic"),
                ActionSpec.TransferCastPlayback("Bedroom Speaker"),
            ),
        )
        val store = AutomationRuleStore(InMemoryAutomationStore())
        store.save(listOf(custom))
        assertEquals(listOf(custom), store.load())

        val payload = FleetRoutineSyncPayload(
            schemaVersion = FleetRoutineSyncCodec.CURRENT_SCHEMA_VERSION,
            sourceDeviceId = "phone-pixel",
            updatedAtMs = 1_750_000_000_000L,
            rules = SmartAutomationPresetsMedia.all() + custom,
            deletedRuleIds = listOf("old_rule_1"),
        )
        val decoded = FleetRoutineSyncCodec.decode(FleetRoutineSyncCodec.encode(payload))
        assertNotNull(decoded)
        assertEquals(payload, decoded)
        assertNull(FleetRoutineSyncCodec.decode(""))
        assertNull(FleetRoutineSyncCodec.decode("{}"))
    }

    @Test
    fun humanFormatterProducesReadableEnAndDeLabelsForAllNewSpecsAndPresets() {
        val presets = SmartAutomationPresets.all("HomeNet")
        presets.forEach { rule ->
            listOf(AutomationLocale.EN, AutomationLocale.DE).forEach { locale ->
                val summary = AutomationHumanFormatter.formatRuleSummary(rule, locale)
                assertTrue("Empty summary for ${rule.id}", summary.isNotBlank())
                assertFalse("Raw kotlin dump in $summary", summary.contains("TriggerSpec.") || summary.contains("ActionSpec."))
            }
        }
        val en = AutomationHumanFormatter.formatTrigger(TriggerSpec.SleepTimerFinished, AutomationLocale.EN)
        val de = AutomationHumanFormatter.formatTrigger(TriggerSpec.SleepTimerFinished, AutomationLocale.DE)
        assertEquals("Sleep timer finished", en)
        assertEquals("Schlaftimer abgelaufen", de)

        val eqDe = AutomationHumanFormatter.formatAction(ActionSpec.SetAudioEqProfile("cinema"), AutomationLocale.DE)
        assertTrue(eqDe.contains("EQ-Profil"))
        val castEn = AutomationHumanFormatter.formatAction(ActionSpec.TransferCastPlayback("Studio"), AutomationLocale.EN)
        assertEquals("Transfer Cast to Studio", castEn)
    }
}
