// SPDX-License-Identifier: MIT
package de.faserf.automation

/**
 * Smart opt-in Media, Music, Ambilight, SponsorBlock, Sleep Timer & Cast presets.
 * All presets ship `enabled = false` with zero hardcoded private hosts, SSIDs, or entity IDs.
 */
object SmartAutomationPresetsMedia {
    const val PRESET_CINEMA_MOVIE_START = "preset_cinema_movie_start"
    const val PRESET_MORNING_ALARM_RADIO = "preset_morning_alarm_radio"
    const val PRESET_SLEEP_TIMER_SHUTDOWN = "preset_sleep_timer_shutdown"
    const val PRESET_CAST_HANDOFF_CINEMA = "preset_cast_handoff_cinema"
    const val PRESET_SPONSORBLOCK_NOTIFY = "preset_sponsorblock_notify"
    const val PRESET_TV_BOOT_IDLE_MUSIC = "preset_tv_boot_idle_music"

    fun all(): List<AutomationRule> = listOf(
        AutomationRule(
            id = PRESET_CINEMA_MOVIE_START,
            name = "Cinema Movie Start (Lights + Ambilight + EQ)",
            description = "When video playback starts after sunset: dim HA lights, switch Ambilight to cinema preset, apply cinema EQ, and mute ad breaks.",
            domain = AutomationDomain.LAUNCHER,
            enabled = false,
            isPreset = true,
            triggers = listOf(
                TriggerSpec.MediaPlaybackLifecycle(MediaLifecycleKind.STARTED, sourceFilter = "video"),
            ),
            conditions = listOf(ConditionSpec.TimeWindow(startHour = 19, endHour = 2)),
            actions = listOf(
                ActionSpec.HaServiceCall("light", "turn_on", targetDevice = "", data = mapOf("brightness_pct" to "15")),
                ActionSpec.SwitchAmbilightPreset("cinema"),
                ActionSpec.SetAudioEqProfile("cinema"),
                ActionSpec.LocalOrTvNotice("Cinema mode active — ad-silence ready", targetTv = true),
            ),
            exitActions = listOf(
                ActionSpec.HaServiceCall("light", "turn_on", targetDevice = "", data = mapOf("brightness_pct" to "70")),
                ActionSpec.SwitchAmbilightPreset("bias"),
                ActionSpec.SetAudioEqProfile("balanced"),
            ),
            tags = listOf("media", "cinema", "ambilight", "eq"),
        ),
        AutomationRule(
            id = PRESET_MORNING_ALARM_RADIO,
            name = "Morning Alarm → Start Music Radio",
            description = "When your morning alarm is dismissed, switches to audio mode, applies the vocal clarity EQ profile, and starts morning radio.",
            domain = AutomationDomain.LAUNCHER,
            enabled = false,
            isPreset = true,
            triggers = listOf(
                TriggerSpec.AlarmClockEvent(
                    event = AlarmEventKind.DISMISSED,
                    packagePattern = "com.google.android.deskclock*",
                ),
            ),
            actions = listOf(
                ActionSpec.SwitchAudioVideoMode("audio"),
                ActionSpec.SetAudioEqProfile("morning_voice"),
                ActionSpec.PlayMediaTarget(targetUri = "radio://morning", mode = "audio", deviceTarget = "local"),
            ),
            tags = listOf("morning", "music", "radio", "alarm"),
        ),
        AutomationRule(
            id = PRESET_SLEEP_TIMER_SHUTDOWN,
            name = "Sleep Timer Finished → Dim & Pause",
            description = "Pauses playback, turns Ambilight off, and enables Do Not Disturb when the sleep timer finishes.",
            domain = AutomationDomain.LAUNCHER,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.SleepTimerFinished),
            actions = listOf(
                ActionSpec.MediaTransportAction(MediaActionKind.PAUSE),
                ActionSpec.SwitchAmbilightPreset("off"),
                ActionSpec.AudioVolumeDnd(AudioControlKind.ENABLE_DND),
            ),
            tags = listOf("media", "sleep", "ambilight"),
        ),
        AutomationRule(
            id = PRESET_CAST_HANDOFF_CINEMA,
            name = "Cast Session Connected → Cinema Preset",
            description = "Switches Ambilight to cinema preset and shows a TV notice when a Cast session connects.",
            domain = AutomationDomain.LAUNCHER,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.CastSessionChanged(connected = true)),
            actions = listOf(
                ActionSpec.SwitchAmbilightPreset("cinema"),
                ActionSpec.LocalOrTvNotice("Cast session active", targetTv = true),
            ),
            exitActions = listOf(
                ActionSpec.SwitchAmbilightPreset("off"),
            ),
            tags = listOf("cast", "media", "ambilight"),
        ),
        AutomationRule(
            id = PRESET_SPONSORBLOCK_NOTIFY,
            name = "SponsorBlock Skip Notice",
            description = "Shows a subtle notice whenever SponsorBlock skips a sponsored segment.",
            domain = AutomationDomain.LAUNCHER,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.SponsorBlockTriggered(category = "sponsor")),
            actions = listOf(
                ActionSpec.LocalOrTvNotice("Skipped sponsored segment", targetTv = false),
            ),
            tags = listOf("media", "sponsorblock"),
        ),
        AutomationRule(
            id = PRESET_TV_BOOT_IDLE_MUSIC,
            name = "TV Boot/Wake Idle → Resume Music Hub (18%)",
            description = "After boot or screen wake with 2 minutes of no interaction, sets media volume to 18% and resumes native Music Hub playback.",
            domain = AutomationDomain.LAUNCHER,
            enabled = false,
            isPreset = true,
            triggers = listOf(
                TriggerSpec.BootOrWakeIdle(idleSeconds = 120, onBoot = true, onScreenWake = true),
            ),
            actions = listOf(
                ActionSpec.AudioVolumeDnd(AudioControlKind.SET_MEDIA_VOLUME, volumePercent = 18),
                ActionSpec.MediaTransportAction(MediaActionKind.RESUME),
            ),
            cooldownSeconds = 60,
            tags = listOf("tv", "boot", "idle", "music", "music-hub"),
        ),
    )
}
