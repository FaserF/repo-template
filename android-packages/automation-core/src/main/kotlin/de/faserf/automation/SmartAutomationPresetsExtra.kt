// SPDX-License-Identifier: MIT
package de.faserf.automation

/**
 * Extended generic opt-in presets covering Home/Away Ringer + HA Doorbell/Call monitoring,
 * unmistakable Doorbell Chime, Google Clock Morning Wakeup, Smart Night Mode, Battery Guard,
 * Car Bluetooth, Away Security & Network, and Morning Briefing.
 * Zero hardcoded private SSIDs, domains, or entity IDs; all `enabled = false` by default.
 */
object SmartAutomationPresetsExtra {
    const val PRESET_HOME_AWAY_RINGER_HA = "preset_home_away_ringer_ha"
    const val PRESET_DOORBELL_DISTINCT_CHIME = "preset_doorbell_distinct_chime"
    const val PRESET_MORNING_ALARM_WAKEUP = "preset_morning_alarm_wakeup"
    const val PRESET_SMART_NIGHT_MODE = "preset_smart_night_mode"
    const val PRESET_BATTERY_GUARD = "preset_battery_guard"
    const val PRESET_CAR_BLUETOOTH = "preset_car_bluetooth"
    const val PRESET_AWAY_SECURITY_NETWORK = "preset_away_security_network"
    const val PRESET_MORNING_BRIEFING = "preset_morning_briefing"

    fun all(homeWifiSsidPattern: String = ""): List<AutomationRule> = listOf(
        AutomationRule(
            id = PRESET_HOME_AWAY_RINGER_HA,
            name = "Home/Away Ringer & HA Monitoring",
            description = "On Home Wi-Fi (or HA person home): switch phone to Silent and enable HA doorbell & call monitoring. Away: switch to Vibrate and turn home-only HA monitoring off.",
            domain = AutomationDomain.HOME_ASSISTANT,
            enabled = false,
            isPreset = true,
            triggers = listOf(
                TriggerSpec.WifiSsidState(homeWifiSsidPattern.ifBlank { "HOME_WIFI" }, inverted = false),
            ),
            actions = listOf(
                ActionSpec.DeviceControlAction(DeviceControlKind.RING_MODE, "silent"),
                ActionSpec.HaServiceCall("input_boolean", "turn_on", targetDevice = ""),
                ActionSpec.HaEventFire("smarthome_launcher_presence_changed", mapOf("state" to "home")),
                ActionSpec.LocalOrTvNotice("Home mode: Silent + HA doorbell & call monitoring active"),
            ),
            exitActions = listOf(
                ActionSpec.DeviceControlAction(DeviceControlKind.RING_MODE, "vibrate"),
                ActionSpec.HaServiceCall("input_boolean", "turn_off", targetDevice = ""),
                ActionSpec.HaEventFire("smarthome_launcher_presence_changed", mapOf("state" to "away")),
                ActionSpec.LocalOrTvNotice("Away mode: Vibrate"),
            ),
            tags = listOf("home", "away", "ringer", "doorbell", "household"),
        ),
        AutomationRule(
            id = PRESET_DOORBELL_DISTINCT_CHIME,
            name = "Distinct Doorbell Chime",
            description = "Plays an unmistakable harmonic Ding-Dong chime (bypassing Silent mode) on HA doorbell press or doorbell notification so it never sounds like a call or alarm.",
            domain = AutomationDomain.HOME_ASSISTANT,
            enabled = false,
            isPreset = true,
            triggers = listOf(
                TriggerSpec.NotificationMatch(titleOrTextContains = "doorbell"),
            ),
            conditions = listOf(ConditionSpec.AtHomeWifi(expectedAtHome = true)),
            actions = listOf(
                ActionSpec.PlayCustomSound(
                    soundPreset = "doorbell_chime",
                    bypassSilent = true,
                    volumePercent = 85,
                    repeatCount = 2,
                ),
                ActionSpec.LocalOrTvNotice("Doorbell ringing", targetTv = true),
            ),
            tags = listOf("doorbell", "chime", "sound", "household"),
        ),
        AutomationRule(
            id = PRESET_MORNING_ALARM_WAKEUP,
            name = "Google Clock Morning Wakeup",
            description = "When Google Clock rings (configurable to Dismissed): disable Airplane Mode immediately, wait up to 20s for Wi-Fi/HA, open shutters slightly, turn on soft morning lights, and fire an HA wakeup event.",
            domain = AutomationDomain.HOME_ASSISTANT,
            enabled = false,
            isPreset = true,
            triggers = listOf(
                TriggerSpec.AlarmClockEvent(
                    event = AlarmEventKind.RINGING,
                    packagePattern = "com.google.android.deskclock*",
                ),
            ),
            actions = listOf(
                ActionSpec.DeviceControlAction(DeviceControlKind.AIRPLANE_MODE, "off"),
                ActionSpec.AudioVolumeDnd(AudioControlKind.DISABLE_DND),
                ActionSpec.DeviceControlAction(DeviceControlKind.BATTERY_SAVER, "off"),
                ActionSpec.WaitForNetwork(timeoutSeconds = 20, requireWifi = false),
                ActionSpec.HaServiceCall("cover", "set_cover_position", targetDevice = "", data = mapOf("position" to "30")),
                ActionSpec.HaServiceCall("light", "turn_on", targetDevice = "", data = mapOf("brightness_pct" to "35")),
                ActionSpec.HaEventFire("smarthome_launcher_alarm_wakeup", mapOf("source" to "google_clock")),
            ),
            tags = listOf("alarm", "morning", "airplane", "shutters", "lights", "household"),
        ),
        AutomationRule(
            id = PRESET_SMART_NIGHT_MODE,
            name = "Smart Night Mode",
            description = "Late-night charging at home enables DND, OLED blackout, and triggers your optional HA Good Night scene.",
            domain = AutomationDomain.HOME_ASSISTANT,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.BatteryChargingState(charging = true)),
            conditions = listOf(
                ConditionSpec.TimeWindow(startHour = 22, endHour = 6),
                ConditionSpec.AtHomeWifi(expectedAtHome = true),
            ),
            actions = listOf(
                ActionSpec.AudioVolumeDnd(AudioControlKind.ENABLE_DND),
                ActionSpec.LauncherSurfaceOrAmbilight("oled_blackout", "on"),
                ActionSpec.HaServiceCall("scene", "turn_on", targetDevice = ""),
            ),
            exitActions = listOf(
                ActionSpec.AudioVolumeDnd(AudioControlKind.DISABLE_DND),
                ActionSpec.LauncherSurfaceOrAmbilight("oled_blackout", "off"),
            ),
            tags = listOf("night", "sleep", "dnd", "household"),
        ),
        AutomationRule(
            id = PRESET_BATTERY_GUARD,
            name = "Full Battery Charge Guard (85%)",
            description = "Plays a gentle chime and notifies when charging reaches 85% to protect long-term battery health.",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.BatteryChargingState(charging = true, abovePercent = 85)),
            actions = listOf(
                ActionSpec.PlayCustomSound(
                    soundPreset = "soft_chime",
                    bypassSilent = false,
                    volumePercent = 50,
                    repeatCount = 1,
                ),
                ActionSpec.LocalOrTvNotice("Battery reached 85% — unplug to preserve battery health"),
            ),
            tags = listOf("battery", "personal"),
        ),
        AutomationRule(
            id = PRESET_CAR_BLUETOOTH,
            name = "Car / Bluetooth Audio Connect",
            description = "On Bluetooth audio connect: raises media volume to 75%, opens navigation, and switches Private DNS to Auto.",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.BluetoothDeviceConnected("")),
            actions = listOf(
                ActionSpec.AudioVolumeDnd(AudioControlKind.SET_MEDIA_VOLUME, volumePercent = 75),
                ActionSpec.AppLaunchOrStop("com.google.android.apps.maps"),
                ActionSpec.SetPrivateDns("opportunistic"),
            ),
            tags = listOf("car", "bluetooth", "personal"),
        ),
        AutomationRule(
            id = PRESET_AWAY_SECURITY_NETWORK,
            name = "Smart Away Security & Network",
            description = "Leaving Home Wi-Fi enforces strict Private DNS (DoT), enables Tailscale On-Demand, and fires an HA away-check event.",
            domain = AutomationDomain.HOME_ASSISTANT,
            enabled = false,
            isPreset = true,
            triggers = listOf(
                TriggerSpec.WifiSsidState(homeWifiSsidPattern.ifBlank { "HOME_WIFI" }, inverted = true),
            ),
            actions = listOf(
                ActionSpec.SetPrivateDns(mode = "hostname", hostname = "dns.quad9.net"),
                ActionSpec.TailscaleToggle(connect = true),
                ActionSpec.HaEventFire("smarthome_launcher_away_check", mapOf("reason" to "left_home_wifi")),
            ),
            tags = listOf("away", "security", "dns", "tailscale", "household"),
        ),
        AutomationRule(
            id = PRESET_MORNING_BRIEFING,
            name = "Smart Morning Briefing",
            description = "After dismissing your morning alarm and reconnecting to Wi-Fi, speaks a concise greeting and triggers your optional Hermes briefing.",
            domain = AutomationDomain.HERMES,
            enabled = false,
            isPreset = true,
            triggers = listOf(
                TriggerSpec.AlarmClockEvent(
                    event = AlarmEventKind.DISMISSED,
                    packagePattern = "com.google.android.deskclock*",
                ),
            ),
            actions = listOf(
                ActionSpec.WaitForNetwork(timeoutSeconds = 15, requireWifi = false),
                ActionSpec.TextToSpeechSpeak("Good morning! Wi-Fi and Home Assistant are ready.", "en-US"),
                ActionSpec.HermesAgentPrompt("Morning briefing: weather, calendar, and Home Assistant status"),
            ),
            tags = listOf("morning", "briefing", "tts", "hermes"),
        ),
    )
}
