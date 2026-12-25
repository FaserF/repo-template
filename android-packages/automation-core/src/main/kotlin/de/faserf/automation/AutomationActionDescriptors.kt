// SPDX-License-Identifier: MIT
package de.faserf.automation

import de.faserf.automation.AutomationStepDescriptors.field
import de.faserf.automation.AutomationStepDescriptors.l
import de.faserf.automation.AutomationStepDescriptors.step

/** Localized (EN / DE) step descriptors for every [ActionSpec] variant. */
internal object AutomationActionDescriptors {
    fun describe(action: ActionSpec, localeTag: String = "en"): AutomationStepDescriptor {
        val locale = AutomationLocale.fromLanguageTag(localeTag)
        val de = locale == AutomationLocale.DE
        val subtitle = AutomationHumanFormatter.formatAction(action, locale)
        return when (action) {
            is ActionSpec.ExplicitBroadcastIntent -> step(
                AutomationStepKind.ACTION, l(de, "Send Intent", "Intent senden"), subtitle,
                l(de, "System", "System"), "send",
                listOf(field("action", l(de, "Intent Action", "Intent-Aktion"), action.action), field("targetPackage", l(de, "Package", "Paket"), action.targetPackage)),
            )
            is ActionSpec.AudioVolumeDnd -> step(
                AutomationStepKind.ACTION, l(de, "Audio & DND", "Audio & Nicht stören"), subtitle,
                l(de, "Audio", "Audio"), "volume_up",
                listOf(
                    field("control", l(de, "Control", "Steuerung"), action.control.name, EditableFieldKind.SELECT, AudioControlKind.entries.map { it.name }),
                    field("volumePercent", l(de, "Volume %", "Lautstärke %"), action.volumePercent?.toString().orEmpty(), EditableFieldKind.NUMBER),
                ),
            )
            is ActionSpec.MediaTransportAction -> step(
                AutomationStepKind.ACTION, l(de, "Media Control", "Mediensteuerung"), subtitle,
                l(de, "Media", "Medien"), "play_arrow",
                listOf(field("action", l(de, "Command", "Befehl"), action.action.name, EditableFieldKind.SELECT, MediaActionKind.entries.map { it.name })),
            )
            is ActionSpec.TorchToggle -> step(
                AutomationStepKind.ACTION, l(de, "Flashlight", "Taschenlampe"), subtitle,
                l(de, "Device", "Gerät"), "flashlight",
                listOf(field("enabled", l(de, "Enabled", "Aktiviert"), action.enabled.toString(), EditableFieldKind.BOOLEAN)),
            )
            is ActionSpec.LocalOrTvNotice -> step(
                AutomationStepKind.ACTION, l(de, "Show Notice", "Hinweis anzeigen"), subtitle,
                l(de, "Notifications", "Benachrichtigungen"), "campaign",
                listOf(field("message", l(de, "Message", "Nachricht"), action.message), field("targetTv", l(de, "Target TV", "Auf TV anzeigen"), action.targetTv.toString(), EditableFieldKind.BOOLEAN)),
            )
            is ActionSpec.LoopbackAdbCommand -> step(
                AutomationStepKind.ACTION, l(de, "ADB Command", "ADB-Befehl"), subtitle,
                l(de, "System", "System"), "terminal",
                listOf(field("command", l(de, "Command", "Befehl"), action.command)),
            )
            is ActionSpec.LauncherSurfaceOrAmbilight -> step(
                AutomationStepKind.ACTION, l(de, "Launcher / Ambilight", "Launcher / Ambilight"), subtitle,
                l(de, "Launcher", "Launcher"), "lightbulb",
                listOf(field("target", l(de, "Target", "Ziel"), action.target), field("value", l(de, "Value", "Wert"), action.value)),
            )
            is ActionSpec.HaServiceCall -> step(
                AutomationStepKind.ACTION, l(de, "Home Assistant Service", "HA-Dienst aufrufen"), subtitle,
                l(de, "Smart Home", "Smart Home"), "home",
                listOf(
                    field("domain", l(de, "Domain", "Domäne"), action.domain),
                    field("service", l(de, "Service", "Dienst"), action.service),
                    field("targetDevice", l(de, "Target", "Ziel"), action.targetDevice),
                ),
            )
            is ActionSpec.HttpWebhookAction -> step(
                AutomationStepKind.ACTION, l(de, "HTTP Webhook", "HTTP-Webhook"), subtitle,
                l(de, "Network", "Netzwerk"), "webhook",
                listOf(field("method", l(de, "Method", "Methode"), action.method), field("url", "URL", action.url)),
            )
            is ActionSpec.HermesAgentPrompt -> step(
                AutomationStepKind.ACTION, l(de, "Hermes Agent Prompt", "Hermes-Auftrag"), subtitle,
                l(de, "Assistant", "Assistent"), "smart_toy",
                listOf(field("prompt", l(de, "Prompt", "Anweisung"), action.prompt)),
            )
            ActionSpec.FlushOfflineOutbox -> step(
                AutomationStepKind.ACTION, l(de, "Sync Outbox", "Warteschlange synchronisieren"), subtitle,
                l(de, "Assistant", "Assistent"), "sync",
            )
            is ActionSpec.SetPrivateDns -> step(
                AutomationStepKind.ACTION, l(de, "Private DNS", "Privates DNS"), subtitle,
                l(de, "Network", "Netzwerk"), "dns",
                listOf(field("mode", l(de, "Mode", "Modus"), action.mode), field("hostname", l(de, "Hostname", "Hostname"), action.hostname)),
            )
            is ActionSpec.TailscaleToggle -> step(
                AutomationStepKind.ACTION, l(de, "Tailscale VPN", "Tailscale VPN"), subtitle,
                l(de, "Network", "Netzwerk"), "vpn",
                listOf(field("connect", l(de, "Connect", "Verbinden"), action.connect.toString(), EditableFieldKind.BOOLEAN)),
            )
            is ActionSpec.ShieldDnsPause -> step(
                AutomationStepKind.ACTION, l(de, "Pause ShieldDNS", "ShieldDNS pausieren"), subtitle,
                l(de, "Network", "Netzwerk"), "shield",
                listOf(field("durationMinutes", l(de, "Minutes", "Minuten"), action.durationMinutes.toString(), EditableFieldKind.NUMBER)),
            )
            is ActionSpec.OpenWrtAction -> step(
                AutomationStepKind.ACTION, l(de, "Router Action", "Router-Aktion"), subtitle,
                l(de, "Network", "Netzwerk"), "router",
                listOf(field("action", l(de, "Action", "Aktion"), action.action), field("target", l(de, "Target", "Ziel"), action.target)),
            )
            is ActionSpec.PaperlessUpload -> step(
                AutomationStepKind.ACTION, l(de, "Paperless Upload", "Paperless-Upload"), subtitle,
                l(de, "Documents", "Dokumente"), "upload_file",
                listOf(field("tag", l(de, "Tag", "Schlagwort"), action.tag)),
            )
            is ActionSpec.SetVariable -> step(
                AutomationStepKind.ACTION, l(de, "Set Variable", "Variable setzen"), subtitle,
                l(de, "Flow", "Ablauf"), "data_object",
                listOf(field("name", l(de, "Name", "Name"), action.name), field("valueExpr", l(de, "Value", "Wert"), action.valueExpr)),
            )
            is ActionSpec.ClearVariable -> step(
                AutomationStepKind.ACTION, l(de, "Clear Variable", "Variable löschen"), subtitle,
                l(de, "Flow", "Ablauf"), "backspace",
                listOf(field("name", l(de, "Name", "Name"), action.name)),
            )
            is ActionSpec.IfBranch -> step(
                AutomationStepKind.ACTION, l(de, "If Branch", "Wenn-Bedingung"), subtitle,
                l(de, "Flow", "Ablauf"), "call_split",
                listOf(field("leftExpr", l(de, "Left", "Links"), action.leftExpr), field("rightExpr", l(de, "Right", "Rechts"), action.rightExpr)),
            )
            is ActionSpec.WaitDelay -> step(
                AutomationStepKind.ACTION, l(de, "Wait", "Warten"), subtitle,
                l(de, "Flow", "Ablauf"), "hourglass",
                listOf(field("millis", l(de, "Milliseconds", "Millisekunden"), action.millis.toString(), EditableFieldKind.NUMBER)),
            )
            is ActionSpec.ForLoop -> step(
                AutomationStepKind.ACTION, l(de, "For Loop", "Schleife"), subtitle,
                l(de, "Flow", "Ablauf"), "repeat",
                listOf(field("itemsExpr", l(de, "Items", "Elemente"), action.itemsExpr), field("itemVar", l(de, "Variable", "Variable"), action.itemVar)),
            )
            is ActionSpec.StopTask -> step(
                AutomationStepKind.ACTION, l(de, "Stop Routine", "Routine stoppen"), subtitle,
                l(de, "Flow", "Ablauf"), "stop_circle",
                listOf(field("reason", l(de, "Reason", "Grund"), action.reason)),
            )
            is ActionSpec.PerformSubTask -> step(
                AutomationStepKind.ACTION, l(de, "Run Sub-Routine", "Unter-Routine starten"), subtitle,
                l(de, "Flow", "Ablauf"), "account_tree",
                listOf(field("ruleId", l(de, "Rule ID", "Regel-ID"), action.ruleId)),
            )
            is ActionSpec.UiAutoInput -> step(
                AutomationStepKind.ACTION, l(de, "UI Automation", "UI-Eingabe"), subtitle,
                l(de, "Device", "Gerät"), "touch_app",
                listOf(field("target", l(de, "Target", "Ziel"), action.target), field("text", l(de, "Text", "Text"), action.text)),
            )
            is ActionSpec.SystemSettingWrite -> step(
                AutomationStepKind.ACTION, l(de, "System Setting", "Systemeinstellung"), subtitle,
                l(de, "System", "System"), "settings",
                listOf(field("key", l(de, "Key", "Schlüssel"), action.key), field("valueExpr", l(de, "Value", "Wert"), action.valueExpr)),
            )
            is ActionSpec.DeviceControlAction -> step(
                AutomationStepKind.ACTION, l(de, "Device Control", "Gerätesteuerung"), subtitle,
                l(de, "Device", "Gerät"), "tune",
                listOf(
                    field("kind", l(de, "Control", "Steuerung"), action.kind.name, EditableFieldKind.SELECT, DeviceControlKind.entries.map { it.name }),
                    field("value", l(de, "Value", "Wert"), action.value),
                ),
            )
            is ActionSpec.TextToSpeechSpeak -> step(
                AutomationStepKind.ACTION, l(de, "Speak Text", "Text vorlesen"), subtitle,
                l(de, "Audio", "Audio"), "record_voice_over",
                listOf(field("textExpr", l(de, "Text", "Text"), action.textExpr), field("languageTag", l(de, "Language", "Sprache"), action.languageTag)),
            )
            is ActionSpec.ClipboardWrite -> step(
                AutomationStepKind.ACTION, l(de, "Write Clipboard", "In Zwischenablage"), subtitle,
                l(de, "Device", "Gerät"), "content_copy",
                listOf(field("textExpr", l(de, "Text", "Text"), action.textExpr)),
            )
            is ActionSpec.FileOperation -> step(
                AutomationStepKind.ACTION, l(de, "File Operation", "Dateiaktion"), subtitle,
                l(de, "System", "System"), "folder",
                listOf(field("pathOrUri", l(de, "Path", "Pfad"), action.pathOrUri)),
            )
            is ActionSpec.NotificationAction -> step(
                AutomationStepKind.ACTION, l(de, "Notification", "Benachrichtigung"), subtitle,
                l(de, "Notifications", "Benachrichtigungen"), "notifications",
                listOf(field("title", l(de, "Title", "Titel"), action.title), field("text", l(de, "Body", "Text"), action.text)),
            )
            is ActionSpec.AppLaunchOrStop -> step(
                AutomationStepKind.ACTION, l(de, "App Launch / Stop", "App starten / stoppen"), subtitle,
                l(de, "Apps", "Apps"), "launch",
                listOf(field("packageName", l(de, "Package", "Paket"), action.packageName), field("stop", l(de, "Stop App", "App stoppen"), action.stop.toString(), EditableFieldKind.BOOLEAN)),
            )
            is ActionSpec.SendSmsAction -> step(
                AutomationStepKind.ACTION, l(de, "Send SMS", "SMS senden"), subtitle,
                l(de, "Communications", "Kommunikation"), "sms",
                listOf(field("phoneNumber", l(de, "Recipient", "Empfänger"), action.phoneNumber), field("messageExpr", l(de, "Message", "Nachricht"), action.messageExpr)),
            )
            is ActionSpec.CallControlAction -> step(
                AutomationStepKind.ACTION, l(de, "Call Control", "Anrufsteuerung"), subtitle,
                l(de, "Communications", "Kommunikation"), "call",
                listOf(field("kind", l(de, "Action", "Aktion"), action.kind.name, EditableFieldKind.SELECT, CallControlKind.entries.map { it.name })),
            )
            is ActionSpec.ShellOrShizukuCommand -> step(
                AutomationStepKind.ACTION, l(de, "Shell Command", "Shell-Befehl"), subtitle,
                l(de, "System", "System"), "terminal",
                listOf(field("command", l(de, "Command", "Befehl"), action.command), field("privilege", l(de, "Privilege", "Berechtigung"), action.privilege.name, EditableFieldKind.SELECT, ShellPrivilegeLevel.entries.map { it.name })),
            )
            is ActionSpec.FloatingOverlayScene -> step(
                AutomationStepKind.ACTION, l(de, "Overlay Notice", "Overlay-Hinweis"), subtitle,
                l(de, "Launcher", "Launcher"), "layers",
                listOf(field("title", l(de, "Title", "Titel"), action.title), field("body", l(de, "Body", "Inhalt"), action.body)),
            )
            is ActionSpec.WaitForNetwork -> step(
                AutomationStepKind.ACTION, l(de, "Wait for Network", "Auf Netzwerk warten"), subtitle,
                l(de, "Network", "Netzwerk"), "wifi_find",
                listOf(field("timeoutSeconds", l(de, "Timeout (s)", "Timeout (s)"), action.timeoutSeconds.toString(), EditableFieldKind.NUMBER)),
            )
            is ActionSpec.HaEventFire -> step(
                AutomationStepKind.ACTION, l(de, "Fire HA Event", "HA-Event senden"), subtitle,
                l(de, "Smart Home", "Smart Home"), "bolt",
                listOf(field("eventType", l(de, "Event Type", "Event-Typ"), action.eventType)),
            )
            is ActionSpec.PlayCustomSound -> step(
                AutomationStepKind.ACTION, l(de, "Play Sound", "Ton abspielen"), subtitle,
                l(de, "Audio", "Audio"), "music_note",
                listOf(field("soundPreset", l(de, "Preset", "Vorlage"), action.soundPreset), field("volumePercent", l(de, "Volume %", "Lautstärke %"), action.volumePercent.toString(), EditableFieldKind.NUMBER)),
            )
            is ActionSpec.SimDataSwitch -> step(
                AutomationStepKind.ACTION, l(de, "SIM Data Switch", "SIM-Datenwechsel"), subtitle,
                l(de, "Network", "Netzwerk"), "sim_card",
                listOf(field("action", l(de, "Action", "Aktion"), action.action.name, EditableFieldKind.SELECT, SimSwitchKind.entries.map { it.name })),
            )
            is ActionSpec.PlayMediaTarget -> step(
                AutomationStepKind.ACTION, l(de, "Play Media", "Medien abspielen"), subtitle,
                l(de, "Media", "Medien"), "play_circle",
                listOf(
                    field("targetUri", l(de, "Media URI", "Medien-URI"), action.targetUri),
                    field("mode", l(de, "Mode", "Modus"), action.mode, EditableFieldKind.SELECT, listOf("video", "audio")),
                    field("deviceTarget", l(de, "Target Device", "Zielgerät"), action.deviceTarget),
                ),
            )
            is ActionSpec.SwitchAudioVideoMode -> step(
                AutomationStepKind.ACTION, l(de, "Audio / Video Mode", "Audio-/Video-Modus"), subtitle,
                l(de, "Media", "Medien"), "swap_horiz",
                listOf(field("targetMode", l(de, "Mode", "Modus"), action.targetMode, EditableFieldKind.SELECT, listOf("audio", "video", "pip"))),
            )
            is ActionSpec.SetAudioEqProfile -> step(
                AutomationStepKind.ACTION, l(de, "Audio EQ Profile", "Audio-EQ-Profil"), subtitle,
                l(de, "Audio", "Audio"), "equalizer",
                listOf(field("profileName", l(de, "Profile", "Profil"), action.profileName)),
            )
            is ActionSpec.SwitchAmbilightPreset -> step(
                AutomationStepKind.ACTION, l(de, "Ambilight Preset", "Ambilight-Preset"), subtitle,
                l(de, "Ambilight", "Ambilight"), "wb_iridescent",
                listOf(field("preset", l(de, "Preset", "Vorlage"), action.preset, EditableFieldKind.SELECT, listOf("cinema", "music", "bias", "off"))),
            )
            is ActionSpec.TransferCastPlayback -> step(
                AutomationStepKind.ACTION, l(de, "Transfer Cast", "Cast übergeben"), subtitle,
                l(de, "Media", "Medien"), "cast_connected",
                listOf(field("targetDevice", l(de, "Target Device", "Zielgerät"), action.targetDevice)),
            )
        }
    }

}
