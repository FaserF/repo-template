// SPDX-License-Identifier: MIT
package de.faserf.automation

/** Role classification for a visual step card inside Routine Studio. */
enum class AutomationStepKind {
    TRIGGER,
    CONDITION,
    ACTION,
}

/** Input control hint for an editable field on a visual step card. */
enum class EditableFieldKind {
    TEXT,
    NUMBER,
    BOOLEAN,
    LIST,
    SELECT,
}

/** Editable field metadata surfaced by [AutomationStepDescriptor] for step editor dialogs. */
data class AutomationEditableField(
    val key: String,
    val label: String,
    val value: String,
    val kind: EditableFieldKind = EditableFieldKind.TEXT,
    val options: List<String> = emptyList(),
)

/**
 * UI-ready descriptor for any [TriggerSpec], [ConditionSpec], or [ActionSpec].
 * Eliminates raw Kotlin `.toString()` dumps by exposing a localized title, subtitle,
 * semantic category, icon key, and editable fields.
 */
data class AutomationStepDescriptor(
    val kind: AutomationStepKind,
    val title: String,
    val subtitle: String,
    val category: String,
    val iconKey: String,
    val editableFields: List<AutomationEditableField> = emptyList(),
)

/**
 * Exhaustive mapper converting every [TriggerSpec], [ConditionSpec], and [ActionSpec]
 * into a localized [AutomationStepDescriptor] (EN / DE).
 */
object AutomationStepDescriptors {
    fun describe(trigger: TriggerSpec, localeTag: String = "en"): AutomationStepDescriptor {
        val locale = AutomationLocale.fromLanguageTag(localeTag)
        val de = locale == AutomationLocale.DE
        val subtitle = AutomationHumanFormatter.formatTrigger(trigger, locale)
        return when (trigger) {
            is TriggerSpec.WifiSsidState -> step(
                AutomationStepKind.TRIGGER, l(de, "Wi-Fi Network", "WLAN-Netzwerk"), subtitle,
                l(de, "Network", "Netzwerk"), "wifi",
                listOf(
                    field("ssidPattern", l(de, "SSID Pattern", "SSID-Muster"), trigger.ssidPattern),
                    field("inverted", l(de, "When Disconnected", "Bei Trennung"), trigger.inverted.toString(), EditableFieldKind.BOOLEAN),
                ),
            )
            is TriggerSpec.NetworkTransport -> step(
                AutomationStepKind.TRIGGER, l(de, "Network Transport", "Netzwerktyp"), subtitle,
                l(de, "Network", "Netzwerk"), "network",
                listOf(
                    field("transport", l(de, "Transport", "Verbindung"), trigger.transport, EditableFieldKind.SELECT, listOf("wifi", "cellular", "ethernet", "vpn")),
                    field("connected", l(de, "Connected", "Verbunden"), trigger.connected.toString(), EditableFieldKind.BOOLEAN),
                ),
            )
            is TriggerSpec.ForegroundApp -> step(
                AutomationStepKind.TRIGGER, l(de, "Foreground App", "Aktive App"), subtitle,
                l(de, "Apps", "Apps"), "apps",
                listOf(
                    field("packages", l(de, "Packages", "Pakete"), trigger.packages.joinToString(", "), EditableFieldKind.LIST),
                    field("exitCooldownSeconds", l(de, "Exit Cooldown (s)", "Nachlauf (s)"), trigger.exitCooldownSeconds.toString(), EditableFieldKind.NUMBER),
                ),
            )
            is TriggerSpec.MediaAdKeyword -> step(
                AutomationStepKind.TRIGGER, l(de, "Media Ad Keyword", "Medien-Werbung"), subtitle,
                l(de, "Media", "Medien"), "volume_off",
                listOf(field("keywords", l(de, "Keywords", "Stichwörter"), trigger.keywords.joinToString(", "), EditableFieldKind.LIST)),
            )
            is TriggerSpec.NotificationMatch -> step(
                AutomationStepKind.TRIGGER, l(de, "Notification", "Benachrichtigung"), subtitle,
                l(de, "Notifications", "Benachrichtigungen"), "notifications",
                listOf(
                    field("packageName", l(de, "App Package", "App-Paket"), trigger.packageName),
                    field("titleOrTextContains", l(de, "Contains Text", "Enthält Text"), trigger.titleOrTextContains),
                ),
            )
            is TriggerSpec.BatteryChargingState -> step(
                AutomationStepKind.TRIGGER, l(de, "Battery & Charging", "Akku & Laden"), subtitle,
                l(de, "Power", "Energie"), "battery",
                listOf(
                    field("charging", l(de, "Charging", "Lädt"), trigger.charging?.toString().orEmpty(), EditableFieldKind.SELECT, listOf("", "true", "false")),
                    field("belowPercent", l(de, "Below %", "Unter %"), trigger.belowPercent?.toString().orEmpty(), EditableFieldKind.NUMBER),
                    field("abovePercent", l(de, "Above %", "Über %"), trigger.abovePercent?.toString().orEmpty(), EditableFieldKind.NUMBER),
                ),
            )
            is TriggerSpec.BluetoothDeviceConnected -> step(
                AutomationStepKind.TRIGGER, l(de, "Bluetooth Device", "Bluetooth-Gerät"), subtitle,
                l(de, "Connectivity", "Verbindung"), "bluetooth",
                listOf(field("deviceNameOrAddress", l(de, "Device", "Gerät"), trigger.deviceNameOrAddress)),
            )
            is TriggerSpec.ScreenLifecycle -> step(
                AutomationStepKind.TRIGGER, l(de, "Screen State", "Bildschirmstatus"), subtitle,
                l(de, "Device", "Gerät"), "screen",
                listOf(field("screenOn", l(de, "Screen On", "Bildschirm an"), trigger.screenOn.toString(), EditableFieldKind.BOOLEAN)),
            )
            TriggerSpec.BootCompleted -> step(
                AutomationStepKind.TRIGGER, l(de, "Device Boot", "Gerätestart"), subtitle,
                l(de, "Device", "Gerät"), "power_settings",
            )
            is TriggerSpec.BootOrWakeIdle -> step(
                AutomationStepKind.TRIGGER, l(de, "Idle After Boot/Wake", "Inaktivität nach Start/Aufwachen"), subtitle,
                l(de, "Device", "Gerät"), "schedule",
                listOf(
                    field("idleSeconds", l(de, "Idle Seconds", "Wartezeit (Sek.)"), trigger.idleSeconds.toString(), EditableFieldKind.NUMBER),
                    field("onBoot", l(de, "On Boot", "Bei Gerätestart"), trigger.onBoot.toString(), EditableFieldKind.BOOLEAN),
                    field("onScreenWake", l(de, "On Screen Wake", "Bei Aufwachen"), trigger.onScreenWake.toString(), EditableFieldKind.BOOLEAN),
                ),
            )
            is TriggerSpec.TimeScheduleCron -> step(
                AutomationStepKind.TRIGGER, l(de, "Time Schedule", "Zeitplan"), subtitle,
                l(de, "Schedule", "Zeitplan"), "schedule",
                listOf(field("expression", l(de, "Schedule", "Zeitplan"), trigger.expression)),
            )
            is TriggerSpec.ShortcutOrNfcTrigger -> step(
                AutomationStepKind.TRIGGER, l(de, "NFC / Shortcut", "NFC / Kurzbefehl"), subtitle,
                l(de, "Input", "Eingabe"), "nfc",
                listOf(field("triggerId", l(de, "Trigger ID", "Auslöser-ID"), trigger.triggerId)),
            )
            is TriggerSpec.HaEntityStateTrigger -> step(
                AutomationStepKind.TRIGGER, l(de, "Home Assistant State", "HA-Zustand"), subtitle,
                l(de, "Smart Home", "Smart Home"), "home",
                listOf(
                    field("entityId", l(de, "Entity ID", "Entität"), trigger.entityId),
                    field("equalsState", l(de, "State", "Zustand"), trigger.equalsState),
                ),
            )
            is TriggerSpec.TelephonyCallSmsTrigger -> step(
                AutomationStepKind.TRIGGER, l(de, "Call / SMS", "Anruf / SMS"), subtitle,
                l(de, "Communications", "Kommunikation"), "call",
                listOf(
                    field("incomingCall", l(de, "Incoming Call", "Eingehender Anruf"), trigger.incomingCall.toString(), EditableFieldKind.BOOLEAN),
                    field("smsContains", l(de, "SMS Contains", "SMS enthält"), trigger.smsContains),
                ),
            )
            is TriggerSpec.TailscaleVpnState -> step(
                AutomationStepKind.TRIGGER, l(de, "Tailscale VPN", "Tailscale VPN"), subtitle,
                l(de, "Network", "Netzwerk"), "vpn",
                listOf(field("connected", l(de, "Connected", "Verbunden"), trigger.connected.toString(), EditableFieldKind.BOOLEAN)),
            )
            is TriggerSpec.DbfDepartureAlert -> step(
                AutomationStepKind.TRIGGER, l(de, "Transit Delay", "ÖPNV-Verspätung"), subtitle,
                l(de, "Transit", "ÖPNV"), "train",
                listOf(
                    field("stationName", l(de, "Station", "Bahnhof"), trigger.stationName),
                    field("minDelayMinutes", l(de, "Min Delay (m)", "Min. Verspätung (Min.)"), trigger.minDelayMinutes.toString(), EditableFieldKind.NUMBER),
                ),
            )
            is TriggerSpec.GeofenceRegion -> step(
                AutomationStepKind.TRIGGER, l(de, "Geofence", "Standortzone"), subtitle,
                l(de, "Location", "Standort"), "location",
                listOf(
                    field("id", l(de, "Zone ID", "Zonen-ID"), trigger.id),
                    field("radiusMeters", l(de, "Radius (m)", "Radius (m)"), trigger.radiusMeters.toInt().toString(), EditableFieldKind.NUMBER),
                    field("onEnter", l(de, "On Enter", "Beim Betreten"), trigger.onEnter.toString(), EditableFieldKind.BOOLEAN),
                ),
            )
            is TriggerSpec.SensorGesture -> step(
                AutomationStepKind.TRIGGER, l(de, "Sensor Gesture", "Sensorgeste"), subtitle,
                l(de, "Sensors", "Sensoren"), "sensors",
                listOf(
                    field("kind", l(de, "Gesture", "Geste"), trigger.kind.name, EditableFieldKind.SELECT, SensorGestureKind.entries.map { it.name }),
                    field("threshold", l(de, "Threshold", "Schwelle"), trigger.threshold.toString(), EditableFieldKind.NUMBER),
                ),
            )
            is TriggerSpec.ActivityTransition -> step(
                AutomationStepKind.TRIGGER, l(de, "Activity", "Aktivität"), subtitle,
                l(de, "Location", "Standort"), "directions_walk",
                listOf(field("activity", l(de, "Activity", "Aktivität"), trigger.activity)),
            )
            is TriggerSpec.CalendarEventActive -> step(
                AutomationStepKind.TRIGGER, l(de, "Calendar Event", "Kalendertermin"), subtitle,
                l(de, "Schedule", "Zeitplan"), "calendar",
                listOf(
                    field("titlePattern", l(de, "Title Pattern", "Titelmuster"), trigger.titlePattern),
                    field("calendarName", l(de, "Calendar", "Kalender"), trigger.calendarName),
                ),
            )
            is TriggerSpec.HardwareState -> step(
                AutomationStepKind.TRIGGER, l(de, "Hardware State", "Hardware-Status"), subtitle,
                l(de, "Device", "Gerät"), "usb",
                listOf(
                    field("kind", l(de, "Hardware", "Hardware"), trigger.kind.name, EditableFieldKind.SELECT, HardwareStateKind.entries.map { it.name }),
                    field("active", l(de, "Active", "Aktiv"), trigger.active.toString(), EditableFieldKind.BOOLEAN),
                ),
            )
            is TriggerSpec.ClipboardChanged -> step(
                AutomationStepKind.TRIGGER, l(de, "Clipboard Changed", "Zwischenablage"), subtitle,
                l(de, "Input", "Eingabe"), "content_paste",
                listOf(field("containsPattern", l(de, "Contains", "Enthält"), trigger.containsPattern)),
            )
            is TriggerSpec.CustomBroadcastReceived -> step(
                AutomationStepKind.TRIGGER, l(de, "Broadcast Intent", "Broadcast-Intent"), subtitle,
                l(de, "System", "System"), "broadcast",
                listOf(
                    field("action", l(de, "Action", "Aktion"), trigger.action),
                    field("extraContains", l(de, "Extra Filter", "Extra-Filter"), trigger.extraContains),
                ),
            )
            is TriggerSpec.AppLifecycle -> step(
                AutomationStepKind.TRIGGER, l(de, "App Lifecycle", "App-Lebenszyklus"), subtitle,
                l(de, "Apps", "Apps"), "apps",
                listOf(
                    field("event", l(de, "Event", "Ereignis"), trigger.event),
                    field("packagePattern", l(de, "Package", "Paket"), trigger.packagePattern),
                ),
            )
            is TriggerSpec.QuickTileTapped -> step(
                AutomationStepKind.TRIGGER, l(de, "Quick Tile", "Schnelleinstellung"), subtitle,
                l(de, "Input", "Eingabe"), "grid_view",
                listOf(field("tileSlot", l(de, "Tile Slot", "Kachel-Slot"), trigger.tileSlot.toString(), EditableFieldKind.NUMBER)),
            )
            is TriggerSpec.VoiceCommandTrigger -> step(
                AutomationStepKind.TRIGGER, l(de, "Voice Command", "Sprachbefehl"), subtitle,
                l(de, "Assistant", "Assistent"), "mic",
                listOf(field("phrase", l(de, "Phrase", "Sprachphrase"), trigger.phrase)),
            )
            is TriggerSpec.AlarmClockEvent -> step(
                AutomationStepKind.TRIGGER, l(de, "Alarm Clock", "Wecker"), subtitle,
                l(de, "Schedule", "Zeitplan"), "alarm",
                listOf(
                    field("event", l(de, "Event", "Ereignis"), trigger.event.name, EditableFieldKind.SELECT, AlarmEventKind.entries.map { it.name }),
                    field("labelContains", l(de, "Label Filter", "Bezeichnung"), trigger.labelContains),
                ),
            )
            is TriggerSpec.UrlDomainMatch -> step(
                AutomationStepKind.TRIGGER, l(de, "URL / Domain", "URL / Domain"), subtitle,
                l(de, "Network", "Netzwerk"), "language",
                listOf(
                    field("domainPatterns", l(de, "Domains", "Domains"), trigger.domainPatterns.joinToString(", "), EditableFieldKind.LIST),
                    field("exitCooldownSeconds", l(de, "Exit Cooldown (s)", "Nachlauf (s)"), trigger.exitCooldownSeconds.toString(), EditableFieldKind.NUMBER),
                ),
            )
            is TriggerSpec.BedtimeModeState -> step(
                AutomationStepKind.TRIGGER, l(de, "Bedtime Mode", "Schlafenszeitmodus"), subtitle,
                l(de, "Schedule", "Zeitplan"), "bedtime",
                listOf(field("active", l(de, "Active", "Aktiv"), trigger.active.toString(), EditableFieldKind.BOOLEAN)),
            )
            is TriggerSpec.HaNumericThreshold -> step(
                AutomationStepKind.TRIGGER, l(de, "HA Numeric Sensor", "HA-Sensorwert"), subtitle,
                l(de, "Smart Home", "Smart Home"), "tune",
                listOf(
                    field("entityId", l(de, "Entity ID", "Entität"), trigger.entityId),
                    field("operator", l(de, "Operator", "Operator"), trigger.operator.name, EditableFieldKind.SELECT, CompareOperator.entries.map { it.name }),
                    field("threshold", l(de, "Threshold", "Schwellwert"), trigger.threshold.toString(), EditableFieldKind.NUMBER),
                ),
            )
            is TriggerSpec.NotificationActionButton -> step(
                AutomationStepKind.TRIGGER, l(de, "Notification Action", "Benachrichtigungs-Aktion"), subtitle,
                l(de, "Notifications", "Benachrichtigungen"), "touch_app",
                listOf(field("actionId", l(de, "Action ID", "Aktions-ID"), trigger.actionId)),
            )
            is TriggerSpec.MediaPlaybackLifecycle -> step(
                AutomationStepKind.TRIGGER, l(de, "Media Playback", "Medienwiedergabe"), subtitle,
                l(de, "Media", "Medien"), "play_circle",
                listOf(
                    field("kind", l(de, "Lifecycle", "Status"), trigger.kind.name, EditableFieldKind.SELECT, MediaLifecycleKind.entries.map { it.name }),
                    field("sourceFilter", l(de, "Source Filter", "Quellenfilter"), trigger.sourceFilter),
                ),
            )
            is TriggerSpec.SponsorBlockTriggered -> step(
                AutomationStepKind.TRIGGER, l(de, "SponsorBlock Skip", "SponsorBlock-Sprung"), subtitle,
                l(de, "Media", "Medien"), "fast_forward",
                listOf(field("category", l(de, "Category", "Kategorie"), trigger.category)),
            )
            TriggerSpec.SleepTimerFinished -> step(
                AutomationStepKind.TRIGGER, l(de, "Sleep Timer Finished", "Sleep-Timer beendet"), subtitle,
                l(de, "Media", "Medien"), "timer_off",
            )
            is TriggerSpec.CastSessionChanged -> step(
                AutomationStepKind.TRIGGER, l(de, "Cast Session", "Cast-Sitzung"), subtitle,
                l(de, "Media", "Medien"), "cast",
                listOf(
                    field("connected", l(de, "Connected", "Verbunden"), trigger.connected.toString(), EditableFieldKind.BOOLEAN),
                    field("targetName", l(de, "Target Device", "Zielgerät"), trigger.targetName),
                ),
            )
        }
    }

    fun describe(condition: ConditionSpec, localeTag: String = "en"): AutomationStepDescriptor {
        val locale = AutomationLocale.fromLanguageTag(localeTag)
        val de = locale == AutomationLocale.DE
        val subtitle = AutomationHumanFormatter.formatCondition(condition, locale)
        return when (condition) {
            is ConditionSpec.TimeWindow -> step(
                AutomationStepKind.CONDITION, l(de, "Time Window", "Zeitfenster"), subtitle,
                l(de, "Schedule", "Zeitplan"), "schedule",
                listOf(
                    field("startHour", l(de, "Start Hour", "Startstunde"), condition.startHour.toString(), EditableFieldKind.NUMBER),
                    field("endHour", l(de, "End Hour", "Endstunde"), condition.endHour.toString(), EditableFieldKind.NUMBER),
                ),
            )
            is ConditionSpec.AtHomeWifi -> step(
                AutomationStepKind.CONDITION, l(de, "Home Presence", "Zuhause-Status"), subtitle,
                l(de, "Location", "Standort"), "home",
                listOf(field("expectedAtHome", l(de, "At Home", "Zuhause"), condition.expectedAtHome.toString(), EditableFieldKind.BOOLEAN)),
            )
            is ConditionSpec.BatteryThreshold -> step(
                AutomationStepKind.CONDITION, l(de, "Battery Range", "Akkubereich"), subtitle,
                l(de, "Power", "Energie"), "battery",
                listOf(
                    field("minPercent", l(de, "Min %", "Min. %"), condition.minPercent.toString(), EditableFieldKind.NUMBER),
                    field("maxPercent", l(de, "Max %", "Max. %"), condition.maxPercent.toString(), EditableFieldKind.NUMBER),
                ),
            )
            is ConditionSpec.ExcludeSensitiveForeground -> step(
                AutomationStepKind.CONDITION, l(de, "Exclude Apps", "Apps ausschließen"), subtitle,
                l(de, "Apps", "Apps"), "block",
                listOf(field("blockedPackages", l(de, "Blocked Apps", "Ausgeschlossene Apps"), condition.blockedPackages.joinToString(", "), EditableFieldKind.LIST)),
            )
            is ConditionSpec.ManualOverrideRespect -> step(
                AutomationStepKind.CONDITION, l(de, "Manual Override", "Manuelle Steuerung"), subtitle,
                l(de, "Control", "Steuerung"), "pan_tool",
                listOf(field("respectUserToggle", l(de, "Respect Toggle", "Manuelle Wahl achten"), condition.respectUserToggle.toString(), EditableFieldKind.BOOLEAN)),
            )
            is ConditionSpec.DaysOfWeek -> step(
                AutomationStepKind.CONDITION, l(de, "Days of Week", "Wochentage"), subtitle,
                l(de, "Schedule", "Zeitplan"), "date_range",
                listOf(field("days", l(de, "Days", "Tage"), condition.days.joinToString(", "), EditableFieldKind.LIST)),
            )
        }
    }

    fun describe(action: ActionSpec, localeTag: String = "en"): AutomationStepDescriptor =
        AutomationActionDescriptors.describe(action, localeTag)

    internal fun step(
        kind: AutomationStepKind,
        title: String,
        subtitle: String,
        category: String,
        iconKey: String,
        fields: List<AutomationEditableField> = emptyList(),
    ) = AutomationStepDescriptor(kind, title, subtitle, category, iconKey, fields)

    internal fun field(
        key: String,
        label: String,
        value: String,
        kind: EditableFieldKind = EditableFieldKind.TEXT,
        options: List<String> = emptyList(),
    ) = AutomationEditableField(key, label, value, kind, options)

    internal fun l(de: Boolean, en: String, deText: String): String = if (de) deText else en
}
