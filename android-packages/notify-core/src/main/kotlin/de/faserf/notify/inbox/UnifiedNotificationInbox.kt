// SPDX-License-Identifier: MIT
package de.faserf.notify.inbox

import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.TriageTier
import de.faserf.notify.snooze.TopicSnoozeLedger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

sealed interface InboxMutation {
    val origin: String

    data class Upserted(val envelope: NotificationEnvelope, override val origin: String) : InboxMutation
    data class Dismissed(val effectiveId: String, override val origin: String) : InboxMutation
    data class Cleared(override val origin: String) : InboxMutation
    data class Snoozed(val topic: String, val durationMs: Long, override val origin: String) : InboxMutation
}

object QuietHoursOverlayPolicy {
    /**
     * Suppresses non-critical pop-up overlays while Cinema/video playback or Night/DND is active.
     * Urgent and critical notices (doorbell camera, smoke/water, severe weather) still break through.
     */
    fun shouldShowInterruptiveOverlay(
        envelope: NotificationEnvelope,
        isCinemaPlaying: Boolean,
        isNightOrDnd: Boolean,
    ): Boolean {
        if (envelope.isSilentHud) return false
        if (envelope.isUrgentOrCritical) return true
        return !isCinemaPlaying && !isNightOrDnd
    }
}

/**
 * Thread-safe canonical notification inbox backing Overlay, Notification Center,
 * SmartFeed, SmartSpace, and both HA & Native TV Screensavers.
 */
class UnifiedNotificationInbox(
    val snoozeLedger: TopicSnoozeLedger = TopicSnoozeLedger(),
    private val maxItems: Int = 60,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val onPersist: ((String) -> Unit)? = null,
    private val onMutation: ((InboxMutation) -> Unit)? = null,
) {
    private val lock = Any()
    private val itemsById = LinkedHashMap<String, NotificationEnvelope>()
    private val _items = MutableStateFlow<List<NotificationEnvelope>>(emptyList())
    val items: StateFlow<List<NotificationEnvelope>> = _items.asStateFlow()

    private var mutationListener: ((InboxMutation) -> Unit)? = null

    fun setMutationListener(listener: ((InboxMutation) -> Unit)?) {
        synchronized(lock) { mutationListener = listener }
    }

    fun hydrateFromJson(raw: String?) {
        if (raw.isNullOrBlank()) return
        val now = clockMs()
        val parsed = runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                arr.optJSONObject(idx)?.let(NotificationEnvelope::fromJson)
            }
        }.getOrDefault(emptyList())
        synchronized(lock) {
            itemsById.clear()
            parsed.filterNot { it.isExpired(now) }.take(maxItems).forEach { env ->
                itemsById[env.effectiveId] = env
            }
            publishLocked()
        }
    }

    fun upsert(envelope: NotificationEnvelope, origin: String = ORIGIN_LOCAL): NotificationEnvelope? {
        val now = clockMs()
        if (envelope.isExpired(now)) return null
        if (snoozeLedger.isTierTopicSnoozed(envelope.effectiveSnoozeTopic, envelope.isUrgentOrCritical, now)) {
            return null
        }
        val normalized = if (envelope.timestampMs <= 0L) envelope.copy(timestampMs = now) else envelope
        val key = normalized.effectiveId
        val stored: NotificationEnvelope
        val listener: ((InboxMutation) -> Unit)?
        synchronized(lock) {
            pruneExpiredLocked(now)
            val prev = itemsById.remove(key)
            stored = if (prev != null && normalized.replaceTag.isBlank() && normalized.occurrenceCount <= 1) {
                normalized.copy(occurrenceCount = (prev.occurrenceCount + 1).coerceAtMost(99))
            } else {
                normalized
            }
            itemsById[key] = stored
            while (itemsById.size > maxItems) {
                val oldest = itemsById.keys.firstOrNull() ?: break
                itemsById.remove(oldest)
            }
            publishLocked()
            listener = mutationListener
        }
        val mutation = InboxMutation.Upserted(stored, origin)
        onMutation?.invoke(mutation)
        listener?.invoke(mutation)
        return stored
    }

    fun dismiss(idOrTag: String, origin: String = ORIGIN_LOCAL): Boolean {
        val clean = idOrTag.trim()
        if (clean.isEmpty()) return false
        val removed: Boolean
        val listener: ((InboxMutation) -> Unit)?
        synchronized(lock) {
            val matchKey = itemsById.entries.firstOrNull { (k, v) ->
                k == clean || v.id == clean || v.replaceTag == clean || v.dismissId == clean
            }?.key
            removed = matchKey != null && itemsById.remove(matchKey) != null
            if (removed) publishLocked()
            listener = mutationListener
        }
        if (removed || origin == ORIGIN_LOCAL) {
            val mutation = InboxMutation.Dismissed(clean, origin)
            onMutation?.invoke(mutation)
            listener?.invoke(mutation)
        }
        return removed
    }

    fun dismissAll(origin: String = ORIGIN_LOCAL) {
        val listener: ((InboxMutation) -> Unit)?
        synchronized(lock) {
            itemsById.clear()
            publishLocked()
            listener = mutationListener
        }
        val mutation = InboxMutation.Cleared(origin)
        onMutation?.invoke(mutation)
        listener?.invoke(mutation)
    }

    fun snoozeTopic(topic: String, durationMs: Long, origin: String = ORIGIN_LOCAL) {
        val cleanTopic = topic.trim().lowercase().ifBlank { "general" }
        val safeDuration = durationMs.coerceAtLeast(60_000L)
        val now = clockMs()
        snoozeLedger.snoozeUntil(topic = cleanTopic, untilMs = now + safeDuration, sourceDevice = origin)
        val listener: ((InboxMutation) -> Unit)?
        synchronized(lock) {
            val toRemove = itemsById.filterValues { env ->
                !env.isUrgentOrCritical && env.effectiveSnoozeTopic.equals(cleanTopic, ignoreCase = true)
            }.keys.toList()
            toRemove.forEach(itemsById::remove)
            publishLocked()
            listener = mutationListener
        }
        val mutation = InboxMutation.Snoozed(cleanTopic, safeDuration, origin)
        onMutation?.invoke(mutation)
        listener?.invoke(mutation)
    }

    fun pruneExpired(nowMs: Long = clockMs()) {
        synchronized(lock) {
            if (pruneExpiredLocked(nowMs)) publishLocked()
        }
    }

    fun activeForSharedScreen(livingRoomPrivacy: Boolean = true, nowMs: Long = clockMs()): List<NotificationEnvelope> =
        snapshot(nowMs)
            .filterNot { it.isSensitiveFinanceNotice }
            .map { it.redactedForSharedScreen(livingRoomPrivacy) }

    fun snapshot(nowMs: Long = clockMs()): List<NotificationEnvelope> = synchronized(lock) {
        itemsById.values
            .filterNot { it.isExpired(nowMs) }
            .filterNot { snoozeLedger.isTierTopicSnoozed(it.effectiveSnoozeTopic, it.isUrgentOrCritical, nowMs) }
            .sortedWith(compareByDescending<NotificationEnvelope> { tierWeight(it.triageTier) }.thenByDescending { it.timestampMs })
    }

    fun exportJson(): String = synchronized(lock) {
        JSONArray(itemsById.values.map { it.toJson() }).toString()
    }

    private fun pruneExpiredLocked(nowMs: Long): Boolean {
        val expired = itemsById.filterValues { it.isExpired(nowMs) }.keys.toList()
        expired.forEach(itemsById::remove)
        return expired.isNotEmpty()
    }

    private fun publishLocked() {
        val now = clockMs()
        val ordered = itemsById.values
            .filterNot { it.isExpired(now) }
            .sortedWith(compareByDescending<NotificationEnvelope> { tierWeight(it.triageTier) }.thenByDescending { it.timestampMs })
        _items.value = ordered
        onPersist?.invoke(JSONArray(ordered.map { it.toJson() }).toString())
    }

    private fun tierWeight(tier: TriageTier): Int = when (tier) {
        TriageTier.CRITICAL -> 6
        TriageTier.URGENT -> 5
        TriageTier.NORMAL -> 4
        TriageTier.DIGEST -> 3
        TriageTier.AMBIENT -> 2
        TriageTier.SILENT -> 1
    }

    companion object {
        const val ORIGIN_LOCAL = "local"
        const val ORIGIN_HA = "ha"
        const val ORIGIN_HUB = "hub"
        const val ORIGIN_NTFY = "ntfy"

        fun deserializeJson(raw: String?): List<NotificationEnvelope> =
            if (raw.isNullOrBlank()) emptyList()
            else runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(NotificationEnvelope::fromJson) }
            }.getOrDefault(emptyList())
    }
}
