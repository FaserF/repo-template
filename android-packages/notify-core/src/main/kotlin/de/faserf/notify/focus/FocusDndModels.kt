// SPDX-License-Identifier: MIT
package de.faserf.notify.focus

import org.json.JSONArray
import org.json.JSONObject

enum class FocusMode(val wireId: String, val displayEn: String, val displayDe: String) {
    DND("dnd", "Do Not Disturb", "Nicht stören"),
    SLEEP("sleep", "Sleep", "Schlaf"),
    CINEMA("cinema", "Cinema", "Kino"),
    WORK("work", "Work", "Arbeit"),
    OFF("off", "Off", "Aus");

    companion object {
        fun fromWire(raw: String?): FocusMode =
            entries.firstOrNull { it.wireId.equals(raw?.trim(), ignoreCase = true) } ?: DND
    }
}

enum class AndroidDndFilterMode(val wireId: String) {
    PRIORITY("priority"),
    ALARMS("alarms"),
    NONE("none");

    companion object {
        fun fromWire(raw: String?): AndroidDndFilterMode =
            entries.firstOrNull { it.wireId.equals(raw?.trim(), ignoreCase = true) } ?: PRIORITY
    }
}

data class FocusDndConfig(
    val enabled: Boolean = false,
    val defaultFocusMode: FocusMode = FocusMode.DND,
    val weekdayStart: String = "22:30",
    val weekdayEnd: String = "07:00",
    val weekendStart: String = "23:59",
    val weekendEnd: String = "09:00",
    val holidayRegion: String = "DE-ALL",
    val useHaHolidays: Boolean = true,
    val timezone: String = "Europe/Berlin",
    val androidFilterMode: AndroidDndFilterMode = AndroidDndFilterMode.PRIORITY,
    val syncOsDnd: Boolean = true,
    val bidirectionalOsSync: Boolean = true,
    val windDownMinutes: Int = 30,
    val suppressWellbeingDuringDnd: Boolean = true,
    val pauseShortsDuringDnd: Boolean = false,
    val handoffQuietVolumeCapPct: Int = 25,
    val calmHomeEnabled: Boolean = true,
    val mindfulPauseSeconds: Int = 4,
    val mindfulPauseCooldownMin: Int = 15,
    val visualCalmTintEnabled: Boolean = true,
    val standbyChargingNightMode: Boolean = true,
    val repeatUrgencyBreakthrough: Boolean = true,
    val repeatUrgencyWindowSec: Int = 180,
    val scheduledSummaryEnabled: Boolean = false,
    val scheduledSummaryTimes: List<String> = listOf("20:00"),
    val shareFocusStatusInComms: Boolean = true,
    val bypassCategories: List<String> = listOf("security", "critical", "alarm", "call"),
    val bypassMinPriority: Int = 5,
    val optedOutDevices: Set<String> = emptySet(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("enabled", enabled)
        put("defaultFocusMode", defaultFocusMode.wireId)
        put("weekdayStart", weekdayStart)
        put("weekdayEnd", weekdayEnd)
        put("weekendStart", weekendStart)
        put("weekendEnd", weekendEnd)
        put("holidayRegion", GermanHolidayCalendar.normalizeRegion(holidayRegion))
        put("useHaHolidays", useHaHolidays)
        put("timezone", timezone)
        put("androidFilterMode", androidFilterMode.wireId)
        put("syncOsDnd", syncOsDnd)
        put("bidirectionalOsSync", bidirectionalOsSync)
        put("windDownMinutes", windDownMinutes)
        put("suppressWellbeingDuringDnd", suppressWellbeingDuringDnd)
        put("pauseShortsDuringDnd", pauseShortsDuringDnd)
        put("handoffQuietVolumeCapPct", handoffQuietVolumeCapPct)
        put("calmHomeEnabled", calmHomeEnabled)
        put("mindfulPauseSeconds", mindfulPauseSeconds)
        put("mindfulPauseCooldownMin", mindfulPauseCooldownMin)
        put("visualCalmTintEnabled", visualCalmTintEnabled)
        put("standbyChargingNightMode", standbyChargingNightMode)
        put("repeatUrgencyBreakthrough", repeatUrgencyBreakthrough)
        put("repeatUrgencyWindowSec", repeatUrgencyWindowSec)
        put("scheduledSummaryEnabled", scheduledSummaryEnabled)
        put("scheduledSummaryTimes", JSONArray(scheduledSummaryTimes))
        put("shareFocusStatusInComms", shareFocusStatusInComms)
        put("bypassCategories", JSONArray(bypassCategories))
        put("bypassMinPriority", bypassMinPriority)
        put("optedOutDevices", JSONArray(optedOutDevices.sorted()))
    }

    companion object {
        fun fromJson(json: JSONObject): FocusDndConfig {
            val d = FocusDndConfig()
            return FocusDndConfig(
                enabled = json.optBoolean("enabled", d.enabled),
                defaultFocusMode = FocusMode.fromWire(json.optString("defaultFocusMode", d.defaultFocusMode.wireId)),
                weekdayStart = json.optString("weekdayStart", d.weekdayStart),
                weekdayEnd = json.optString("weekdayEnd", d.weekdayEnd),
                weekendStart = json.optString("weekendStart", d.weekendStart),
                weekendEnd = json.optString("weekendEnd", d.weekendEnd),
                holidayRegion = GermanHolidayCalendar.normalizeRegion(json.optString("holidayRegion", d.holidayRegion)),
                useHaHolidays = json.optBoolean("useHaHolidays", d.useHaHolidays),
                timezone = json.optString("timezone", d.timezone).ifBlank { d.timezone },
                androidFilterMode = AndroidDndFilterMode.fromWire(
                    json.optString("androidFilterMode", d.androidFilterMode.wireId),
                ),
                syncOsDnd = json.optBoolean("syncOsDnd", d.syncOsDnd),
                bidirectionalOsSync = json.optBoolean("bidirectionalOsSync", d.bidirectionalOsSync),
                windDownMinutes = json.optInt("windDownMinutes", d.windDownMinutes).coerceIn(0, 180),
                suppressWellbeingDuringDnd = json.optBoolean("suppressWellbeingDuringDnd", d.suppressWellbeingDuringDnd),
                pauseShortsDuringDnd = json.optBoolean("pauseShortsDuringDnd", d.pauseShortsDuringDnd),
                handoffQuietVolumeCapPct = json.optInt("handoffQuietVolumeCapPct", d.handoffQuietVolumeCapPct).coerceIn(0, 100),
                calmHomeEnabled = json.optBoolean("calmHomeEnabled", d.calmHomeEnabled),
                mindfulPauseSeconds = json.optInt("mindfulPauseSeconds", d.mindfulPauseSeconds).coerceIn(0, 30),
                mindfulPauseCooldownMin = json.optInt("mindfulPauseCooldownMin", d.mindfulPauseCooldownMin).coerceIn(0, 180),
                visualCalmTintEnabled = json.optBoolean("visualCalmTintEnabled", d.visualCalmTintEnabled),
                standbyChargingNightMode = json.optBoolean("standbyChargingNightMode", d.standbyChargingNightMode),
                repeatUrgencyBreakthrough = json.optBoolean("repeatUrgencyBreakthrough", d.repeatUrgencyBreakthrough),
                repeatUrgencyWindowSec = json.optInt("repeatUrgencyWindowSec", d.repeatUrgencyWindowSec).coerceIn(10, 1800),
                scheduledSummaryEnabled = json.optBoolean("scheduledSummaryEnabled", d.scheduledSummaryEnabled),
                scheduledSummaryTimes = json.optStringListOrDefault("scheduledSummaryTimes", d.scheduledSummaryTimes),
                shareFocusStatusInComms = json.optBoolean("shareFocusStatusInComms", d.shareFocusStatusInComms),
                bypassCategories = json.optStringListOrDefault("bypassCategories", d.bypassCategories),
                bypassMinPriority = json.optInt("bypassMinPriority", d.bypassMinPriority).coerceIn(1, 6),
                optedOutDevices = json.optStringListOrDefault("optedOutDevices", emptyList()).toSet(),
            )
        }
    }
}

data class FocusDndOverride(
    val mode: String,
    val expiresAtMs: Long? = null,
    val untilNextTransition: Boolean = false,
    val reason: String = "",
    val originDeviceId: String = "",
    val originDeviceName: String = "",
    val focusMode: FocusMode? = null,
    val createdAtMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("mode", mode); expiresAtMs?.let { put("expiresAtMs", it) }
        put("untilNextTransition", untilNextTransition); put("reason", reason)
        put("originDeviceId", originDeviceId); put("originDeviceName", originDeviceName)
        focusMode?.let { put("focusMode", it.wireId) }; put("createdAtMs", createdAtMs)
    }

    companion object {
        fun fromJson(json: JSONObject): FocusDndOverride = FocusDndOverride(
            mode = json.optString("mode", ""),
            expiresAtMs = if (json.has("expiresAtMs") && !json.isNull("expiresAtMs")) json.optLong("expiresAtMs") else null,
            untilNextTransition = json.optBoolean("untilNextTransition", false),
            reason = json.optString("reason", ""),
            originDeviceId = json.optString("originDeviceId", ""),
            originDeviceName = json.optString("originDeviceName", ""),
            focusMode = json.optNullableString("focusMode")?.let(FocusMode::fromWire),
            createdAtMs = json.optLong("createdAtMs", 0L),
        )
    }
}

data class FocusDndStatus(
    val enabled: Boolean,
    val active: Boolean,
    val scheduleActive: Boolean,
    val focusMode: FocusMode,
    val inWindDown: Boolean,
    val minutesUntilStart: Int?,
    val reason: String,
    val deviceOptedOut: Boolean,
    val override: FocusDndOverride?,
    val sourceDeviceName: String,
    val nextTransitionAtIso: String,
    val nextTransitionEpochMs: Long,
    val holidayToday: Boolean,
    val holidayNameToday: String?,
    val holidayTomorrow: Boolean,
    val holidayNameTomorrow: String?,
    val calmHomeActive: Boolean,
    val visualCalmActive: Boolean,
    val seq: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("enabled", enabled); put("active", active); put("scheduleActive", scheduleActive)
        put("focusMode", focusMode.wireId); put("inWindDown", inWindDown)
        minutesUntilStart?.let { put("minutesUntilStart", it) }
        put("reason", reason); put("deviceOptedOut", deviceOptedOut)
        override?.let { put("override", it.toJson()) }
        put("sourceDeviceName", sourceDeviceName); put("nextTransitionAtIso", nextTransitionAtIso)
        put("nextTransitionEpochMs", nextTransitionEpochMs)
        put("holidayToday", holidayToday); holidayNameToday?.let { put("holidayNameToday", it) }
        put("holidayTomorrow", holidayTomorrow); holidayNameTomorrow?.let { put("holidayNameTomorrow", it) }
        put("calmHomeActive", calmHomeActive); put("visualCalmActive", visualCalmActive); put("seq", seq)
    }
}

data class MindfulPauseDecision(
    val shouldPause: Boolean,
    val pauseSeconds: Int,
    val cooldownRemainingSec: Int,
    val targetId: String,
)

data class ScheduledSummaryItem(
    val appLabel: String,
    val category: String,
    val title: String,
    val body: String,
    val priority: Int = 3,
    val timestampMs: Long = 0L,
)

data class ScheduledSummaryBundle(
    val slotLabel: String,
    val totalCount: Int,
    val groupCounts: Map<String, Int>,
    val highlights: List<ScheduledSummaryItem>,
    val headline: String,
)

private fun JSONObject.optNullableString(key: String): String? =
    if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotBlank() } else null

private fun JSONObject.optStringListOrDefault(key: String, default: List<String>): List<String> {
    val arr = optJSONArray(key) ?: return default
    return buildList(arr.length()) {
        for (i in 0 until arr.length()) {
            val item = arr.optString(i, "").trim()
            if (item.isNotEmpty()) add(item)
        }
    }
}
