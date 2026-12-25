// SPDX-License-Identifier: MIT
package de.faserf.automation

/**
 * Built-in 7 Smart Opt-In Presets (ALL `enabled = false` by default).
 * Zero hardcoded private IPs, SSIDs, or personal domains — users supply their own
 * Home Wi-Fi SSID pattern and optional webhook/HA targets when opting in.
 */
object SmartAutomationPresets {
    const val PRESET_TAILSCALE_ONDEMAND = "preset_tailscale_ondemand"
    const val PRESET_MEDIA_AD_SILENCE = "preset_media_ad_silence"
    const val PRESET_CINEMA_AMBILIGHT = "preset_cinema_ambilight_sync"
    const val PRESET_HOME_ARRIVAL = "preset_home_arrival_handshake"
    const val PRESET_BEDTIME_OLED = "preset_bedtime_oled_guard"
    const val PRESET_WORKER_WOL_BATTERY = "preset_worker_wol_battery_saver"
    const val PRESET_CALL_DOORBELL_PAUSE = "preset_call_doorbell_tv_pause"
    const val PRESET_PRIVATEDNS_WIFI_SWITCH = "preset_privatedns_wifi_switch"
    const val PRESET_SHIELD_DOT_AWAY = "preset_shielddns_dot_away"
    const val PRESET_TAILSCALE_UNTRUSTED_WIFI = "preset_tailscale_untrusted_wifi"
    const val PRESET_DBF_COMMUTE_DELAY = "preset_dbf_commute_delay"

    const val TAILSCALE_PKG = "com.tailscale.ipn"
    const val TAILSCALE_RECEIVER = "com.tailscale.ipn.IPNReceiver"
    const val TAILSCALE_QUICK_TILE = "com.tailscale.ipn/com.tailscale.ipn.QuickToggleService"
    const val ACTION_TS_CONNECT = "com.tailscale.ipn.CONNECT_VPN"
    const val ACTION_TS_DISCONNECT = "com.tailscale.ipn.DISCONNECT_VPN"

    /** 34 common self-hosted/OSS companion packages + FaserF Virtual Apps. */
    val defaultTailscalePackages: List<String> = listOf(
        "de.fabiseitz.launcher",
        "de.fabiseitz.hermeslink",
        "io.homeassistant.companion.android",
        "com.x8bit.bitwarden",
        "org.jellyfin.mobile",
        "me.rostik.findroid",
        "com.kevinforeman.nzb360",
        "app.lunasea.lunasea",
        "com.overseerr",
        "de.astubenbord.paperless_mobile",
        "technology.janzen.paperless_share",
        "com.nextcloud.client",
        "pl.solidexplorer2",
        "com.cxinventor.file.explorer",
        "com.ghisler.android.TotalCommander",
        "com.mixplorer",
        "com.termux",
        "com.server.auditor.ssh.client",
        "com.sonelli.juicessh",
        "me.ash.reader",
        "com.nononsenseapps.feeder",
        "allen.town.focus.reader",
        "com.traderepublic.app",
        "com.adguard.android",
        "com.foxdebug.acode",
        "io.spck",
        "com.android.chrome",
        "org.mozilla.firefox",
        "com.brave.browser",
        "com.microsoft.emmx",
        "com.sec.android.app.sbrowser",
        "com.kiwibrowser.browser",
        "com.vivaldi.browser",
        "app.alextran.immich",
        "com.bitwarden.authenticator",
    )

    val defaultAdKeywords: List<String> = listOf(
        "Advertisement", "Werbung", "Sponsored", "Commercial", "Ad break", "Reklame",
    )

    fun all(homeWifiSsidPattern: String = ""): List<AutomationRule> = listOf(
        AutomationRule(
            id = PRESET_TAILSCALE_ONDEMAND,
            name = "Tailscale Smart On-Demand VPN",
            description = "Auto-OFF on Home Wi-Fi and idle away. Connects instantly for selected companion apps with 120s exit cooldown.",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            cooldownSeconds = 120,
            triggers = buildList {
                add(TriggerSpec.ForegroundApp(defaultTailscalePackages, exitCooldownSeconds = 120))
                if (homeWifiSsidPattern.isNotBlank()) {
                    add(TriggerSpec.WifiSsidState(homeWifiSsidPattern, inverted = true))
                }
            },
            conditions = listOf(ConditionSpec.AtHomeWifi(expectedAtHome = false)),
            actions = listOf(
                ActionSpec.ExplicitBroadcastIntent(
                    action = ACTION_TS_CONNECT,
                    targetPackage = TAILSCALE_PKG,
                    targetClass = TAILSCALE_RECEIVER,
                    target = IntentTargetKind.BROADCAST_RECEIVER,
                    quickTileFallback = "cmd statusbar click-tile $TAILSCALE_QUICK_TILE",
                ),
                ActionSpec.LocalOrTvNotice("Tailscale On-Demand enabled"),
            ),
            exitActions = listOf(
                ActionSpec.ExplicitBroadcastIntent(
                    action = ACTION_TS_DISCONNECT,
                    targetPackage = TAILSCALE_PKG,
                    targetClass = TAILSCALE_RECEIVER,
                    target = IntentTargetKind.BROADCAST_RECEIVER,
                    quickTileFallback = "cmd statusbar click-tile $TAILSCALE_QUICK_TILE",
                ),
                ActionSpec.LocalOrTvNotice("Tailscale disconnected (idle cooldown)"),
            ),
            tags = listOf("vpn", "battery", "tailscale"),
        ),
        AutomationRule(
            id = PRESET_MEDIA_AD_SILENCE,
            name = "Universal Media Ad-Silence",
            description = "Auto-mutes media stream when ad keywords appear in now-playing metadata and restores volume afterward.",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.MediaAdKeyword(defaultAdKeywords)),
            actions = listOf(ActionSpec.AudioVolumeDnd(AudioControlKind.MUTE_MEDIA)),
            exitActions = listOf(ActionSpec.AudioVolumeDnd(AudioControlKind.RESTORE_MEDIA)),
            tags = listOf("media", "audio"),
        ),
        AutomationRule(
            id = PRESET_CINEMA_AMBILIGHT,
            name = "Living Room Cinema & Ambilight Sync",
            description = "When streaming apps play after sunset: enable Ambilight, trigger HA cinema mode, and pause non-urgent TV popups.",
            domain = AutomationDomain.LAUNCHER,
            enabled = false,
            isPreset = true,
            triggers = listOf(
                TriggerSpec.ForegroundApp(
                    listOf("org.jellyfin.androidtv", "com.teamsmart.videomanager.tv", "de.faserf.mediahub", "com.netflix.ninja"),
                ),
            ),
            conditions = listOf(ConditionSpec.TimeWindow(startHour = 19, endHour = 2)),
            actions = listOf(
                ActionSpec.LauncherSurfaceOrAmbilight("ambilight", "on"),
                ActionSpec.HaServiceCall("scene", "turn_on", targetDevice = "cinema_mode"),
                ActionSpec.LauncherSurfaceOrAmbilight("tv_popups", "pause"),
            ),
            exitActions = listOf(
                ActionSpec.LauncherSurfaceOrAmbilight("ambilight", "bias"),
                ActionSpec.LauncherSurfaceOrAmbilight("tv_popups", "resume"),
            ),
            tags = listOf("cinema", "tv", "ambilight"),
        ),
        AutomationRule(
            id = PRESET_HOME_ARRIVAL,
            name = "Home Wi-Fi Arrival & LAN Fast-Path",
            description = "On Home Wi-Fi connect: flush offline Hermes outbox, upgrade TV Companion to LAN WS, and sync optional HA presence.",
            domain = AutomationDomain.HERMES,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.WifiSsidState(homeWifiSsidPattern.ifBlank { "HOME_WIFI" }, inverted = false)),
            actions = listOf(
                ActionSpec.FlushOfflineOutbox,
                ActionSpec.LauncherSurfaceOrAmbilight("companion_ws", "prefer_lan"),
                ActionSpec.HaServiceCall("homeassistant", "update_entity", targetDevice = "presence"),
            ),
            tags = listOf("wifi", "outbox", "lan"),
        ),
        AutomationRule(
            id = PRESET_BEDTIME_OLED,
            name = "Bedtime & OLED Sleep Guard",
            description = "Late-night charging or TV idle enables Phone DND, TV #000000 OLED blackout, paired Windows night mute, and HA Good Night.",
            domain = AutomationDomain.LAUNCHER,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.BatteryChargingState(charging = true)),
            conditions = listOf(ConditionSpec.TimeWindow(startHour = 23, endHour = 6)),
            actions = listOf(
                ActionSpec.AudioVolumeDnd(AudioControlKind.ENABLE_DND),
                ActionSpec.LauncherSurfaceOrAmbilight("oled_blackout", "on"),
                ActionSpec.HaServiceCall("scene", "turn_on", targetDevice = "good_night"),
            ),
            exitActions = listOf(
                ActionSpec.AudioVolumeDnd(AudioControlKind.DISABLE_DND),
                ActionSpec.LauncherSurfaceOrAmbilight("oled_blackout", "off"),
            ),
            tags = listOf("sleep", "oled", "dnd"),
        ),
        AutomationRule(
            id = PRESET_WORKER_WOL_BATTERY,
            name = "Smart Compute Worker Auto-WoL & Battery Saver",
            description = "Auto-wakes Dell worker on Code Agents/GameSeerr. Gaming PC actions stay strictly Telegram-gated. Below 15% enables zero-wake mode.",
            domain = AutomationDomain.HERMES,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.BatteryChargingState(belowPercent = 15)),
            actions = listOf(
                ActionSpec.HaServiceCall("openwrt", "wake_on_lan", targetDevice = "dell_worker"),
                ActionSpec.HaServiceCall("button", "press", targetDevice = "gaming_pc"),
                ActionSpec.LauncherSurfaceOrAmbilight("webhook_saver", "zero_wake"),
            ),
            tags = listOf("wol", "battery", "workers"),
        ),
        AutomationRule(
            id = PRESET_CALL_DOORBELL_PAUSE,
            name = "Incoming Call / Doorbell TV Pause",
            description = "Pauses TV playback and shows an overlay notice on incoming calls (fullFleet) or HA doorbell/smoke alerts.",
            domain = AutomationDomain.HOME_ASSISTANT,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.TelephonyCallSmsTrigger(incomingCall = true)),
            actions = listOf(
                ActionSpec.MediaTransportAction(MediaActionKind.PAUSE),
                ActionSpec.LocalOrTvNotice("Paused for incoming call / doorbell alert", targetTv = true),
            ),
            tags = listOf("tv", "call", "doorbell"),
        ),
        AutomationRule(
            id = PRESET_PRIVATEDNS_WIFI_SWITCH,
            name = "Auto-Switch Private DNS on Home Wi-Fi",
            description = "Switches Android Private DNS to Auto on Home Wi-Fi and restores strict DoT when leaving.",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.WifiSsidState(homeWifiSsidPattern.ifBlank { "HOME_WIFI" }, inverted = false)),
            actions = listOf(ActionSpec.SetPrivateDns(mode = "opportunistic")),
            exitActions = listOf(ActionSpec.SetPrivateDns(mode = "hostname", hostname = "dns.quad9.net")),
            tags = listOf("dns", "wifi", "privacy"),
        ),
        AutomationRule(
            id = PRESET_SHIELD_DOT_AWAY,
            name = "ShieldDNS DoT on Tailscale Disconnect",
            description = "Activates your configured DNS-over-TLS hostname automatically when Tailscale disconnects.",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.TailscaleVpnState(connected = false)),
            actions = listOf(ActionSpec.SetPrivateDns(mode = "hostname", hostname = "dns.adguard-dns.com")),
            tags = listOf("dns", "shielddns", "tailscale"),
        ),
        AutomationRule(
            id = PRESET_TAILSCALE_UNTRUSTED_WIFI,
            name = "Tailscale Auto-Connect on Untrusted Wi-Fi",
            description = "Connects Tailscale VPN automatically when joining any Wi-Fi other than your configured Home SSID.",
            domain = AutomationDomain.DEVICE,
            enabled = false,
            isPreset = true,
            triggers = listOf(
                TriggerSpec.NetworkTransport("wifi", connected = true),
                TriggerSpec.WifiSsidState(homeWifiSsidPattern.ifBlank { "HOME_WIFI" }, inverted = true),
            ),
            actions = listOf(ActionSpec.TailscaleToggle(connect = true)),
            exitActions = listOf(ActionSpec.TailscaleToggle(connect = false)),
            tags = listOf("tailscale", "vpn", "security"),
        ),
        AutomationRule(
            id = PRESET_DBF_COMMUTE_DELAY,
            name = "DBF Commute Delay Alert",
            description = "Shows an instant launcher notice when your watched station reports a delay of 5 minutes or more.",
            domain = AutomationDomain.LAUNCHER,
            enabled = false,
            isPreset = true,
            triggers = listOf(TriggerSpec.DbfDepartureAlert(minDelayMinutes = 5)),
            actions = listOf(ActionSpec.LocalOrTvNotice("Train delay detected on favorite DBF station")),
            tags = listOf("dbf", "commute", "transit"),
        ),
    ) + SmartAutomationPresetsExtra.all(homeWifiSsidPattern) + SmartAutomationPresetsPower.all(homeWifiSsidPattern) + SmartAutomationPresetsMedia.all()

    /** Returns the built-in Media, Music, Ambilight, SponsorBlock, Sleep Timer & Cast presets. */
    fun mediaPresets(): List<AutomationRule> = SmartAutomationPresetsMedia.all()
}
