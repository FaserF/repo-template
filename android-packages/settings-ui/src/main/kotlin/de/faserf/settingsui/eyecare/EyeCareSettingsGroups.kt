// SPDX-License-Identifier: MIT
package de.faserf.settingsui.eyecare

import de.faserf.settingsui.SettingsBadge
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsTone

internal object EyeCareSettingsGroups {
    fun buildRemindersGroup(state: EyeCareSettingsUiState, cb: EyeCareSettingsCallbacks, de: Boolean): SettingsCardGroup =
        SettingsCardGroup(
            id = "ec_reminders",
            title = if (de) "Erinnerungen & Anti-Nerv-Schutz" else "Reminders & calm limits",
            entries = buildList {
                add(
                    SettingsEntry.Toggle(
                        id = "ec_breaks",
                        title = if (de) "Dezente Pausen-Erinnerungen" else "Gentle break reminders",
                        summary = if (de) "Standardmäßig ruhig (native Benachrichtigung, natürliche Pausen)" else "Calm by default (native notification, natural breaks)",
                        iconKey = "notifications",
                        iconTint = SettingsTone.TEAL,
                        checked = state.breakRemindersEnabled,
                        onCheckedChange = cb.onBreakRemindersChange,
                    ),
                )
                add(
                    SettingsEntry.Toggle(
                        id = "ec_rem_eye",
                        title = if (de) "20-20-20 Augenpause (${state.eyeCareIntervalMin} Min.)" else "20-20-20 eye break (${state.eyeCareIntervalMin}m)",
                        iconKey = "display",
                        iconTint = SettingsTone.AMBER,
                        checked = state.eyeCareReminderEnabled,
                        onCheckedChange = cb.onEyeCareReminderChange,
                    ),
                )
                add(
                    SettingsEntry.Toggle(
                        id = "ec_rem_stand",
                        title = if (de) "Aufstehen & Haltung (${state.standUpIntervalMin} Min.)" else "Stand up & posture (${state.standUpIntervalMin}m)",
                        iconKey = "notifications",
                        iconTint = SettingsTone.TEAL,
                        checked = state.standUpEnabled,
                        onCheckedChange = cb.onStandUpChange,
                    ),
                )
                add(
                    SettingsEntry.Toggle(
                        id = "ec_rem_hydration",
                        title = if (de) "Wasser & Dehnen (${state.hydrationIntervalMin} Min.)" else "Hydration & stretch (${state.hydrationIntervalMin}m)",
                        iconKey = "notifications",
                        iconTint = SettingsTone.INFO,
                        checked = state.hydrationEnabled,
                        onCheckedChange = cb.onHydrationChange,
                    ),
                )
                add(
                    SettingsEntry.SingleChoice(
                        id = "ec_snooze_min",
                        title = if (de) "Standard-Schlummerdauer" else "Default snooze duration",
                        iconKey = "notifications",
                        iconTint = SettingsTone.INFO,
                        selectedId = state.snoozeMinutes.toString(),
                        options = listOf("5", "10", "15", "30").map { m ->
                            SettingsChoiceOption(m, if (de) "$m Minuten" else "$m minutes")
                        },
                        onSelect = { id -> id.toIntOrNull()?.let(cb.onSnoozeMinutesChange) },
                    ),
                )
                add(
                    SettingsEntry.SliderStep(
                        id = "ec_daily_cap",
                        title = if (de) "Tageslimit Erinnerungen" else "Daily reminder cap",
                        summary = if (state.dailyCap == 0) (if (de) "Unbegrenzt" else "Unlimited") else "${state.dailyCap}/day",
                        value = state.dailyCap.toFloat(),
                        valueRange = 0f..12f,
                        steps = 11,
                        valueFormatter = { v -> if (v.toInt() == 0) (if (de) "Aus" else "Off") else "${v.toInt()}" },
                        onValueChange = { v -> cb.onDailyCapChange(v.toInt()) },
                    ),
                )
                add(
                    SettingsEntry.Toggle(
                        id = "ec_escalate_opt_in",
                        title = if (de) "Strenge Eskalation (Opt-In)" else "Firm escalation (opt-in)",
                        summary = if (de) "Aus = immer sanft & ohne blockierende Overlays" else "Off = always calm, zero blocking overlays",
                        iconKey = "notifications",
                        iconTint = SettingsTone.AMBER,
                        checked = state.escalateOptIn,
                        onCheckedChange = cb.onEscalateOptInChange,
                    ),
                )
                add(
                    SettingsEntry.Toggle(
                        id = "ec_202020",
                        title = if (de) "20-20-20 Randpunkt (nur TV)" else "20-20-20 edge dot (TV only)",
                        summary = if (de) "Wortloser 6dp Punkt oben rechts alle 20 Min. (4s)" else "Wordless 6dp corner dot every 20m (4s)",
                        iconKey = "display",
                        iconTint = SettingsTone.AMBER,
                        visibleOn = setOf(SettingsFormFactor.TV),
                        checked = state.dot202020Enabled,
                        onCheckedChange = cb.onDot202020Change,
                    ),
                )
            },
        )

    fun buildEcosystemAndStatsGroups(
        state: EyeCareSettingsUiState,
        cb: EyeCareSettingsCallbacks,
        de: Boolean,
    ): List<SettingsCardGroup> {
        val ecoGroup = SettingsCardGroup(
            id = "ec_ecosystem",
            title = if (de) "Shorts, Fokus & Home Assistant" else "Shorts, Focus & Home Assistant",
            entries = listOf(
                SettingsEntry.Toggle(
                    id = "ec_shorts_limit",
                    title = if (de) "Shorts Tageslimit (${state.shortsDailyLimitMin} Min.)" else "Shorts daily limit (${state.shortsDailyLimitMin}m)",
                    summary = if (de) "Synchronisiert bidirektional mit Hub & Shorts-Tab" else "Synced bidirectionally with Hub & Shorts tab",
                    iconKey = "tv",
                    iconTint = SettingsTone.PURPLE,
                    checked = state.shortsDailyLimitEnabled,
                    onCheckedChange = cb.onShortsLimitToggle,
                ),
                SettingsEntry.Toggle(
                    id = "ec_suppress_cinema",
                    title = if (de) "Bei Kino / HDR / Vollbild pausieren" else "Pause during cinema / HDR / fullscreen",
                    iconKey = "tv",
                    iconTint = SettingsTone.AMBER,
                    checked = state.suppressCinema,
                    onCheckedChange = cb.onSuppressCinemaChange,
                ),
                SettingsEntry.Toggle(
                    id = "ec_suppress_dnd",
                    title = if (de) "Bei Fokus / DND pausieren" else "Pause during Focus / DND",
                    iconKey = "notifications",
                    iconTint = SettingsTone.PURPLE,
                    checked = state.suppressDnd,
                    onCheckedChange = cb.onSuppressDndChange,
                ),
                SettingsEntry.Toggle(
                    id = "ec_bias_light",
                    title = if (de) "Automatisches TV-Bias-Licht (HA)" else "Automatic TV bias light (HA)",
                    summary = if (de) "Im dunklen Raum warmes ${state.biasKelvin}K/${state.biasBrightnessPct}% Hintergrundlicht mit Restore" else "Warm ${state.biasKelvin}K/${state.biasBrightnessPct}% backlight in dark rooms with restore",
                    iconKey = "home",
                    iconTint = SettingsTone.AMBER,
                    visibleOn = setOf(SettingsFormFactor.TV),
                    checked = state.autoBiasLightEnabled,
                    onCheckedChange = cb.onAutoBiasLightChange,
                ),
                SettingsEntry.Toggle(
                    id = "ec_pgvector",
                    title = if (de) "Closed-Loop Lernkurve (PG18)" else "Closed-loop learning (PG18)",
                    summary = if (de) "Nur destillierte Routinen & Pausen-Signale für Hermes RAG" else "Only distilled routines & break signals for Hermes RAG",
                    iconKey = "sync",
                    iconTint = SettingsTone.PRIMARY,
                    checked = state.pgVectorEnrichmentEnabled,
                    onCheckedChange = cb.onPgVectorEnrichmentChange,
                ),
                SettingsEntry.Action(
                    id = "ec_open_dnd",
                    title = if (de) "Fokus & Nicht stören öffnen" else "Open Focus & Do Not Disturb",
                    iconKey = "notifications",
                    iconTint = SettingsTone.PURPLE,
                    onClick = cb.onOpenFocusDnd,
                ),
            ),
        )

        val statsGroup = SettingsCardGroup(
            id = "ec_analytics",
            title = if (de) "Bildschirmzeit & Pausen (Lokal, 30 Tage)" else "Screen time & breaks (Local, 30 days)",
            entries = listOf(
                SettingsEntry.StatusPill(
                    id = "ec_stats_today",
                    title = if (de) "Heute gesamt" else "Today total",
                    summary = state.todaySummaryText.ifBlank {
                        if (de) "Noch keine Daten synchronisiert" else "No data synced yet"
                    },
                    statusLabel = "${state.todayScreenMinutes}m",
                    tone = SettingsTone.INFO,
                    iconKey = "sync",
                ),
                SettingsEntry.Action(
                    id = "ec_stats_reset",
                    title = if (de) "30-Tage-Statistik zurücksetzen" else "Reset 30-day statistics",
                    summary = if (de) "Löscht nur lokale Bildschirmzeit-Zusammenfassungen auf dem Hub" else "Clears local screen-time summaries on the Hub only",
                    iconKey = "sync",
                    iconTint = SettingsTone.AMBER,
                    onClick = cb.onResetAnalytics,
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
                            onClick = { cb.onClearSnooze(topic) },
                        ),
                    )
                }
                add(
                    SettingsEntry.Action(
                        id = "ec_unmute_all",
                        title = if (de) "Alle Stummschaltungen aufheben" else "Clear all alert mutes",
                        iconKey = "sync",
                        iconTint = SettingsTone.PRIMARY,
                        onClick = cb.onClearAllSnoozes,
                    ),
                )
            }
        }
        val snoozeGroup = SettingsCardGroup(
            id = "ec_snoozes",
            title = if (de) "Ignorierte Alert-Kategorien" else "Muted alert categories",
            entries = snoozeEntries,
        )
        return listOf(ecoGroup, statsGroup, snoozeGroup)
    }
}
