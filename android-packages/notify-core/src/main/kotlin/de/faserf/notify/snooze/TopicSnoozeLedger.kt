// SPDX-License-Identifier: MIT
package de.faserf.notify.snooze

import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.TriageTier
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/** Duration presets offered in the subtle footer of ambient/normal alerts. */
enum class SnoozePreset(val wireName: String) {
    REST_OF_DAY("rest_of_day"),
    ONE_WEEK("one_week"),
    ;

    fun computeUntilMs(nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): Long = when (this) {
        REST_OF_DAY -> {
            val zdt = Instant.ofEpochMilli(nowMs).atZone(zoneId)
            val morningTarget = zdt.toLocalDate().atTime(LocalTime.of(6, 30)).atZone(zoneId)
            val nextMorning = if (morningTarget.toInstant().toEpochMilli() > nowMs) {
                morningTarget
            } else {
                morningTarget.plusDays(1)
            }
            val candidateMs = nextMorning.toInstant().toEpochMilli()
            // Late-night taps between 00:30 and 06:30 still guarantee at least 6 hours of quiet.
            val minQuietMs = nowMs + SIX_HOURS_MS
            maxOf(candidateMs, minQuietMs)
        }
        ONE_WEEK -> nowMs + SEVEN_DAYS_MS
    }

    companion object {
        private const val SIX_HOURS_MS = 6L * 3_600_000L
        private const val SEVEN_DAYS_MS = 7L * 86_400_000L

        fun fromWire(raw: String?): SnoozePreset =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: REST_OF_DAY
    }
}

data class ActiveTopicSnooze(
    val topic: String,
    val untilMs: Long,
    val preset: SnoozePreset = SnoozePreset.REST_OF_DAY,
    val sourceDevice: String = "local",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("topic", topic)
        .put("until_ms", untilMs)
        .put("preset", preset.wireName)
        .put("source_device", sourceDevice)

    companion object {
        fun fromJson(obj: JSONObject): ActiveTopicSnooze? {
            val topic = obj.optString("topic").trim().lowercase()
            val untilMs = obj.optLong("until_ms", obj.optLong("untilMs", 0L))
            if (topic.isBlank() || untilMs <= 0L) return null
            return ActiveTopicSnooze(
                topic = topic,
                untilMs = untilMs,
                preset = SnoozePreset.fromWire(obj.optString("preset")),
                sourceDevice = obj.optString("source_device").trim().ifBlank { "local" },
            )
        }
    }
}

/**
 * Thread-safe ledger for topic-scoped "Mute today" / "Mute 7 days" alert snoozes.
 * Safety invariant: [TriageTier.URGENT] and [TriageTier.CRITICAL] alerts are NEVER suppressed.
 */
class TopicSnoozeLedger(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val zoneProvider: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private val entries = ConcurrentHashMap<String, ActiveTopicSnooze>()

    private fun normalize(topic: String): String = topic.trim().lowercase()

    fun snooze(
        topic: String,
        preset: SnoozePreset,
        nowMs: Long = clockMs(),
        sourceDevice: String = "local",
    ): ActiveTopicSnooze {
        val key = normalize(topic).ifBlank { "general" }
        val entry = ActiveTopicSnooze(
            topic = key,
            untilMs = preset.computeUntilMs(nowMs, zoneProvider()),
            preset = preset,
            sourceDevice = sourceDevice.ifBlank { "local" },
        )
        entries[key] = entry
        return entry
    }

    fun snoozeUntil(
        topic: String,
        untilMs: Long,
        preset: SnoozePreset = SnoozePreset.REST_OF_DAY,
        sourceDevice: String = "remote",
    ) {
        val key = normalize(topic)
        if (key.isBlank() || untilMs <= clockMs()) return
        val existing = entries[key]
        if (existing == null || untilMs > existing.untilMs) {
            entries[key] = ActiveTopicSnooze(key, untilMs, preset, sourceDevice.ifBlank { "remote" })
        }
    }

    fun clear(topic: String): Boolean = entries.remove(normalize(topic)) != null

    fun clearAll() {
        entries.clear()
    }

    fun isTopicSnoozed(topic: String, nowMs: Long = clockMs()): Boolean {
        val key = normalize(topic)
        val entry = entries[key] ?: return false
        if (entry.untilMs <= nowMs) {
            entries.remove(key, entry)
            return false
        }
        return true
    }

    fun isSnoozed(envelope: NotificationEnvelope, nowMs: Long = clockMs()): Boolean {
        if (!envelope.allowSnooze) return false
        if (envelope.triageTier == TriageTier.URGENT || envelope.triageTier == TriageTier.CRITICAL) return false
        return isTopicSnoozed(envelope.effectiveSnoozeTopic, nowMs)
    }

    fun isTierTopicSnoozed(topic: String, isUrgentOrCritical: Boolean, nowMs: Long = clockMs()): Boolean {
        if (isUrgentOrCritical) return false
        return isTopicSnoozed(topic, nowMs)
    }

    fun activeSnoozes(nowMs: Long = clockMs()): List<ActiveTopicSnooze> {
        val expiredKeys = entries.filterValues { it.untilMs <= nowMs }.keys
        expiredKeys.forEach { entries.remove(it) }
        return entries.values.sortedBy { it.topic }
    }

    fun toJson(nowMs: Long = clockMs()): JSONObject = JSONObject().apply {
        put("snoozes", JSONArray(activeSnoozes(nowMs).map { it.toJson() }))
    }

    fun toEpochMap(nowMs: Long = clockMs()): Map<String, Long> =
        activeSnoozes(nowMs).associate { it.topic to it.untilMs }

    fun loadFromJson(raw: String, nowMs: Long = clockMs()) {
        if (raw.isBlank()) return
        runCatching {
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("snoozes") ?: return
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i)?.let(ActiveTopicSnooze::fromJson) ?: continue
                if (item.untilMs > nowMs) {
                    entries[item.topic] = item
                }
            }
        }
    }

    fun mergeRemoteMap(remote: Map<String, Long>, nowMs: Long = clockMs()) {
        remote.forEach { (topic, untilMs) ->
            val key = normalize(topic)
            if (key.isNotBlank() && untilMs > nowMs) {
                val existing = entries[key]
                if (existing == null || untilMs > existing.untilMs) {
                    val preset = if (untilMs - nowMs > 2L * 86_400_000L) SnoozePreset.ONE_WEEK else SnoozePreset.REST_OF_DAY
                    entries[key] = ActiveTopicSnooze(key, untilMs, preset, sourceDevice = "pg18_sync")
                }
            }
        }
    }
}
