// SPDX-License-Identifier: MIT
package de.faserf.automation

/**
 * Additional generic opt-in presets covering Home/Away Tailscale & Private DNS,
 * On-Demand VPN for PWAs/tailnet domains, Auto-Rotate allowlist, Dual-SIM data failover,
 * Sun-Thu vs Fri-Sat bedtime schedules, and 15% Deep Battery Saver.
 * Zero hardcoded private SSIDs, domains, SIM IDs, or HA entity IDs; all `enabled = false`.
 */
object SmartAutomationPresetsPower {
    const val PRESET_HOME_AWAY_NETWORK_DNS = "preset_home_away_network_dns"
    const val PRESET_TAILSCALE_ONDEMAND_PWA = "preset_tailscale_ondemand_pwa"
    const val PRESET_AUTO_ROTATE_ALLOWLIST = "preset_auto_rotate_allowlist"
    const val PRESET_DUAL_SIM_DATA_FAILOVER = "preset_dual_sim_data_failover"
    const val PRESET_BEDTIME_WEEKDAYS = "preset_bedtime_weekdays"
    const val PRESET_BEDTIME_WEEKDAYS_SLEEP = "preset_bedtime_weekdays_sleep"
    const val PRESET_BEDTIME_WEEKEND = "preset_bedtime_weekend"
    const val PRESET_DEEP_BATTERY_SAVER = "preset_deep_battery_saver"

    private val WEEKDAYS = setOf("SUN", "MON", "TUE", "WED", "THU")
    private val WEEKEND = setOf("FRI", "SAT")
    val DEFAULT_AUTO_ROTATE_PACKAGES: List<String> = listOf(
        "com.google.android.apps.photos",
        "app.morphe.android.apps.photos",
    )

    fun all(homeWifiSsidPattern: String = ""): List<AutomationRule> = listOf(
        AutomationRule(
            id = PRESET_HOME_AWAY_NETWORK_DNS,
            name = "Home/Away Tailscale & Private DNS",
            description = "At Home: always turn Tailscale VPN OFF and Private DNS OFF. Away: turn strict Private DNS ON (hostname mode, not auto).",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.WifiSsidState(homeWifiSsidPattern.ifBlank { "HOME_WIFI" }, inverted = false)),
            actions = listOf(
                ActionSpec.TailscaleToggle(connect = false),
                ActionSpec.SetPrivateDns(mode = "off"),
            ),
            exitActions = listOf(
                ActionSpec.SetPrivateDns(mode = "hostname", hostname = ""),
            ),
            tags = listOf("wifi", "dns", "tailscale", "household"),
        ),
        AutomationRule(
            id = PRESET_TAILSCALE_ONDEMAND_PWA,
            name = "On-Demand Tailscale VPN (PWAs & Domains)",
            description = "When Away and opening configured PWAs or matching private URL domains in browser: auto-connect Tailscale with 120s idle disconnect.",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            cooldownSeconds = 120,
            triggers = listOf(TriggerSpec.UrlDomainMatch(domainPatterns = emptyList(), exitCooldownSeconds = 120)),
            conditions = listOf(ConditionSpec.AtHomeWifi(expectedAtHome = false)),
            actions = listOf(ActionSpec.TailscaleToggle(connect = true)),
            exitActions = listOf(ActionSpec.TailscaleToggle(connect = false)),
            tags = listOf("vpn", "tailscale", "pwa", "personal"),
        ),
        AutomationRule(
            id = PRESET_AUTO_ROTATE_ALLOWLIST,
            name = "Smart Auto-Rotate (Photos Only)",
            description = "Keeps Auto-Rotate OFF system-wide and enables it automatically only while selected apps (default: official & Morphe Google Photos) are open.",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.ForegroundApp(DEFAULT_AUTO_ROTATE_PACKAGES)),
            actions = listOf(ActionSpec.DeviceControlAction(DeviceControlKind.AUTO_ROTATE, "on")),
            exitActions = listOf(ActionSpec.DeviceControlAction(DeviceControlKind.AUTO_ROTATE, "off")),
            tags = listOf("display", "rotate", "personal"),
        ),
        AutomationRule(
            id = PRESET_DUAL_SIM_DATA_FAILOVER,
            name = "Dual-SIM Data Cap Failover (HA)",
            description = "Monitors an HA remaining-data sensor: when exhausted, enables SIM 2 as primary data SIM. Restores SIM 1 when data recovers.",
            domain = AutomationDomain.HOME_ASSISTANT,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.HaNumericThreshold(entityId = "", operator = CompareOperator.LESS_THAN, threshold = 1.0)),
            actions = listOf(ActionSpec.SimDataSwitch(SimSwitchKind.ENABLE_AND_SET_DATA)),
            exitActions = listOf(ActionSpec.SimDataSwitch(SimSwitchKind.RESTORE_AND_DISABLE)),
            tags = listOf("sim", "data", "ha", "household"),
        ),
        AutomationRule(
            id = PRESET_BEDTIME_WEEKDAYS,
            name = "Sun–Thu Bedtime Fallback (23:59)",
            description = "Sun–Thu at 23:59: enables Battery Saver and, if at Home, enables Airplane Mode while keeping Wi-Fi ON.",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.TimeScheduleCron("23:59|SUN,MON,TUE,WED,THU")),
            conditions = listOf(ConditionSpec.DaysOfWeek(WEEKDAYS)),
            actions = listOf(
                ActionSpec.DeviceControlAction(DeviceControlKind.BATTERY_SAVER, "on"),
                ActionSpec.IfBranch(
                    "%AT_HOME",
                    CompareOperator.EQUALS,
                    "true",
                    thenActions = listOf(ActionSpec.DeviceControlAction(DeviceControlKind.AIRPLANE_MODE, "on_keep_wifi")),
                ),
            ),
            tags = listOf("sleep", "battery", "airplane", "household"),
        ),
        AutomationRule(
            id = PRESET_BEDTIME_WEEKDAYS_SLEEP,
            name = "Sun–Thu Android Sleep Mode",
            description = "Sun–Thu when Android Bedtime/Sleep mode starts: enables Battery Saver and, if at Home, Airplane Mode with Wi-Fi kept ON.",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.BedtimeModeState(active = true)),
            conditions = listOf(ConditionSpec.DaysOfWeek(WEEKDAYS)),
            actions = listOf(
                ActionSpec.DeviceControlAction(DeviceControlKind.BATTERY_SAVER, "on"),
                ActionSpec.IfBranch(
                    "%AT_HOME",
                    CompareOperator.EQUALS,
                    "true",
                    thenActions = listOf(ActionSpec.DeviceControlAction(DeviceControlKind.AIRPLANE_MODE, "on_keep_wifi")),
                ),
            ),
            tags = listOf("sleep", "battery", "airplane", "household"),
        ),
        AutomationRule(
            id = PRESET_BEDTIME_WEEKEND,
            name = "Fri–Sat Weekend Bedtime (23:59)",
            description = "Fri–Sat at 23:59: enables Battery Saver and DND without Airplane Mode. Morning alarm disables both.",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.TimeScheduleCron("23:59|FRI,SAT")),
            conditions = listOf(ConditionSpec.DaysOfWeek(WEEKEND)),
            actions = listOf(
                ActionSpec.DeviceControlAction(DeviceControlKind.BATTERY_SAVER, "on"),
                ActionSpec.AudioVolumeDnd(AudioControlKind.ENABLE_DND),
            ),
            tags = listOf("sleep", "weekend", "dnd", "personal"),
        ),
        AutomationRule(
            id = PRESET_DEEP_BATTERY_SAVER,
            name = "Deep Battery Saver (<= 15%)",
            description = "Automatic at 15% battery (restores on charger): Battery Saver ON, suppress AOD, 60 Hz, dim 20%, 15s timeout, auto-sync OFF, Bluetooth OFF, zero-wake mode.",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            confirmBeforeRun = false,
            triggers = listOf(TriggerSpec.BatteryChargingState(charging = false, belowPercent = 16)),
            actions = listOf(
                ActionSpec.DeviceControlAction(DeviceControlKind.BATTERY_SAVER, "on"),
                ActionSpec.DeviceControlAction(DeviceControlKind.SUPPRESS_AOD, "on"),
                ActionSpec.DeviceControlAction(DeviceControlKind.REFRESH_RATE, "60"),
                ActionSpec.DeviceControlAction(DeviceControlKind.BRIGHTNESS, "50"),
                ActionSpec.DeviceControlAction(DeviceControlKind.SCREEN_TIMEOUT, "15"),
                ActionSpec.DeviceControlAction(DeviceControlKind.AUTO_SYNC, "off"),
                ActionSpec.DeviceControlAction(DeviceControlKind.BLUETOOTH_TOGGLE, "off_if_idle"),
                ActionSpec.LauncherSurfaceOrAmbilight("webhook_saver", "zero_wake"),
            ),
            exitActions = listOf(
                ActionSpec.DeviceControlAction(DeviceControlKind.BATTERY_SAVER, "off"),
                ActionSpec.DeviceControlAction(DeviceControlKind.SUPPRESS_AOD, "off"),
                ActionSpec.DeviceControlAction(DeviceControlKind.REFRESH_RATE, "120"),
                ActionSpec.DeviceControlAction(DeviceControlKind.SCREEN_TIMEOUT, "60"),
                ActionSpec.DeviceControlAction(DeviceControlKind.AUTO_SYNC, "on"),
            ),
            tags = listOf("battery", "power", "personal"),
        ),
    )
}
