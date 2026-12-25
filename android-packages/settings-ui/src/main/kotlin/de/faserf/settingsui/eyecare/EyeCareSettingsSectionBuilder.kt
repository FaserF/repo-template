// SPDX-License-Identifier: MIT
package de.faserf.settingsui.eyecare

import de.faserf.settingsui.SettingsBadge
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsTone

data class EyeCareSettingsUiState(
    val enabled: Boolean = false,
    val profile: String = "circadian_3stage",
    val cinemaPaused: Boolean = false,
    val breakRemindersEnabled: Boolean = false,
    val dot202020Enabled: Boolean = false,
    val windDownEnabled: Boolean = false,
    val readingComfortEnabled: Boolean = false,
    val autoBiasLightEnabled: Boolean = false,
    val pgVectorEnrichmentEnabled: Boolean = false,
    val activeDriverSummary: String = "",
    val activeSnoozes: List<Pair<String, String>> = emptyList(),
    val german: Boolean = true,
)

data class EyeCareSettingsCallbacks(
    val onEnabledChange: (Boolean) -> Unit = {},
    val onProfileSelect: (String) -> Unit = {},
    val onToggleCinemaPause2h: () -> Unit = {},
    val onBreakRemindersChange: (Boolean) -> Unit = {},
    val onDot202020Change: (Boolean) -> Unit = {},
    val onWindDownChange: (Boolean) -> Unit = {},
    val onReadingComfortChange: (Boolean) -> Unit = {},
    val onAutoBiasLightChange: (Boolean) -> Unit = {},
    val onPgVectorEnrichmentChange: (Boolean) -> Unit = {},
    val onClearSnooze: (String) -> Unit = {},
    val onClearAllSnoozes: () -> Unit = {},
)

/**
 * Reusable declarative Eye-Care & Mindful-Break settings subpage for Phone and Android TV.
 * Consumed from `:settings-ui` so every app in the ecosystem exposes uniform controls.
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
        val mainGroup = SettingsCardGroup(
            id = "ec_main",
            title = if (de) "Blaulichtfilter & Kino-Pause" else "Blue-light filter & cinema pause",
            entries = listOf(
                SettingsEntry.StatusPill(
                    id = "ec_status",
                    title = if (de) "Status" else "Status",
                    summary = statusSummary,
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
                SettingsEntry.Toggle(
                    id = "ec_enabled",
                    title = if (de) "Augenschutz & Blaulichtfilter" else "Eye care & blue-light filter",
                    summaryOn = if (de) "TV per Overlay, Pixel per Hardware Night-Display" else "TV overlay, phone native Night Display",
                    summaryOff = if (de) "Opt-In: standardmäßig deaktiviert" else "Opt-in: disabled by default",
                    iconKey = "display",
                    iconTint = SettingsTone.AMBER,
                    checked = state.enabled,
                    onCheckedChange = callbacks.onEnabledChange,
                ),
                SettingsEntry.SingleChoice(
                    id = "ec_profile",
                    title = if (de) "Zirkadiane Kurve" else "Circadian curve",
                    iconKey = "screensaver",
                    iconTint = SettingsTone.PURPLE,
                    selectedId = state.profile,
                    options = listOf(
                        SettingsChoiceOption(
                            "circadian_3stage",
                            if (de) "3-Stufen Abendkurve" else "3-stage evening curve",
                            if (de) "3800K -> 3000K + Dim -> 2400K" else "3800K -> 3000K + dim -> 2400K",
                        ),
                        SettingsChoiceOption(
                            "fixed_evening",
                            if (de) "Konstante Abendwärme" else "Fixed evening warmth",
                            if (de) "3200K ab 20:30 Uhr" else "3200K after 20:30",
                        ),
                        SettingsChoiceOption(
                            "all_day_mild",
                            if (de) "Ganztägig mild" else "All-day mild",
                            if (de) "Tags 5000K, abends gleitend wärmer" else "5000K day, warmer at night",
                        ),
                    ),
                    onSelect = callbacks.onProfileSelect,
                ),
                SettingsEntry.Action(
                    id = "ec_cinema_pause",
                    title = if (state.cinemaPaused) {
                        if (de) "Kino-Pause beenden" else "End cinema pause"
                    } else {
                        if (de) "2h Kino-Pause (HDR / Originalfarben)" else "2h cinema pause (HDR / true colors)"
                    },
                    summary = if (de) "Pausiert Filter vorübergehend und reaktiviert automatisch" else "Temporarily pauses filter and resumes automatically",
                    iconKey = "tv",
                    iconTint = SettingsTone.AMBER,
                    badge = if (state.cinemaPaused) SettingsBadge(if (de) "Aktiv" else "Active", SettingsTone.AMBER) else null,
                    onClick = callbacks.onToggleCinemaPause2h,
                ),
            ),
        )

        val habitsGroup = SettingsCardGroup(
            id = "ec_habits",
            title = if (de) "Pausen & Abend-Komfort" else "Breaks & evening comfort",
            entries = listOf(
                SettingsEntry.Toggle(
                    id = "ec_breaks",
                    title = if (de) "Dezente Pausen-Erinnerung" else "Gentle break reminders",
                    summary = if (de) "Handy 45 Min. · TV 90 Min. in natürlichen Pausen (max. 2/Abend)" else "Phone 45m · TV 90m at natural breaks (max 2/evening)",
                    iconKey = "notifications",
                    iconTint = SettingsTone.TEAL,
                    checked = state.breakRemindersEnabled,
                    onCheckedChange = callbacks.onBreakRemindersChange,
                ),
                SettingsEntry.Toggle(
                    id = "ec_202020",
                    title = if (de) "20-20-20 Randpunkt" else "20-20-20 edge dot",
                    summary = if (de) "Wortloser 6dp Punkt oben rechts alle 20 Min. (4s)" else "Wordless 6dp corner dot every 20m (4s)",
                    iconKey = "display",
                    iconTint = SettingsTone.AMBER,
                    checked = state.dot202020Enabled,
                    onCheckedChange = callbacks.onDot202020Change,
                ),
                SettingsEntry.Toggle(
                    id = "ec_wind_down",
                    title = if (de) "23:30 Late-Night Wind-Down" else "23:30 late-night wind-down",
                    summary = if (de) "Ab 23:30 Uhr 2400K + Entsättigung / Graustufen" else "After 23:30: 2400K + desaturation / grayscale",
                    iconKey = "screensaver",
                    iconTint = SettingsTone.PURPLE,
                    checked = state.windDownEnabled,
                    onCheckedChange = callbacks.onWindDownChange,
                ),
                SettingsEntry.Toggle(
                    id = "ec_reading",
                    title = if (de) "Abend-Lesekomfort" else "Evening reading comfort",
                    summary = if (de) "+10% Schriftgröße & ruhigere Rotation ab 21:30 Uhr" else "+10% text scale & calmer rotation after 21:30",
                    iconKey = "text",
                    iconTint = SettingsTone.INFO,
                    checked = state.readingComfortEnabled,
                    onCheckedChange = callbacks.onReadingComfortChange,
                ),
                SettingsEntry.Toggle(
                    id = "ec_bias_light",
                    title = if (de) "Automatisches TV-Bias-Licht (HA)" else "Automatic TV bias light (HA)",
                    summary = if (de) "Im dunklen Raum warmes 2700K/15% Hintergrundlicht mit Restore" else "Warm 2700K/15% backlight in dark rooms with restore",
                    iconKey = "home",
                    iconTint = SettingsTone.AMBER,
                    visibleOn = setOf(SettingsFormFactor.TV),
                    checked = state.autoBiasLightEnabled,
                    onCheckedChange = callbacks.onAutoBiasLightChange,
                ),
                SettingsEntry.Toggle(
                    id = "ec_pgvector",
                    title = if (de) "Closed-Loop Lernkurve (PG18)" else "Closed-loop learning (PG18)",
                    summary = if (de) "Nur destillierte Routinen & Pausen-Signale für Hermes RAG" else "Only distilled routines & break signals for Hermes RAG",
                    iconKey = "sync",
                    iconTint = SettingsTone.PRIMARY,
                    checked = state.pgVectorEnrichmentEnabled,
                    onCheckedChange = callbacks.onPgVectorEnrichmentChange,
                ),
            ),
        )

        val snoozeEntries: List<SettingsEntry> = if (state.activeSnoozes.isEmpty()) {
            listOf(
                SettingsEntry.StatusPill(
                    id = "ec_snooze_empty",
                    title = if (de) "Aktive Stummschaltungen" else "Active alert mutes",
                    summary = if (de) "Keine Themen pausiert (Kritische Alerts sind nie betroffen)" else "No muted topics (critical alerts are never muted)",
                    statusLabel = if (de) "Keine" else "None",
                    tone = SettingsTone.DEFAULT,
                    iconKey = "notifications",
                ),
            )
        } else {
            buildList {
                state.activeSnoozes.forEach { (topic, untilLabel) ->
                    add(
                        SettingsEntry.Action(
                            id = "ec_unmute_$topic",
                            title = if (de) "Wieder aktivieren: $topic" else "Unmute: $topic",
                            summary = if (de) "Pausiert bis $untilLabel" else "Muted until $untilLabel",
                            iconKey = "notifications",
                            iconTint = SettingsTone.AMBER,
                            onClick = { callbacks.onClearSnooze(topic) },
                        ),
                    )
                }
                add(
                    SettingsEntry.Action(
                        id = "ec_unmute_all",
                        title = if (de) "Alle Stummschaltungen aufheben" else "Clear all alert mutes",
                        iconKey = "sync",
                        iconTint = SettingsTone.PRIMARY,
                        onClick = callbacks.onClearAllSnoozes,
                    ),
                )
            }
        }

        val snoozeGroup = SettingsCardGroup(
            id = "ec_snoozes",
            title = if (de) "Ignorierte Alert-Kategorien (Tag / 7 Tage)" else "Muted alert categories (Day / 7 days)",
            entries = snoozeEntries,
        )

        return SettingsEntry.SubPage(
            id = "eye_care_wellness",
            title = if (de) "Augenschutz & Pausen" else "Eye Care & Breaks",
            summary = statusSummary,
            iconKey = "display",
            iconTint = SettingsTone.AMBER,
            badge = if (state.enabled) SettingsBadge(if (state.cinemaPaused) "Kino" else "Aktiv", if (state.cinemaPaused) SettingsTone.AMBER else SettingsTone.SUCCESS) else null,
            groups = listOf(mainGroup, habitsGroup, snoozeGroup),
            keywords = listOf("eye", "blue", "bluelight", "blaulicht", "night", "break", "pause", "lüften", "bias", "snooze", "urlaub", "pgvector"),
        )
    }
}
