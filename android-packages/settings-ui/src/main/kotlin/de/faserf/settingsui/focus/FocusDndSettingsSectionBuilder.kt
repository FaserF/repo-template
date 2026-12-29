// SPDX-License-Identifier: MIT
package de.faserf.settingsui.focus

import de.faserf.settingsui.SettingsBadge
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsTone

data class FocusDndSettingsUiState(
    val enabled: Boolean = false,
    val active: Boolean = false,
    val focusMode: String = "dnd",
    val statusSummary: String = "",
    val weekdayWindowLabel: String = "22:30 – 07:00",
    val weekendWindowLabel: String = "23:59 – 09:00",
    val holidayRegion: String = "DE-ALL",
    val useHaHolidays: Boolean = true,
    val windDownMinutes: Int = 30,
    val androidFilterMode: String = "priority",
    val syncOsDnd: Boolean = true,
    val bidirectionalOsSync: Boolean = true,
    val calmHomeEnabled: Boolean = true,
    val visualCalmTintEnabled: Boolean = true,
    val suppressWellbeingDuringDnd: Boolean = true,
    val pauseShortsDuringDnd: Boolean = false,
    val repeatUrgencyBreakthrough: Boolean = true,
    val scheduledSummaryEnabled: Boolean = false,
    val scheduledSummaryLabel: String = "20:00",
    val shareFocusStatusInComms: Boolean = true,
    val deviceOptedOut: Boolean = false,
    val german: Boolean = true,
)

data class FocusDndSettingsCallbacks(
    val onEnabledChange: (Boolean) -> Unit = {},
    val onFocusModeSelect: (String) -> Unit = {},
    val onQuickOverride: (String) -> Unit = {},
    val onHolidayRegionSelect: (String) -> Unit = {},
    val onUseHaHolidaysChange: (Boolean) -> Unit = {},
    val onWindDownMinutesChange: (Int) -> Unit = {},
    val onAndroidFilterModeSelect: (String) -> Unit = {},
    val onSyncOsDndChange: (Boolean) -> Unit = {},
    val onBidirectionalOsSyncChange: (Boolean) -> Unit = {},
    val onCalmHomeEnabledChange: (Boolean) -> Unit = {},
    val onVisualCalmTintEnabledChange: (Boolean) -> Unit = {},
    val onSuppressWellbeingChange: (Boolean) -> Unit = {},
    val onPauseShortsChange: (Boolean) -> Unit = {},
    val onRepeatUrgencyChange: (Boolean) -> Unit = {},
    val onScheduledSummaryChange: (Boolean) -> Unit = {},
    val onShareFocusStatusChange: (Boolean) -> Unit = {},
    val onDeviceOptOutChange: (Boolean) -> Unit = {},
)

/**
 * Reusable declarative Focus / DND & Calm Home settings subpage shared by Phone and TV.
 */
object FocusDndSettingsSectionBuilder {
    private val REGION_OPTIONS = listOf(
        SettingsChoiceOption("DE-ALL", "Germany (Nationwide)"),
        SettingsChoiceOption("DE-BW", "Baden-Württemberg"),
        SettingsChoiceOption("DE-BY", "Bayern"),
        SettingsChoiceOption("DE-BE", "Berlin"),
        SettingsChoiceOption("DE-BB", "Brandenburg"),
        SettingsChoiceOption("DE-HB", "Bremen"),
        SettingsChoiceOption("DE-HH", "Hamburg"),
        SettingsChoiceOption("DE-HE", "Hessen"),
        SettingsChoiceOption("DE-MV", "Mecklenburg-Vorpommern"),
        SettingsChoiceOption("DE-NI", "Niedersachsen"),
        SettingsChoiceOption("DE-NW", "Nordrhein-Westfalen"),
        SettingsChoiceOption("DE-RP", "Rheinland-Pfalz"),
        SettingsChoiceOption("DE-SL", "Saarland"),
        SettingsChoiceOption("DE-SN", "Sachsen"),
        SettingsChoiceOption("DE-ST", "Sachsen-Anhalt"),
        SettingsChoiceOption("DE-SH", "Schleswig-Holstein"),
        SettingsChoiceOption("DE-TH", "Thüringen"),
    )

    fun buildSubPage(
        state: FocusDndSettingsUiState,
        callbacks: FocusDndSettingsCallbacks,
    ): SettingsEntry.SubPage {
        val de = state.german
        val summary = state.statusSummary.ifBlank {
            when {
                state.deviceOptedOut -> if (de) "Gerät ausgenommen" else "Device opted out"
                state.active -> if (de) "Fokus aktiv" else "Focus active"
                state.enabled -> if (de) "Zeitplan bereit (${state.weekdayWindowLabel})" else "Schedule armed (${state.weekdayWindowLabel})"
                else -> if (de) "Aus (Opt-In)" else "Off (opt-in)"
            }
        }
        val mainGroup = SettingsCardGroup(
            id = "focus_main",
            title = if (de) "Fokus & Nicht stören" else "Focus & Do Not Disturb",
            entries = listOf(
                SettingsEntry.StatusPill(
                    id = "focus_status",
                    title = if (de) "Status" else "Status",
                    summary = summary,
                    statusLabel = when {
                        state.active -> if (de) "Aktiv" else "On"
                        state.enabled -> if (de) "Bereit" else "Armed"
                        else -> if (de) "Aus" else "Off"
                    },
                    tone = if (state.active) SettingsTone.PURPLE else if (state.enabled) SettingsTone.SUCCESS else SettingsTone.DEFAULT,
                    iconKey = "notifications",
                ),
                SettingsEntry.Toggle(
                    id = "focus_enabled",
                    title = if (de) "Fokus-Zeitplan aktivieren" else "Enable Focus schedule",
                    summaryOn = if (de) "Synchronisiert über alle verbundenen Geräte" else "Synced across connected devices",
                    summaryOff = if (de) "Opt-In: standardmäßig deaktiviert" else "Opt-in: disabled by default",
                    iconKey = "notifications",
                    iconTint = SettingsTone.PURPLE,
                    checked = state.enabled,
                    onCheckedChange = callbacks.onEnabledChange,
                ),
                SettingsEntry.SingleChoice(
                    id = "focus_mode",
                    title = if (de) "Standard-Modus" else "Default mode",
                    iconKey = "tune",
                    iconTint = SettingsTone.INFO,
                    selectedId = state.focusMode,
                    options = listOf(
                        SettingsChoiceOption("dnd", if (de) "Nicht stören" else "Do Not Disturb"),
                        SettingsChoiceOption("sleep", if (de) "Schlaf" else "Sleep"),
                        SettingsChoiceOption("cinema", if (de) "Kino" else "Cinema"),
                        SettingsChoiceOption("work", if (de) "Arbeit" else "Work"),
                    ),
                    onSelect = callbacks.onFocusModeSelect,
                ),
                SettingsEntry.Action(id = "focus_on_1h", title = if (de) "1 Std. Fokus starten" else "Focus for 1 hour", iconKey = "bolt", iconTint = SettingsTone.PURPLE, onClick = { callbacks.onQuickOverride("on_1h") }),
                SettingsEntry.Action(id = "focus_pause_30m", title = if (de) "30 Min. pausieren" else "Pause for 30 min", iconKey = "notifications", iconTint = SettingsTone.AMBER, onClick = { callbacks.onQuickOverride("pause_30m") }),
            ),
        )

        val scheduleGroup = SettingsCardGroup(
            id = "focus_schedule",
            title = if (de) "Zeitplan & Feiertage" else "Schedule & holidays",
            entries = listOf(
                SettingsEntry.StatusPill(
                    id = "focus_windows",
                    title = if (de) "Ruhefenster" else "Quiet windows",
                    summary = if (de) "So–Do ${state.weekdayWindowLabel} · Fr–Sa/Vorabend ${state.weekendWindowLabel}" else "Sun–Thu ${state.weekdayWindowLabel} · Fri–Sat/Holiday eve ${state.weekendWindowLabel}",
                    statusLabel = state.holidayRegion,
                    tone = SettingsTone.INFO,
                    iconKey = "list",
                ),
                SettingsEntry.SingleChoice(
                    id = "focus_holiday_region",
                    title = if (de) "Feiertagsregion" else "Holiday region",
                    iconKey = "home",
                    iconTint = SettingsTone.TEAL,
                    selectedId = state.holidayRegion,
                    options = REGION_OPTIONS,
                    onSelect = callbacks.onHolidayRegionSelect,
                ),
                SettingsEntry.Toggle(
                    id = "focus_ha_holidays",
                    title = if (de) "Home Assistant Feiertage nutzen" else "Use Home Assistant holidays",
                    checked = state.useHaHolidays,
                    onCheckedChange = callbacks.onUseHaHolidaysChange,
                ),
                SettingsEntry.SliderStep(
                    id = "focus_wind_down",
                    title = if (de) "Wind-Down Vorlauf" else "Wind-down lead time",
                    value = state.windDownMinutes.toFloat(),
                    valueRange = 0f..90f,
                    steps = 8,
                    valueFormatter = { "${it.toInt()} min" },
                    onValueChange = { callbacks.onWindDownMinutesChange(it.toInt()) },
                ),
            ),
        )

        val calmGroup = SettingsCardGroup(
            id = "focus_calm_os",
            title = if (de) "Calm Home, Digest & OS-Sync" else "Calm Home, summary & OS sync",
            entries = listOf(
                SettingsEntry.SingleChoice(
                    id = "focus_android_filter",
                    title = if (de) "Android DND-Filter" else "Android DND filter",
                    selectedId = state.androidFilterMode,
                    options = listOf(
                        SettingsChoiceOption("priority", if (de) "Nur Priorität" else "Priority only"),
                        SettingsChoiceOption("alarms", if (de) "Nur Wecker" else "Alarms only"),
                        SettingsChoiceOption("none", if (de) "Totale Stille" else "Total silence"),
                    ),
                    onSelect = callbacks.onAndroidFilterModeSelect,
                ),
                SettingsEntry.Toggle(id = "focus_sync_os", title = if (de) "OS-DND synchronisieren" else "Sync OS Do Not Disturb", checked = state.syncOsDnd, onCheckedChange = callbacks.onSyncOsDndChange),
                SettingsEntry.Toggle(id = "focus_bidir_os", title = if (de) "Bidirektionaler OS-Sync" else "Bidirectional OS sync", checked = state.bidirectionalOsSync, onCheckedChange = callbacks.onBidirectionalOsSyncChange),
                SettingsEntry.Toggle(id = "focus_calm_home", title = if (de) "Calm Home (Atempause)" else "Calm Home mindful pause", checked = state.calmHomeEnabled, onCheckedChange = callbacks.onCalmHomeEnabledChange),
                SettingsEntry.Toggle(id = "focus_visual_calm", title = if (de) "Ruhige Farbtönung" else "Visual calm tint", checked = state.visualCalmTintEnabled, onCheckedChange = callbacks.onVisualCalmTintEnabledChange),
                SettingsEntry.Toggle(id = "focus_suppress_wb", title = if (de) "Wellbeing-Hinweise pausieren" else "Suppress wellbeing prompts", checked = state.suppressWellbeingDuringDnd, onCheckedChange = callbacks.onSuppressWellbeingChange),
                SettingsEntry.Toggle(id = "focus_pause_shorts", title = if (de) "Shorts-Limit in DND pausieren" else "Pause Shorts limit in DND", checked = state.pauseShortsDuringDnd, onCheckedChange = callbacks.onPauseShortsChange),
                SettingsEntry.Toggle(id = "focus_repeat_urgency", title = if (de) "Wiederholte Alarme durchlassen" else "Repeat-urgency breakthrough", checked = state.repeatUrgencyBreakthrough, onCheckedChange = callbacks.onRepeatUrgencyChange),
                SettingsEntry.Toggle(id = "focus_summary", title = if (de) "Geplante Übersicht (${state.scheduledSummaryLabel})" else "Scheduled summary (${state.scheduledSummaryLabel})", checked = state.scheduledSummaryEnabled, onCheckedChange = callbacks.onScheduledSummaryChange),
                SettingsEntry.Toggle(id = "focus_comms_hint", title = if (de) "Fokus-Status in Chats teilen" else "Share focus status in comms", checked = state.shareFocusStatusInComms, onCheckedChange = callbacks.onShareFocusStatusChange),
                SettingsEntry.Toggle(id = "focus_opt_out", title = if (de) "Dieses Gerät ausnehmen" else "Opt out this device", checked = state.deviceOptedOut, onCheckedChange = callbacks.onDeviceOptOutChange),
            ),
        )

        return SettingsEntry.SubPage(
            id = "focus_dnd_calm",
            title = if (de) "Fokus & Ruhezeiten" else "Focus & DND",
            summary = summary,
            iconKey = "notifications",
            iconTint = SettingsTone.PURPLE,
            badge = if (state.active) SettingsBadge(if (de) "Aktiv" else "Active", SettingsTone.PURPLE) else null,
            groups = listOf(mainGroup, scheduleGroup, calmGroup),
            keywords = listOf("focus", "dnd", "ruhe", "stören", "quiet", "holiday", "feiertag", "calm", "digest", "summary", "wind-down"),
        )
    }
}
