// SPDX-License-Identifier: MIT
package de.faserf.mesh

import de.faserf.network.optStringOrNull
import de.faserf.network.toStringList
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * Cross-device continuity state packet synchronizing active Focus / DND, Calm Home,
 * wellbeing suppression, quiet handoff volume cap, and dismissed notifications.
 */
data class ContinuityFocusPacket(
    val seq: Long = 0L,
    val updatedAtMs: Long = 0L,
    val originDeviceId: String = "",
    val originDeviceName: String = "",
    val focusActive: Boolean = false,
    val focusMode: String = "off",
    val inWindDown: Boolean = false,
    val calmHomeActive: Boolean = false,
    val visualCalmActive: Boolean = false,
    val reason: String = "",
    val nextTransitionAtIso: String = "",
    val wellbeingSuppressed: Boolean = false,
    val activeHandoffId: String? = null,
    val handoffQuietVolumeCapPct: Int = 25,
    val pendingDigestCount: Int = 0,
    val dismissedNotificationIds: List<String> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("seq", seq)
        put("updatedAtMs", updatedAtMs)
        put("originDeviceId", originDeviceId)
        put("originDeviceName", originDeviceName)
        put("focusActive", focusActive)
        put("focusMode", focusMode)
        put("inWindDown", inWindDown)
        put("calmHomeActive", calmHomeActive)
        put("visualCalmActive", visualCalmActive)
        put("reason", reason)
        put("nextTransitionAtIso", nextTransitionAtIso)
        put("wellbeingSuppressed", wellbeingSuppressed)
        activeHandoffId?.let { put("activeHandoffId", it) }
        put("handoffQuietVolumeCapPct", handoffQuietVolumeCapPct)
        put("pendingDigestCount", pendingDigestCount)
        put("dismissedNotificationIds", JSONArray(dismissedNotificationIds))
    }

    companion object {
        fun fromJson(json: JSONObject): ContinuityFocusPacket = ContinuityFocusPacket(
            seq = json.optLong("seq", 0L),
            updatedAtMs = json.optLong("updatedAtMs", 0L),
            originDeviceId = json.optString("originDeviceId", ""),
            originDeviceName = json.optString("originDeviceName", ""),
            focusActive = json.optBoolean("focusActive", false),
            focusMode = json.optString("focusMode", "off"),
            inWindDown = json.optBoolean("inWindDown", false),
            calmHomeActive = json.optBoolean("calmHomeActive", false),
            visualCalmActive = json.optBoolean("visualCalmActive", false),
            reason = json.optString("reason", ""),
            nextTransitionAtIso = json.optString("nextTransitionAtIso", ""),
            wellbeingSuppressed = json.optBoolean("wellbeingSuppressed", false),
            activeHandoffId = json.optStringOrNull("activeHandoffId"),
            handoffQuietVolumeCapPct = json.optInt("handoffQuietVolumeCapPct", 25).coerceIn(0, 100),
            pendingDigestCount = json.optInt("pendingDigestCount", 0).coerceAtLeast(0),
            dismissedNotificationIds = json.optJSONArray("dismissedNotificationIds")?.toStringList().orEmpty(),
        )
    }
}

/** Monotonic last-writer-wins merger using `(seq, updatedAtMs)` tie-breaking. */
object ContinuityFocusMerger {
    fun merge(local: ContinuityFocusPacket?, incoming: ContinuityFocusPacket): ContinuityFocusPacket {
        if (local == null) return incoming
        return when {
            incoming.seq > local.seq -> incoming
            incoming.seq == local.seq && incoming.updatedAtMs > local.updatedAtMs -> incoming
            else -> local
        }
    }
}

private val HH_MM_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val HH_MM_REGEX: Regex = Regex("""^\d{2}:\d{2}$""")

private fun formatTransitionTime(iso: String, zone: ZoneId): String? {
    val trimmed = iso.trim()
    if (trimmed.isEmpty()) return null
    if (HH_MM_REGEX.matches(trimmed)) return trimmed
    return try {
        Instant.parse(trimmed).atZone(zone).toLocalTime().format(HH_MM_FORMATTER)
    } catch (_: DateTimeParseException) {
        try {
            LocalTime.parse(trimmed).format(HH_MM_FORMATTER)
        } catch (_: DateTimeParseException) {
            null
        }
    }
}

/** Concise status badge for phone/TV headers, e.g. `"Focus active on Pixel 10 Pro · until 07:00"`. */
fun ContinuityFocusPacket.formatBadge(
    german: Boolean = false,
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    if (!focusActive) {
        return when {
            inWindDown && german -> "Ruhezeit beginnt bald"
            inWindDown -> "Focus starting soon"
            else -> ""
        }
    }
    val device = originDeviceName.trim()
    val until = formatTransitionTime(nextTransitionAtIso, zone)
    val base = when {
        german && device.isNotEmpty() -> "Fokus aktiv auf $device"
        german -> "Fokus aktiv"
        device.isNotEmpty() -> "Focus active on $device"
        else -> "Focus active"
    }
    return if (until != null) {
        if (german) "$base · bis $until" else "$base · until $until"
    } else {
        base
    }
}

/** Short status line suitable for auto-reply hints in communication apps. */
fun ContinuityFocusPacket.formatCommsAutoHint(
    german: Boolean = false,
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    if (!focusActive) return ""
    val until = formatTransitionTime(nextTransitionAtIso, zone)
    return when {
        german && until != null -> "Gerade im Fokus bis $until"
        german -> "Gerade im Fokus"
        until != null -> "Currently in Focus until $until"
        else -> "Currently in Focus"
    }
}
