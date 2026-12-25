// SPDX-License-Identifier: MIT
package de.faserf.notify.insights

import org.json.JSONArray
import org.json.JSONObject

enum class InsightCategory(val wireName: String) {
    WELLNESS_FEEDBACK("wellness_feedback"),
    MEDIA_TASTE("media_taste"),
    TEMPORAL_ROUTINE("temporal_routine"),
    ACTIVE_CONTEXT("active_context"),
    ;

    companion object {
        fun fromWire(raw: String?): InsightCategory? =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) }
    }
}

data class DistilledInsightItem(
    val category: InsightCategory,
    val topicKey: String,
    val title: String,
    val summary: String,
    val domain: String,
    val action: String,
    val weekday: Int,
    val hour: Int,
    val confidenceDelta: Double = 0.05,
    val ttlDays: Int? = null,
    val metadata: Map<String, String> = emptyMap(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("category", category.wireName)
        put("topic_key", topicKey)
        put("title", title)
        put("summary", summary)
        put("domain", domain)
        put("action", action)
        put("weekday", weekday.coerceIn(0, 6))
        put("hour", hour.coerceIn(0, 23))
        put("confidence_delta", confidenceDelta)
        if (ttlDays != null && ttlDays > 0) put("ttl_days", ttlDays)
        put("metadata", JSONObject(metadata))
    }
}

data class LauncherEnrichmentProfile(
    val adaptiveBreakOffsetMin: Int = 0,
    val activeTopicSnoozes: Map<String, Long> = emptyMap(),
    val boostedProviders: List<String> = emptyList(),
    val preferredEveningPreset: String = "",
    val fetchedAtMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("adaptive_break_offset_min", adaptiveBreakOffsetMin)
        put("active_topic_snoozes", JSONObject(activeTopicSnoozes))
        put("boosted_providers", JSONArray(boostedProviders))
        put("preferred_evening_preset", preferredEveningPreset)
        put("fetched_at_ms", fetchedAtMs)
    }

    companion object {
        fun fromJson(obj: JSONObject, nowMs: Long = System.currentTimeMillis()): LauncherEnrichmentProfile {
            val snoozes = mutableMapOf<String, Long>()
            obj.optJSONObject("active_topic_snoozes")?.let { mapObj ->
                val keys = mapObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = mapObj.optLong(k, 0L)
                    if (k.isNotBlank() && v > nowMs) snoozes[k] = v
                }
            }
            val boosted = buildList {
                val arr = obj.optJSONArray("boosted_providers")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optString(i).trim().takeIf(String::isNotBlank)?.let(::add)
                    }
                }
            }
            return LauncherEnrichmentProfile(
                adaptiveBreakOffsetMin = obj.optInt("adaptive_break_offset_min", 0).coerceIn(-15, 45),
                activeTopicSnoozes = snoozes,
                boostedProviders = boosted,
                preferredEveningPreset = obj.optString("preferred_evening_preset").trim(),
                fetchedAtMs = obj.optLong("fetched_at_ms", nowMs),
            )
        }
    }
}

/**
 * Pure-JVM client-side distiller ensuring only high-signal, redacted, deduplicated launcher
 * insights ever reach PostgreSQL 18 `pgvector` (`hermes_memory`).
 */
class LauncherInsightDistiller(
    private val deviceId: String,
    private val deviceRole: String,
    private val maxQueueSize: Int = 80,
) {
    private val pending = LinkedHashMap<String, DistilledInsightItem>()

    @Synchronized
    fun recordWellnessFeedback(
        outcome: String,
        sessionMinutes: Int,
        weekday: Int,
        hour: Int,
        topic: String = "eye_care",
        ttlDays: Int? = null,
    ) {
        val cleanOutcome = outcome.trim().lowercase().ifBlank { return }
        val cleanTopic = topic.trim().lowercase().ifBlank { "eye_care" }
        val key = "wellness_${cleanTopic}_${cleanOutcome}_${weekday}_$hour"
        enqueue(
            DistilledInsightItem(
                category = InsightCategory.WELLNESS_FEEDBACK,
                topicKey = key,
                title = "Wellness $deviceRole: $cleanOutcome ($cleanTopic)",
                summary = "On $deviceRole (weekday=$weekday, hour=$hour) user response for $cleanTopic after ${sessionMinutes}m session: $cleanOutcome.",
                domain = "launcher_wellness",
                action = cleanOutcome,
                weekday = weekday,
                hour = hour,
                confidenceDelta = if (cleanOutcome == "break_accepted") 0.08 else 0.05,
                ttlDays = ttlDays,
                metadata = mapOf("topic" to cleanTopic, "session_min" to sessionMinutes.toString(), "device_role" to deviceRole),
            ),
        )
    }

    @Synchronized
    fun recordMediaTaste(
        action: String,
        label: String,
        durationMinutes: Int,
        weekday: Int,
        hour: Int,
    ): Boolean {
        if (action != "preset_selected" && action != "dismissed" && durationMinutes < MIN_MEDIA_DURATION_MIN) {
            return false
        }
        val cleanLabel = sanitizeText(label)
        if (cleanLabel.length < 3) return false
        val key = "media_${action}_${cleanLabel.lowercase().take(32)}"
        enqueue(
            DistilledInsightItem(
                category = InsightCategory.MEDIA_TASTE,
                topicKey = key,
                title = "Media $action: $cleanLabel",
                summary = "Launcher $deviceRole media signal ($action, ${durationMinutes}m, weekday=$weekday, hour=$hour): $cleanLabel.",
                domain = "launcher_media",
                action = action,
                weekday = weekday,
                hour = hour,
                metadata = mapOf("label" to cleanLabel, "duration_min" to durationMinutes.toString(), "device_role" to deviceRole),
            ),
        )
        return true
    }

    @Synchronized
    fun recordTemporalRoutine(
        bucketAction: String,
        dwellSeconds: Int,
        weekday: Int,
        hour: Int,
    ): Boolean {
        val clean = sanitizeText(bucketAction).lowercase()
        if (dwellSeconds < MIN_ROUTINE_DWELL_SEC || clean.isBlank() || clean in IGNORED_PACKAGES) return false
        val key = "routine_${clean}_${weekday}_$hour"
        enqueue(
            DistilledInsightItem(
                category = InsightCategory.TEMPORAL_ROUTINE,
                topicKey = key,
                title = "Routine $deviceRole: $clean",
                summary = "Recurring $deviceRole habit (weekday=$weekday, hour=$hour, dwell=${dwellSeconds}s): $clean.",
                domain = "launcher_routine",
                action = clean,
                weekday = weekday,
                hour = hour,
                metadata = mapOf("dwell_s" to dwellSeconds.toString(), "device_role" to deviceRole),
            ),
        )
        return true
    }

    @Synchronized
    fun recordActiveContext(
        contextType: String,
        value: String,
        weekday: Int,
        hour: Int,
        ttlDays: Int = 14,
    ): Boolean {
        val clean = sanitizeText(value)
        if (clean.length < 4 || URL_RE.containsMatchIn(clean) || ONLY_DIGITS_RE.matches(clean)) return false
        val key = "ctx_${contextType.lowercase()}_${clean.lowercase().take(32)}"
        enqueue(
            DistilledInsightItem(
                category = InsightCategory.ACTIVE_CONTEXT,
                topicKey = key,
                title = "Context $contextType: $clean",
                summary = "Active $deviceRole context ($contextType): $clean.",
                domain = "launcher_context",
                action = contextType.lowercase(),
                weekday = weekday,
                hour = hour,
                ttlDays = ttlDays.coerceIn(1, 30),
                metadata = mapOf("context_type" to contextType.lowercase(), "device_role" to deviceRole),
            ),
        )
        return true
    }

    @Synchronized
    fun pendingCount(): Int = pending.size

    @Synchronized
    fun drainBatchJson(): JSONObject? {
        if (pending.isEmpty()) return null
        val arr = JSONArray(pending.values.map { it.toJson() })
        pending.clear()
        return JSONObject()
            .put("device_id", deviceId)
            .put("device_role", deviceRole)
            .put("items", arr)
    }

    private fun enqueue(item: DistilledInsightItem) {
        if (pending.size >= maxQueueSize && !pending.containsKey(item.topicKey)) {
            val oldest = pending.keys.firstOrNull()
            if (oldest != null) pending.remove(oldest)
        }
        pending[item.topicKey] = item
    }

    companion object {
        const val MIN_MEDIA_DURATION_MIN = 5
        const val MIN_ROUTINE_DWELL_SEC = 30
        private val SECRET_RE = Regex(
            "(?i)(?:sk-[a-z0-9_-]{8,}|gh[pousr]_[a-z0-9_]{8,}|github_pat_[a-z0-9_]{8,}|bot\\d+:[a-z0-9_-]{12,}|bearer\\s+\\S+|password\\s*[:=]\\s*\\S+)",
        )
        private val URL_RE = Regex("(?i)https?://\\S+")
        private val ONLY_DIGITS_RE = Regex("^\\d+$")
        private val IGNORED_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.tv.settings",
            "com.google.android.packageinstaller",
        )

        fun sanitizeText(raw: String): String =
            SECRET_RE.replace(raw.trim(), "[REDACTED]")
                .replace(Regex("\\s+"), " ")
                .take(120)
    }
}
