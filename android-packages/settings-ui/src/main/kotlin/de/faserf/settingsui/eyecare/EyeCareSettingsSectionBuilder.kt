// SPDX-License-Identifier: MIT
package de.faserf.settingsui.eyecare

import de.faserf.settingsui.SettingsBadge
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsTone

data class EyeCareSettingsUiState(
    val enabled: Boolean = false,
    val preset: String = "off",
    val deviceScope: String = "shared",
    val profile: String = "circadian_3stage",
    val scheduleMode: String = "ha_sun",
    val eveningKelvin: Int = 3800,
    val nightKelvin: Int = 3000,
    val nightDimPct: Int = 12,
    val transitionMinutes: Int = 20,
    val cinemaPaused: Boolean = false,
    val breakRemindersEnabled: Boolean = false,
    val eyeCareReminderEnabled: Boolean = false,
    val eyeCareIntervalMin: Int = 30,
    val standUpEnabled: Boolean = false,
    val standUpIntervalMin: Int = 60,
    val hydrationEnabled: Boolean = false,
    val hydrationIntervalMin: Int = 90,
    val snoozeMinutes: Int = 15,
    val dailyCap: Int = 4,
    val escalateOptIn: Boolean = false,
    val dot202020Enabled: Boolean = false,
    val windDownEnabled: Boolean = false,
    val readingComfortEnabled: Boolean = false,
    val suppressCinema: Boolean = true,
    val suppressDnd: Boolean = true,
    val shortsDailyLimitEnabled: Boolean = false,
    val shortsDailyLimitMin: Int = 30,
    val autoBiasLightEnabled: Boolean = false,
    val biasKelvin: Int = 2700,
    val biasBrightnessPct: Int = 15,
    val pgVectorEnrichmentEnabled: Boolean = false,
    val todayScreenMinutes: Int = 0,
    val todaySummaryText: String = "",
    val activeDriverSummary: String = "",
    val permissionHint: String = "",
    val activeSnoozes: List<Pair<String, String>> = emptyList(),
    val german: Boolean = true,
)

data class EyeCareSettingsCallbacks(
    val onEnabledChange: (Boolean) -> Unit = {},
    val onPresetSelect: (String) -> Unit = {},
    val onDeviceScopeSelect: (String) -> Unit = {},
    val onEnableCalmDefaults: () -> Unit = {},
    val onProfileSelect: (String) -> Unit = {},
    val onScheduleModeSelect: (String) -> Unit = {},
    val onEveningKelvinChange: (Int) -> Unit = {},
    val onNightKelvinChange: (Int) -> Unit = {},
    val onNightDimPctChange: (Int) -> Unit = {},
    val onTransitionMinChange: (Int) -> Unit = {},
    val onToggleCinemaPause2h: () -> Unit = {},
    val onBreakRemindersChange: (Boolean) -> Unit = {},
    val onEyeCareReminderChange: (Boolean) -> Unit = {},
    val onStandUpChange: (Boolean) -> Unit = {},
    val onHydrationChange: (Boolean) -> Unit = {},
    val onSnoozeMinutesChange: (Int) -> Unit = {},
    val onDailyCapChange: (Int) -> Unit = {},
    val onEscalateOptInChange: (Boolean) -> Unit = {},
    val onDot202020Change: (Boolean) -> Unit = {},
    val onWindDownChange: (Boolean) -> Unit = {},
    val onReadingComfortChange: (Boolean) -> Unit = {},
    val onSuppressCinemaChange: (Boolean) -> Unit = {},
    val onSuppressDndChange: (Boolean) -> Unit = {},
    val onShortsLimitToggle: (Boolean) -> Unit = {},
    val onAutoBiasLightChange: (Boolean) -> Unit = {},
    val onPgVectorEnrichmentChange: (Boolean) -> Unit = {},
    val onOpenFocusDnd: () -> Unit = {},
    val onResetAnalytics: () -> Unit = {},
    val onClearSnooze: (String) -> Unit = {},
    val onClearAllSnoozes: () -> Unit = {},
)

/**
 * Reusable declarative Eye-Care & Wellbeing hub subpage for Phone and Android TV.
 * Consumed from `:settings-ui` so every app exposes uniform Hub-synced controls.
 */
object EyeCareSettingsSectionBuilder {
    fun buildSubPage(
        state: EyeCareSettingsUiState,
        callbacks: EyeCareSettingsCallbacks,
    ): SettingsEntry.SubPage {
        val de = state.german
        val statusSummary = state.activeDriverSummary.ifBlank {
            when {
                state.cinemaPaused -> if (de) "2h Kino-Pause aktiv" else "2h cinema pause active"
                state.enabled -> if (de) "Aktiv · Zirkadianer Schutz" else "Active · Circadian protection"
                else -> if (de) "Aus (Opt-In)" else "Off (opt-in)"
            }
        }
        val mainEntries = buildList {
            if (!state.enabled && !state.breakRemindersEnabled) {
                add(
                    SettingsEntry.Action(
                        id = "ec_calm_defaults",
                        title = if (de) "Ruhige Standards aktivieren (1 Klick)" else "Enable calm defaults (1 tap)",
                        summary = if (de) "Sanfte Abendwärme (3800K->3000K), ruhige Pausen, kein Generve" else "Gentle evening warmth (3800K->3000K), calm breaks, zero nagging",
                        iconKey = "display",
                        iconTint = SettingsTone.SUCCESS,
                        badge = SettingsBadge(if (de) "Empfohlen" else "Recommended", SettingsTone.SUCCESS),
                        onClick = callbacks.onEnableCalmDefaults,
                    ),
                )
            }
            add(
                SettingsEntry.StatusPill(
                    id = "ec_status",
                    title = if (de) "Status" else "Status",
                    summary = listOf(statusSummary, state.permissionHint).filter { it.isNotBlank() }.joinToString(" · "),
                    statusLabel = when {
                        state.cinemaPaused -> if (de) "Kino" else "Cinema"
                        state.enabled -> if (de) "Aktiv" else "On"
                        else -> if (de) "Aus" else "Off"
                    },
                    tone = when {
                        state.cinemaPaused -> SettingsTone.AMBER
                        state.enabled -> SettingsTone.SUCCESS
                        else -> SettingsTone.DEFAULT
                    },
                    iconKey = "display",
                ),
            )
            add(
                SettingsEntry.SingleChoice(
                    id = "ec_preset",
                    title = if (de) "Wellbeing-Profil" else "Wellbeing preset",
                    iconKey = "screensaver",
                    iconTint = SettingsTone.PRIMARY,
                    selectedId = state.preset,
                    options = listOf(
                        SettingsChoiceOption("off", if (de) "Aus" else "Off"),
                        SettingsChoiceOption("relaxed", if (de) "Entspannt (Ruhig)" else "Relaxed (Calm)"),
                        SettingsChoiceOption("balanced", if (de) "Ausgewogen" else "Balanced"),
                        SettingsChoiceOption("strict", if (de) "Strikt" else "Strict"),
                        SettingsChoiceOption("custom", if (de) "Individuell" else "Custom"),
                    ),
                    onSelect = callbacks.onPresetSelect,
                ),
            )
            add(
                SettingsEntry.SingleChoice(
                    id = "ec_scope",
                    title = if (de) "Geltungsbereich" else "Device scope",
                    summary = if (de) "Gemeinsam für alle Geräte oder nur dieses Gerät" else "Shared across all devices or override this device",
                    iconKey = "sync",
                    iconTint = SettingsTone.INFO,
                    selectedId = state.deviceScope,
                    options = listOf(
                        SettingsChoiceOption("shared", if (de) "Alle Geräte" else "Shared"),
                        SettingsChoiceOption("device", if (de) "Dieses Gerät" else "This device"),
                    ),
                    onSelect = callbacks.onDeviceScopeSelect,
                ),
            )
        }
        val mainGroup = SettingsCardGroup(
            id = "ec_main",
            title = if (de) "Übersicht & Profil" else "Overview & preset",
            entries = mainEntries,
        )

        val circadianGroup = SettingsCardGroup(
            id = "ec_circadian",
            title = if (de) "Blaulichtfilter & Kino-Pause" else "Blue-light filter & cinema pause",
            entries = listOf(
                SettingsEntry.Toggle(
                    id = "ec_enabled",
                    title = if (de) "Augenschutz & Blaulichtfilter" else "Eye care & blue-light filter",
                    summaryOn = if (de) "OS-Nativ zuerst (Night Display / Shizuku Matrix), sonst Overlay" else "OS-native first (Night Display / Shizuku matrix), else overlay",
                    summaryOff = if (de) "Opt-In: standardmäßig deaktiviert" else "Opt-in: disabled by default",
                    iconKey = "display",
                    iconTint = SettingsTone.AMBER,
                    checked = state.enabled,
                    onCheckedChange = callbacks.onEnabledChange,
                ),
                SettingsEntry.SingleChoice(
                    id = "ec_schedule_mode",
                    title = if (de) "Zeitplan-Quelle" else "Schedule source",
                    iconKey = "home",
                    iconTint = SettingsTone.AMBER,
                    selectedId = state.scheduleMode,
                    options = listOf(
                        SettingsChoiceOption("ha_sun", if (de) "Home Assistant Sonne" else "Home Assistant Sun"),
                        SettingsChoiceOption("manual", if (de) "Manuelle Zeiten" else "Manual times"),
                    ),
                    onSelect = callbacks.onScheduleModeSelect,
                ),
                SettingsEntry.SingleChoice(
                    id = "ec_profile",
                    title = if (de) "Zirkadiane Kurve" else "Circadian curve",
                    iconKey = "screensaver",
                    iconTint = SettingsTone.PURPLE,
                    selectedId = state.profile,
                    options = listOf(
                        SettingsChoiceOption("circadian_3stage", if (de) "3-Stufen Abendkurve" else "3-stage evening curve"),
                        SettingsChoiceOption("fixed_evening", if (de) "Konstante Abendwärme" else "Fixed evening warmth"),
                        SettingsChoiceOption("all_day_mild", if (de) "Ganztägig mild" else "All-day mild"),
                        SettingsChoiceOption("custom", if (de) "Individuell" else "Custom"),
                    ),
                    onSelect = callbacks.onProfileSelect,
                ),
                SettingsEntry.SliderStep(
                    id = "ec_evening_kelvin",
                    title = if (de) "Abend-Farbtemperatur" else "Evening color temperature",
                    value = state.eveningKelvin.toFloat(),
                    valueRange = 1800f..6500f,
                    valueFormatter = { v -> "${v.toInt()}K" },
                    onValueChange = { v -> callbacks.onEveningKelvinChange((v / 100f).toInt() * 100) },
                ),
                SettingsEntry.SliderStep(
                    id = "ec_night_kelvin",
                    title = if (de) "Nacht-Farbtemperatur" else "Night color temperature",
                    value = state.nightKelvin.toFloat(),
                    valueRange = 1800f..6500f,
                    valueFormatter = { v -> "${v.toInt()}K" },
                    onValueChange = { v -> callbacks.onNightKelvinChange((v / 100f).toInt() * 100) },
                ),
                SettingsEntry.SliderStep(
                    id = "ec_night_dim",
                    title = if (de) "Nacht Extra-Dim" else "Night extra dim",
                    value = state.nightDimPct.toFloat(),
                    valueRange = 0f..55f,
                    valueFormatter = { v -> "${v.toInt()}%" },
                    onValueChange = { v -> callbacks.onNightDimPctChange(v.toInt()) },
                ),
                SettingsEntry.SliderStep(
                    id = "ec_transition_min",
                    title = if (de) "Übergangsdauer" else "Transition duration",
                    value = state.transitionMinutes.toFloat(),
                    valueRange = 0f..60f,
                    valueFormatter = { v -> "${v.toInt()}m" },
                    onValueChange = { v -> callbacks.onTransitionMinChange(v.toInt()) },
                ),
                SettingsEntry.Toggle(
                    id = "ec_wind_down",
                    title = if (de) "Late-Night Wind-Down" else "Late-night wind-down",
                    summary = if (de) "Sanfte Entsättigung / Graustufen spät abends" else "Gentle desaturation / grayscale late at night",
                    iconKey = "screensaver",
                    iconTint = SettingsTone.PURPLE,
                    checked = state.windDownEnabled,
                    onCheckedChange = callbacks.onWindDownChange,
                ),
                SettingsEntry.Toggle(
                    id = "ec_reading",
                    title = if (de) "Abend-Lesekomfort" else "Evening reading comfort",
                    summary = if (de) "+10% Schriftgröße abends" else "+10% text scale at night",
                    iconKey = "text",
                    iconTint = SettingsTone.INFO,
                    checked = state.readingComfortEnabled,
                    onCheckedChange = callbacks.onReadingComfortChange,
                ),
                SettingsEntry.Action(
                    id = "ec_cinema_pause",
                    title = if (state.cinemaPaused) {
                        if (de) "Kino-Pause beenden" else "End cinema pause"
                    } else {
                        if (de) "2h Kino-Pause (HDR / Originalfarben)" else "2h cinema pause (HDR / true colors)"
                    },
                    summary = if (de) "Synchronisiert über alle Geräte" else "Synced across all devices",
                    iconKey = "tv",
                    iconTint = SettingsTone.AMBER,
                    badge = if (state.cinemaPaused) SettingsBadge(if (de) "Aktiv" else "Active", SettingsTone.AMBER) else null,
                    onClick = callbacks.onToggleCinemaPause2h,
                ),
            ),
        )

        val groups = buildList {
            add(mainGroup)
            add(circadianGroup)
            add(EyeCareSettingsGroups.buildRemindersGroup(state, callbacks, de))
            addAll(EyeCareSettingsGroups.buildEcosystemAndStatsGroups(state, callbacks, de))
        }
        return SettingsEntry.SubPage(
            id = "eye_care_wellness",
            title = if (de) "Augenschutz & Wellbeing" else "Eye Care & Wellbeing",
            summary = statusSummary,
            iconKey = "display",
            iconTint = SettingsTone.AMBER,
            badge = if (state.enabled) {
                SettingsBadge(if (state.cinemaPaused) "Kino" else "Aktiv", if (state.cinemaPaused) SettingsTone.AMBER else SettingsTone.SUCCESS)
            } else null,
            groups = groups,
            keywords = listOf("eye", "wellbeing", "blue", "bluelight", "blaulicht", "night", "break", "pause", "shorts", "bias", "snooze", "pgvector", "analytics"),
        )
    }
}
