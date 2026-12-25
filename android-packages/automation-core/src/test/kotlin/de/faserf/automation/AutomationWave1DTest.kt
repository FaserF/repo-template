// SPDX-License-Identifier: MIT
package de.faserf.automation

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

@OptIn(ExperimentalCoroutinesApi::class)
class AutomationWave1DTest {
    @Test
    fun mediaTriggersAndActionsEvaluateAndRoundTripThroughCodec() = runTest {
        val fired = mutableListOf<String>()
        val engine = AutomationEngine(
            scope = backgroundScope,
            executor = { rule, action ->
                fired.add("${rule.id}:${action::class.java.simpleName}")
                ActionStepResult(action::class.java.simpleName, true)
            },
        )
        val mediaRules = SmartAutomationPresets.mediaPresets().map { it.copy(enabled = true) }
        assertEquals(6, mediaRules.size)
        assertTrue(SmartAutomationPresetsMedia.all().all { !it.enabled && it.isPreset })
        assertTrue(SmartAutomationPresets.all().any { it.id == SmartAutomationPresetsMedia.PRESET_CINEMA_MOVIE_START })
        assertTrue(SmartAutomationPresets.all().any { it.id == SmartAutomationPresetsMedia.PRESET_TV_BOOT_IDLE_MUSIC })
        val bootIdleTrigger = TriggerSpec.BootOrWakeIdle(idleSeconds = 120, onBoot = true, onScreenWake = true)
        val bootIdleStep = AutomationStepDescriptors.describe(bootIdleTrigger, localeTag = "en")
        assertEquals(AutomationStepKind.TRIGGER, bootIdleStep.kind)
        assertFalse(bootIdleStep.subtitle.contains("TriggerSpec"))
        assertTrue(AutomationHumanFormatter.formatTrigger(bootIdleTrigger, locale = AutomationLocale.EN).isNotBlank())

        engine.setRules(mediaRules)

        // Cinema movie start after sunset
        engine.evaluate(
            AutomationEvent(
                mediaLifecycle = MediaLifecycleKind.STARTED,
                mediaSource = "video",
                hourOfDay = 21,
            ),
        )
        assertTrue(fired.contains("${SmartAutomationPresetsMedia.PRESET_CINEMA_MOVIE_START}:SwitchAmbilightPreset"))
        assertTrue(fired.contains("${SmartAutomationPresetsMedia.PRESET_CINEMA_MOVIE_START}:SetAudioEqProfile"))

        // Sleep timer finished
        engine.evaluate(AutomationEvent(sleepTimerFinished = true))
        assertTrue(fired.contains("${SmartAutomationPresetsMedia.PRESET_SLEEP_TIMER_SHUTDOWN}:MediaTransportAction"))
        assertTrue(fired.contains("${SmartAutomationPresetsMedia.PRESET_SLEEP_TIMER_SHUTDOWN}:SwitchAmbilightPreset"))

        // SponsorBlock skip
        engine.evaluate(AutomationEvent(sponsorBlockCategory = "sponsor"))
        assertTrue(fired.contains("${SmartAutomationPresetsMedia.PRESET_SPONSORBLOCK_NOTIFY}:LocalOrTvNotice"))

        // Cast session connected
        engine.evaluate(AutomationEvent(castConnected = true, castTargetName = "Living Room TV"))
        assertTrue(fired.contains("${SmartAutomationPresetsMedia.PRESET_CAST_HANDOFF_CINEMA}:SwitchAmbilightPreset"))

        // Full codec round-trip for all media presets + TransferCastPlayback
        val extraRule = AutomationRule(
            id = "cast_transfer_custom",
            name = "Cast Handoff",
            triggers = listOf(TriggerSpec.CastSessionChanged(connected = true, targetName = "TV")),
            actions = listOf(
                ActionSpec.PlayMediaTarget("media://movie/42", mode = "video", deviceTarget = "tv"),
                ActionSpec.SwitchAudioVideoMode("audio"),
                ActionSpec.SetAudioEqProfile("cinema"),
                ActionSpec.SwitchAmbilightPreset("cinema"),
                ActionSpec.TransferCastPlayback("Living Room TV"),
            ),
        )
        val allToPersist = SmartAutomationPresetsMedia.all() + extraRule
        val store = AutomationRuleStore(InMemoryAutomationStore())
        store.save(allToPersist)
        assertEquals(allToPersist, store.load())
    }

    @Test
    fun stepDescriptorsProduceLocalizedTitlesCategoriesIconsAndEditableFields() {
        val triggerEn = AutomationStepDescriptors.describe(
            TriggerSpec.MediaPlaybackLifecycle(MediaLifecycleKind.STARTED, sourceFilter = "video"),
            localeTag = "en",
        )
        assertEquals(AutomationStepKind.TRIGGER, triggerEn.kind)
        assertEquals("Media Playback", triggerEn.title)
        assertEquals("Media", triggerEn.category)
        assertEquals("play_circle", triggerEn.iconKey)
        assertFalse(triggerEn.subtitle.contains("TriggerSpec"))
        assertTrue(triggerEn.editableFields.any { it.key == "kind" && it.value == "STARTED" })

        val triggerDe = AutomationStepDescriptors.describe(
            TriggerSpec.SleepTimerFinished,
            localeTag = "de-DE",
        )
        assertEquals("Sleep-Timer beendet", triggerDe.title)
        assertEquals("Medien", triggerDe.category)

        val cond = AutomationStepDescriptors.describe(ConditionSpec.TimeWindow(19, 2), localeTag = "en")
        assertEquals(AutomationStepKind.CONDITION, cond.kind)
        assertEquals(2, cond.editableFields.size)

        val action = AutomationStepDescriptors.describe(
            ActionSpec.SwitchAmbilightPreset("cinema"),
            localeTag = "de",
        )
        assertEquals(AutomationStepKind.ACTION, action.kind)
        assertEquals("Ambilight-Preset", action.title)
        assertEquals("Ambilight", action.category)
        assertTrue(action.editableFields.any { it.key == "preset" && it.value == "cinema" })
        assertFalse(action.subtitle.contains("ActionSpec"))
    }

    @Test
    fun routineFleetSyncCodecRoundTripsPlaintextAndEncryptedEnvelopes() {
        val rules = SmartAutomationPresetsMedia.all()
        val plainEnvelope = RoutineFleetSyncEnvelope(
            revision = 42L,
            originDevice = "pixel-9-pro",
            timestampMs = 1_780_000_000_000L,
            rules = rules,
            keyId = "fleet-key-v1",
        )
        val plainJson = RoutineFleetSyncCodec.encodeEnvelope(plainEnvelope)
        val decodedPlain = RoutineFleetSyncCodec.decodeEnvelope(plainJson).getOrThrow()
        assertEquals(42L, decodedPlain.revision)
        assertEquals("pixel-9-pro", decodedPlain.originDevice)
        assertEquals(1_780_000_000_000L, decodedPlain.timestampMs)
        assertEquals(rules, decodedPlain.rules)

        // Encrypted envelope round-trip with deterministic test cipher
        val encJson = RoutineFleetSyncCodec.encodeEncryptedEnvelope(
            revision = 43L,
            originDevice = "google-tv-living",
            timestampMs = 1_780_000_005_000L,
            rules = rules,
            keyId = "fleet-key-v1",
        ) { plainBytes ->
            val xored = ByteArray(plainBytes.size) { i -> (plainBytes[i].toInt() xor 0x5A).toByte() }
            EncryptedRoutinePayload(
                ciphertextBase64 = Base64.getEncoder().encodeToString(xored),
                nonceBase64 = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)),
                algorithm = RoutineFleetSyncCodec.DEFAULT_ENCRYPTION_ALG,
            )
        }
        assertFalse(encJson.contains("preset_cinema_movie_start"))
        val encryptedShell = RoutineFleetSyncCodec.decodeEnvelope(encJson).getOrThrow()
        assertTrue(encryptedShell.rules.isEmpty())
        assertEquals("fleet-key-v1", encryptedShell.keyId)

        val decrypted = RoutineFleetSyncCodec.decodeEncryptedEnvelope(encJson) { payload, _ ->
            val raw = Base64.getDecoder().decode(payload.ciphertextBase64)
            ByteArray(raw.size) { i -> (raw[i].toInt() xor 0x5A).toByte() }
        }.getOrThrow()
        assertEquals(43L, decrypted.revision)
        assertEquals("google-tv-living", decrypted.originDevice)
        assertEquals(rules, decrypted.rules)

        assertTrue(RoutineFleetSyncCodec.decodeEnvelope("{}").isFailure)
    }
}
