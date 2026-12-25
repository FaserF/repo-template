// SPDX-License-Identifier: MIT
package de.faserf.automation

/** Supported display locales for human-readable automation summaries. */
enum class AutomationLocale {
    EN,
    DE;

    companion object {
        fun fromLanguageTag(tag: String): AutomationLocale =
            if (tag.trim().lowercase().startsWith("de")) DE else EN
    }
}

/**
 * Formats every [TriggerSpec], [ConditionSpec], and [ActionSpec] into concise EN/DE labels
 * so UI screens never leak raw Kotlin `.toString()` dumps.
 */
object AutomationHumanFormatter {
    fun formatTrigger(trigger: TriggerSpec, locale: AutomationLocale = AutomationLocale.EN): String {
        val de = locale == AutomationLocale.DE
        return when (trigger) {
            is TriggerSpec.WifiSsidState -> {
                val target = trigger.ssidPattern.ifBlank { if (de) "beliebiges WLAN" else "any Wi-Fi" }
                if (trigger.inverted) {
                    if (de) "WLAN getrennt: $target" else "Left Wi-Fi: $target"
                } else {
                    if (de) "WLAN verbunden: $target" else "Connected to Wi-Fi: $target"
                }
            }
            is TriggerSpec.NetworkTransport -> {
                val tr = trigger.transport.ifBlank { if (de) "Netzwerk" else "network" }
                if (trigger.connected) {
                    if (de) "$tr verbunden" else "$tr connected"
                } else {
                    if (de) "$tr getrennt" else "$tr disconnected"
                }
            }
            is TriggerSpec.ForegroundApp -> {
                val label = when {
                    trigger.packages.isEmpty() -> if (de) "beliebige App" else "any app"
                    trigger.packages.size == 1 -> shortPkg(trigger.packages.first())
                    else -> if (de) "${trigger.packages.size} Apps" else "${trigger.packages.size} apps"
                }
                if (de) "App aktiv: $label" else "App opened: $label"
            }
            is TriggerSpec.MediaAdKeyword ->
                if (de) "Werbe-Stichwort in Medien (${trigger.keywords.size})" else "Ad keyword in media (${trigger.keywords.size})"
            is TriggerSpec.NotificationMatch -> {
                val text = trigger.titleOrTextContains.ifBlank { if (de) "beliebig" else "any" }
                if (de) "Benachrichtigung: \"$text\"" else "Notification contains \"$text\""
            }
            is TriggerSpec.BatteryChargingState -> buildList {
                when (trigger.charging) {
                    true -> add(if (de) "lädt" else "charging")
                    false -> add(if (de) "im Akkubetrieb" else "on battery")
                    null -> Unit
                }
                trigger.belowPercent?.let { add("< $it%") }
                trigger.abovePercent?.let { add("≥ $it%") }
            }.joinToString(", ").let { detail ->
                if (de) "Akku ($detail)" else "Battery ($detail)"
            }
            is TriggerSpec.BluetoothDeviceConnected -> {
                val dev = trigger.deviceNameOrAddress.ifBlank { if (de) "Audio-Gerät" else "any device" }
                if (de) "Bluetooth verbunden: $dev" else "Bluetooth connected: $dev"
            }
            is TriggerSpec.ScreenLifecycle ->
                if (trigger.screenOn) {
                    if (de) "Bildschirm an" else "Screen turned on"
                } else {
                    if (de) "Bildschirm aus" else "Screen turned off"
                }
            TriggerSpec.BootCompleted -> if (de) "Gerät gestartet" else "Device started"
            is TriggerSpec.BootOrWakeIdle -> {
                val modes = listOfNotNull(
                    (if (de) "Start" else "boot").takeIf { trigger.onBoot },
                    (if (de) "Aufwachen" else "wake").takeIf { trigger.onScreenWake },
                ).joinToString(" / ").ifBlank { if (de) "Start" else "boot" }
                if (de) {
                    "Nach $modes ${trigger.idleSeconds} Sek. ohne Interaktion"
                } else {
                    "Idle ${trigger.idleSeconds}s after $modes"
                }
            }
            is TriggerSpec.TimeScheduleCron ->
                if (de) "Zeitplan: ${trigger.expression}" else "Schedule: ${trigger.expression}"
            is TriggerSpec.ShortcutOrNfcTrigger ->
                if (de) "NFC / Shortcut: ${trigger.triggerId}" else "NFC / shortcut: ${trigger.triggerId}"
            is TriggerSpec.HaEntityStateTrigger ->
                if (de) "HA ${trigger.entityId} = ${trigger.equalsState}" else "HA ${trigger.entityId} is ${trigger.equalsState}"
            is TriggerSpec.TelephonyCallSmsTrigger -> when {
                trigger.incomingCall && trigger.smsContains.isNotBlank() ->
                    if (de) "Anruf oder SMS (\"${trigger.smsContains}\")" else "Call or SMS (\"${trigger.smsContains}\")"
                trigger.incomingCall -> if (de) "Eingehender Anruf" else "Incoming call"
                else -> if (de) "SMS enthält \"${trigger.smsContains}\"" else "SMS contains \"${trigger.smsContains}\""
            }
            is TriggerSpec.TailscaleVpnState ->
                if (trigger.connected) {
                    if (de) "Tailscale verbunden" else "Tailscale connected"
                } else {
                    if (de) "Tailscale getrennt" else "Tailscale disconnected"
                }
            is TriggerSpec.DbfDepartureAlert -> {
                val station = trigger.stationName.ifBlank { if (de) "Bahnhof" else "station" }
                if (de) "Abfahrt $station (+${trigger.minDelayMinutes} Min.)" else "Delay at $station (≥ ${trigger.minDelayMinutes}m)"
            }
            is TriggerSpec.GeofenceRegion ->
                if (trigger.onEnter) {
                    if (de) "Bereich betreten: ${trigger.id}" else "Entered zone: ${trigger.id}"
                } else {
                    if (de) "Bereich verlassen: ${trigger.id}" else "Exited zone: ${trigger.id}"
                }
            is TriggerSpec.SensorGesture ->
                if (de) "Sensorgeste: ${prettyEnum(trigger.kind.name)}" else "Sensor gesture: ${prettyEnum(trigger.kind.name)}"
            is TriggerSpec.ActivityTransition ->
                if (de) "Aktivität: ${trigger.activity}" else "Activity: ${trigger.activity}"
            is TriggerSpec.CalendarEventActive ->
                if (de) "Kalendertermin: \"${trigger.titlePattern}\"" else "Calendar event: \"${trigger.titlePattern}\""
            is TriggerSpec.HardwareState -> {
                val label = prettyEnum(trigger.kind.name)
                if (trigger.active) {
                    if (de) "Hardware aktiv: $label" else "Hardware active: $label"
                } else {
                    if (de) "Hardware inaktiv: $label" else "Hardware inactive: $label"
                }
            }
            is TriggerSpec.ClipboardChanged ->
                if (trigger.containsPattern.isBlank()) {
                    if (de) "Zwischenablage geändert" else "Clipboard changed"
                } else {
                    if (de) "Zwischenablage enthält \"${trigger.containsPattern}\"" else "Clipboard contains \"${trigger.containsPattern}\""
                }
            is TriggerSpec.CustomBroadcastReceived ->
                if (de) "Broadcast: ${trigger.action.substringAfterLast('.')}" else "Broadcast: ${trigger.action.substringAfterLast('.')}"
            is TriggerSpec.AppLifecycle ->
                if (de) "App-Ereignis: ${trigger.event}" else "App event: ${trigger.event}"
            is TriggerSpec.QuickTileTapped ->
                if (de) "Schnellkachel ${trigger.tileSlot} getippt" else "Quick tile ${trigger.tileSlot} tapped"
            is TriggerSpec.VoiceCommandTrigger ->
                if (de) "Sprachbefehl: \"${trigger.phrase}\"" else "Voice command: \"${trigger.phrase}\""
            is TriggerSpec.AlarmClockEvent -> {
                val label = when (trigger.event) {
                    AlarmEventKind.RINGING -> if (de) "klingelt" else "rings"
                    AlarmEventKind.DISMISSED -> if (de) "beendet" else "dismissed"
                    AlarmEventKind.SNOOZED -> if (de) "geschlummert" else "snoozed"
                }
                if (trigger.labelContains.isNotBlank()) {
                    if (de) "Wecker \"${trigger.labelContains}\" $label" else "Alarm \"${trigger.labelContains}\" $label"
                } else {
                    if (de) "Wecker $label" else "Alarm $label"
                }
            }
            is TriggerSpec.UrlDomainMatch -> {
                val count = trigger.domainPatterns.size
                if (de) "URL-Domain ($count Muster)" else "URL domain ($count patterns)"
            }
            is TriggerSpec.BedtimeModeState ->
                if (trigger.active) {
                    if (de) "Schlafmodus gestartet" else "Bedtime mode started"
                } else {
                    if (de) "Schlafmodus beendet" else "Bedtime mode ended"
                }
            is TriggerSpec.HaNumericThreshold -> {
                val id = trigger.entityId.ifBlank { if (de) "HA-Sensor" else "HA sensor" }
                "$id ${symbolFor(trigger.operator)} ${trigger.threshold}"
            }
            is TriggerSpec.NotificationActionButton ->
                if (de) "Benachrichtigungs-Taste: ${trigger.actionId}" else "Notification button: ${trigger.actionId}"
            is TriggerSpec.MediaPlaybackLifecycle -> {
                val state = when (trigger.kind) {
                    MediaLifecycleKind.STARTED -> if (de) "gestartet" else "started"
                    MediaLifecycleKind.PAUSED -> if (de) "pausiert" else "paused"
                    MediaLifecycleKind.RESUMED -> if (de) "fortgesetzt" else "resumed"
                    MediaLifecycleKind.STOPPED -> if (de) "gestoppt" else "stopped"
                    MediaLifecycleKind.COMPLETED -> if (de) "beendet" else "completed"
                }
                val src = trigger.sourceFilter.ifBlank { if (de) "Medien" else "Media" }
                if (de) "$src-Wiedergabe $state" else "$src playback $state"
            }
            is TriggerSpec.SponsorBlockTriggered -> {
                val cat = trigger.category.ifBlank { if (de) "beliebig" else "any segment" }
                if (de) "SponsorBlock übersprungen ($cat)" else "SponsorBlock skipped ($cat)"
            }
            TriggerSpec.SleepTimerFinished ->
                if (de) "Schlaftimer abgelaufen" else "Sleep timer finished"
            is TriggerSpec.CastSessionChanged -> {
                val target = trigger.targetName.ifBlank { if (de) "Cast-Gerät" else "Cast device" }
                if (trigger.connected) {
                    if (de) "Cast verbunden: $target" else "Cast connected: $target"
                } else {
                    if (de) "Cast getrennt: $target" else "Cast disconnected: $target"
                }
            }
        }
    }

    fun formatCondition(condition: ConditionSpec, locale: AutomationLocale = AutomationLocale.EN): String {
        val de = locale == AutomationLocale.DE
        return when (condition) {
            is ConditionSpec.TimeWindow ->
                if (de) "Zeitfenster ${condition.startHour}:00–${condition.endHour}:00"
                else "Between ${condition.startHour}:00 and ${condition.endHour}:00"
            is ConditionSpec.AtHomeWifi ->
                if (condition.expectedAtHome) {
                    if (de) "Im Heim-WLAN" else "On home Wi-Fi"
                } else {
                    if (de) "Unterwegs (nicht im Heim-WLAN)" else "Away from home Wi-Fi"
                }
            is ConditionSpec.BatteryThreshold ->
                if (de) "Akku ${condition.minPercent}%–${condition.maxPercent}%"
                else "Battery ${condition.minPercent}%–${condition.maxPercent}%"
            is ConditionSpec.ExcludeSensitiveForeground ->
                if (de) "Nicht in ${condition.blockedPackages.size} geschützten Apps"
                else "Not in ${condition.blockedPackages.size} excluded apps"
            is ConditionSpec.ManualOverrideRespect ->
                if (condition.respectUserToggle) {
                    if (de) "Manuelle Änderung respektieren" else "Respect manual override"
                } else {
                    if (de) "Manuelle Änderung ignorieren" else "Ignore manual override"
                }
            is ConditionSpec.DaysOfWeek ->
                if (condition.days.isEmpty()) {
                    if (de) "Täglich" else "Every day"
                } else {
                    condition.days.joinToString(", ")
                }
        }
    }

    fun formatAction(action: ActionSpec, locale: AutomationLocale = AutomationLocale.EN): String {
        val de = locale == AutomationLocale.DE
        return when (action) {
            is ActionSpec.ExplicitBroadcastIntent ->
                if (de) "Intent senden: ${action.action.substringAfterLast('.')}" else "Send intent: ${action.action.substringAfterLast('.')}"
            is ActionSpec.AudioVolumeDnd -> when (action.control) {
                AudioControlKind.MUTE_MEDIA -> if (de) "Medien stummschalten" else "Mute media"
                AudioControlKind.RESTORE_MEDIA -> if (de) "Medienlautstärke wiederherstellen" else "Restore media volume"
                AudioControlKind.SET_MEDIA_VOLUME -> if (de) "Medienlautstärke ${action.volumePercent ?: 50}%" else "Set media volume to ${action.volumePercent ?: 50}%"
                AudioControlKind.ENABLE_DND -> if (de) "Nicht stören aktivieren" else "Enable Do Not Disturb"
                AudioControlKind.DISABLE_DND -> if (de) "Nicht stören deaktivieren" else "Disable Do Not Disturb"
            }
            is ActionSpec.MediaTransportAction ->
                if (de) "Mediensteuerung: ${prettyEnum(action.action.name)}" else "Media control: ${prettyEnum(action.action.name)}"
            is ActionSpec.TorchToggle ->
                if (action.enabled) {
                    if (de) "Taschenlampe an" else "Flashlight on"
                } else {
                    if (de) "Taschenlampe aus" else "Flashlight off"
                }
            is ActionSpec.LocalOrTvNotice ->
                if (action.targetTv) {
                    if (de) "TV-Hinweis: \"${action.message}\"" else "TV notice: \"${action.message}\""
                } else {
                    if (de) "Hinweis: \"${action.message}\"" else "Notice: \"${action.message}\""
                }
            is ActionSpec.LoopbackAdbCommand ->
                if (de) "ADB-Befehl ausführen" else "Run ADB command"
            is ActionSpec.LauncherSurfaceOrAmbilight -> {
                val target = prettyEnum(action.target)
                val suffix = if (action.value.isNotBlank()) ": ${action.value}" else ""
                "$target$suffix"
            }
            is ActionSpec.HaServiceCall -> {
                val target = if (action.targetDevice.isNotBlank()) " (${action.targetDevice})" else ""
                val gate = if (action.telegramApprovalRequired) {
                    if (de) " [Freigabe nötig]" else " [Approval required]"
                } else ""
                "HA ${action.domain}.${action.service}$target$gate"
            }
            is ActionSpec.HttpWebhookAction ->
                if (de) "HTTP ${action.method}-Webhook" else "HTTP ${action.method} webhook"
            is ActionSpec.HermesAgentPrompt ->
                if (de) "Hermes fragen: \"${action.prompt.take(36)}\"" else "Ask Hermes: \"${action.prompt.take(36)}\""
            ActionSpec.FlushOfflineOutbox ->
                if (de) "Offline-Warteschlange senden" else "Flush offline outbox"
            is ActionSpec.SetPrivateDns -> when (action.mode.lowercase()) {
                "off" -> if (de) "Privates DNS aus" else "Private DNS off"
                "opportunistic" -> if (de) "Privates DNS automatisch" else "Private DNS auto"
                else -> {
                    val host = action.hostname.ifBlank { if (de) "Hostname" else "hostname" }
                    if (de) "Privates DNS: $host" else "Private DNS: $host"
                }
            }
            is ActionSpec.TailscaleToggle ->
                if (action.connect) {
                    if (de) "Tailscale verbinden" else "Connect Tailscale"
                } else {
                    if (de) "Tailscale trennen" else "Disconnect Tailscale"
                }
            is ActionSpec.ShieldDnsPause ->
                if (de) "ShieldDNS ${action.durationMinutes} Min. pausieren" else "Pause ShieldDNS for ${action.durationMinutes}m"
            is ActionSpec.OpenWrtAction ->
                if (de) "OpenWrt: ${action.action}" else "OpenWrt: ${action.action}"
            is ActionSpec.PaperlessUpload ->
                if (de) "Paperless-Upload (${action.tag.ifBlank { "Standard" }})" else "Paperless upload (${action.tag.ifBlank { "default" }})"
            is ActionSpec.SetVariable ->
                if (de) "Variable %${action.name} = ${action.valueExpr}" else "Set %${action.name} = ${action.valueExpr}"
            is ActionSpec.ClearVariable ->
                if (de) "Variable %${action.name} löschen" else "Clear %${action.name}"
            is ActionSpec.IfBranch ->
                if (de) "Wenn ${action.leftExpr} ${symbolFor(action.operator)} ${action.rightExpr}"
                else "If ${action.leftExpr} ${symbolFor(action.operator)} ${action.rightExpr}"
            is ActionSpec.WaitDelay ->
                if (de) "Warten (${action.millis / 1000.0} s)" else "Wait ${action.millis / 1000.0}s"
            is ActionSpec.ForLoop ->
                if (de) "Schleife (${action.bodyActions.size} Schritte)" else "Loop (${action.bodyActions.size} steps)"
            is ActionSpec.StopTask ->
                if (de) "Routine beenden" else "Stop routine"
            is ActionSpec.PerformSubTask ->
                if (de) "Unterroutine ausführen: ${action.ruleId}" else "Run sub-routine: ${action.ruleId}"
            is ActionSpec.UiAutoInput ->
                if (de) "UI-Eingabe: ${prettyEnum(action.kind.name)}" else "UI input: ${prettyEnum(action.kind.name)}"
            is ActionSpec.SystemSettingWrite ->
                if (de) "Systemeinstellung: ${action.key}" else "Set setting: ${action.key}"
            is ActionSpec.DeviceControlAction -> {
                val value = if (action.value.isNotBlank()) " (${action.value})" else ""
                "${prettyEnum(action.kind.name)}$value"
            }
            is ActionSpec.TextToSpeechSpeak ->
                if (de) "Vorlesen: \"${action.textExpr.take(36)}\"" else "Speak: \"${action.textExpr.take(36)}\""
            is ActionSpec.ClipboardWrite ->
                if (de) "In Zwischenablage kopieren" else "Copy to clipboard"
            is ActionSpec.FileOperation ->
                if (de) "Datei: ${prettyEnum(action.kind.name)}" else "File: ${prettyEnum(action.kind.name)}"
            is ActionSpec.NotificationAction ->
                if (de) "Benachrichtigung: ${prettyEnum(action.kind.name)}" else "Notification: ${prettyEnum(action.kind.name)}"
            is ActionSpec.AppLaunchOrStop ->
                if (action.stop) {
                    if (de) "App beenden: ${shortPkg(action.packageName)}" else "Stop ${shortPkg(action.packageName)}"
                } else {
                    if (de) "App öffnen: ${shortPkg(action.packageName)}" else "Open ${shortPkg(action.packageName)}"
                }
            is ActionSpec.SendSmsAction ->
                if (de) "SMS senden an ${action.phoneNumber}" else "Send SMS to ${action.phoneNumber}"
            is ActionSpec.CallControlAction ->
                if (de) "Anruf: ${prettyEnum(action.kind.name)}" else "Call: ${prettyEnum(action.kind.name)}"
            is ActionSpec.ShellOrShizukuCommand ->
                if (de) "Shell-Befehl (${prettyEnum(action.privilege.name)})" else "Shell command (${prettyEnum(action.privilege.name)})"
            is ActionSpec.FloatingOverlayScene ->
                if (de) "Overlay anzeigen: ${action.title}" else "Show overlay: ${action.title}"
            is ActionSpec.WaitForNetwork ->
                if (de) "Auf Netzwerk warten (${action.timeoutSeconds} s)" else "Wait for network (${action.timeoutSeconds}s)"
            is ActionSpec.HaEventFire ->
                if (de) "HA-Event: ${action.eventType}" else "Fire HA event: ${action.eventType}"
            is ActionSpec.PlayCustomSound ->
                if (de) "Ton abspielen: ${prettyEnum(action.soundPreset)}" else "Play sound: ${prettyEnum(action.soundPreset)}"
            is ActionSpec.SimDataSwitch ->
                if (de) "SIM-Daten: ${prettyEnum(action.action.name)}" else "SIM data: ${prettyEnum(action.action.name)}"
            is ActionSpec.PlayMediaTarget -> {
                val dest = if (action.deviceTarget.isNotBlank()) " → ${action.deviceTarget}" else ""
                if (de) "${prettyEnum(action.mode)} abspielen: ${action.targetUri}$dest"
                else "Play ${action.mode}: ${action.targetUri}$dest"
            }
            is ActionSpec.SwitchAudioVideoMode ->
                if (de) "Audio/Video-Modus: ${prettyEnum(action.targetMode)}" else "Switch A/V mode: ${prettyEnum(action.targetMode)}"
            is ActionSpec.SetAudioEqProfile ->
                if (de) "EQ-Profil: ${prettyEnum(action.profileName)}" else "Audio EQ: ${prettyEnum(action.profileName)}"
            is ActionSpec.SwitchAmbilightPreset ->
                if (de) "Ambilight-Preset: ${prettyEnum(action.preset)}" else "Ambilight preset: ${prettyEnum(action.preset)}"
            is ActionSpec.TransferCastPlayback ->
                if (de) "Cast übergeben an ${action.targetDevice}" else "Transfer Cast to ${action.targetDevice}"
        }
    }

    fun formatRuleSummary(rule: AutomationRule, locale: AutomationLocale = AutomationLocale.EN): String {
        val triggerText = rule.triggers.joinToString(" + ") { formatTrigger(it, locale) }
        val actionText = rule.actions.take(2).joinToString(", ") { formatAction(it, locale) }
        val extra = if (rule.actions.size > 2) " (+${rule.actions.size - 2})" else ""
        return when {
            triggerText.isNotEmpty() && actionText.isNotEmpty() -> "$triggerText → $actionText$extra"
            triggerText.isNotEmpty() -> triggerText
            actionText.isNotEmpty() -> "$actionText$extra"
            else -> rule.description.ifBlank { rule.name }
        }
    }

    private fun symbolFor(op: CompareOperator): String = when (op) {
        CompareOperator.EQUALS -> "="
        CompareOperator.NOT_EQUALS -> "≠"
        CompareOperator.CONTAINS -> "⊃"
        CompareOperator.REGEX -> "~"
        CompareOperator.GREATER_THAN -> ">"
        CompareOperator.LESS_THAN -> "<"
        CompareOperator.IS_SET -> "is set"
    }

    private fun prettyEnum(raw: String): String = raw
        .replace('_', ' ')
        .replace('-', ' ')
        .lowercase()
        .replaceFirstChar { it.uppercase() }

    private fun shortPkg(pkg: String): String = pkg.substringAfterLast('.').ifBlank { pkg }
}
