package de.faserf.mediacore.cache

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class MutationKind {
    LIKE,
    UNLIKE,
    PLAYLIST_ADD,
    PLAYLIST_REMOVE,
    HISTORY_SCROBBLE,
    QUEUE_SAVE,
    EQ_PRESET,
}

data class OutboxMutation(
    val clientMutationId: String = UUID.randomUUID().toString(),
    val kind: MutationKind,
    val payloadJson: String,
    val timestampMs: Long,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("client_mutation_id", clientMutationId)
        .put("kind", kind.name)
        .put("payload", runCatching { JSONObject(payloadJson) }.getOrDefault(JSONObject()))
        .put("timestamp_ms", timestampMs)

    companion object {
        fun fromJson(o: JSONObject): OutboxMutation? {
            val id = o.optString("client_mutation_id").ifBlank { return null }
            val kind = runCatching { MutationKind.valueOf(o.optString("kind")) }.getOrNull() ?: return null
            val payload = o.optJSONObject("payload")?.toString() ?: "{}"
            return OutboxMutation(id, kind, payload, o.optLong("timestamp_ms", 0L))
        }
    }
}

/**
 * Idempotent offline library mutation queue persisted as JSON and flushed to `/api/v1/sync/outbox`.
 */
class LibraryMutationOutbox(private val maxEntries: Int = 500) {
    private val queue = ArrayDeque<OutboxMutation>()
    private val seenIds = mutableSetOf<String>()

    @Synchronized
    fun enqueue(mutation: OutboxMutation): Boolean {
        if (!seenIds.add(mutation.clientMutationId)) return false
        if (queue.size >= maxEntries) {
            val dropped = queue.removeFirst()
            seenIds.remove(dropped.clientMutationId)
        }
        queue.addLast(mutation)
        return true
    }

    @Synchronized
    fun pendingBatch(limit: Int = 100): List<OutboxMutation> = queue.take(limit.coerceIn(1, maxEntries))

    @Synchronized
    fun acknowledge(mutationIds: Collection<String>) {
        if (mutationIds.isEmpty()) return
        val idSet = mutationIds.toSet()
        queue.removeAll { it.clientMutationId in idSet }
        seenIds.removeAll(idSet)
    }

    @Synchronized
    fun size(): Int = queue.size

    @Synchronized
    fun toBatchRequestJson(limit: Int = 100): JSONObject {
        val arr = JSONArray()
        pendingBatch(limit).forEach { arr.put(it.toJson()) }
        return JSONObject().put("mutations", arr)
    }

    @Synchronized
    fun loadJson(raw: String) {
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return
        queue.clear()
        seenIds.clear()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let(OutboxMutation::fromJson)?.let(::enqueue)
        }
    }

    @Synchronized
    fun dumpJson(): String {
        val arr = JSONArray()
        queue.forEach { arr.put(it.toJson()) }
        return arr.toString()
    }
}
