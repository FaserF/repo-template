// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.hermes

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Atomic disk-persisted mutation outbox replacing volatile in-memory queues so offline
 * mutations survive process exits and replay idempotently against `/api/v1/sync/commands`.
 */
class HermesPersistentOutbox(
    private val backingFile: File? = null,
    private val maxEntries: Int = 250,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private val queue = ArrayDeque<HermesCommandItem>()

    init {
        loadFromDisk()
    }

    fun enqueue(item: HermesCommandItem) {
        synchronized(lock) {
            if (queue.any { it.id == item.id }) return
            while (queue.size >= maxEntries) queue.removeFirst()
            queue.addLast(item)
            persistLocked()
        }
    }

    fun enqueue(miniApp: HermesMiniAppId, payload: JSONObject): HermesCommandItem {
        val id = payload.optString("idempotency_key").ifBlank {
            "cmd_${miniApp.name.lowercase()}_${clockMs()}_${UUID.randomUUID().toString().take(8)}"
        }
        val enriched = JSONObject(payload.toString()).put("idempotency_key", id)
        val item = HermesCommandItem(
            id = id,
            miniApp = miniApp,
            payloadJson = enriched.toString(),
            createdAtMs = clockMs(),
        )
        enqueue(item)
        return item
    }

    fun size(): Int = synchronized(lock) { queue.size }

    fun peekAll(): List<HermesCommandItem> = synchronized(lock) { queue.toList() }

    fun drainAll(): List<HermesCommandItem> = synchronized(lock) {
        val copy = queue.toList()
        queue.clear()
        persistLocked()
        copy
    }

    fun removeByIds(ids: Set<String>) {
        if (ids.isEmpty()) return
        synchronized(lock) {
            queue.removeAll { it.id in ids }
            persistLocked()
        }
    }

    /**
     * Flushes queued commands via `/api/v1/sync/commands`. Commands acknowledged by the server
     * (or marked duplicate/idempotent) are removed; failed entries remain safely persisted.
     */
    suspend fun flush(hub: HermesHubClient): Int {
        val snapshot = peekAll()
        if (snapshot.isEmpty()) return 0
        val commands = JSONArray().apply {
            snapshot.forEach { cmd ->
                val payload = runCatching { JSONObject(cmd.payloadJson) }.getOrElse { JSONObject() }
                put(
                    JSONObject()
                        .put("id", cmd.id)
                        .put("mini_app", cmd.miniApp.name.lowercase())
                        .put("payload", payload)
                        .put("created_at_ms", cmd.createdAtMs),
                )
            }
        }
        val resp = hub.postJson(HermesEndpoints.SYNC_COMMANDS, JSONObject().put("commands", commands)) ?: return 0
        val acked = buildSet {
            resp.optJSONArray("acked_ids")?.let { arr ->
                for (i in 0 until arr.length()) add(arr.optString(i))
            }
            if (isEmpty() && resp.optBoolean("ok", false)) {
                snapshot.forEach { add(it.id) }
            }
        }
        removeByIds(acked)
        return acked.size
    }

    private fun loadFromDisk() {
        val file = backingFile ?: return
        if (!file.isFile) return
        runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            synchronized(lock) {
                queue.clear()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val appName = o.optString("mini_app", "CHATS").uppercase()
                    val appId = HermesMiniAppId.entries.firstOrNull { it.name == appName } ?: HermesMiniAppId.CHATS
                    queue.addLast(
                        HermesCommandItem(
                            id = o.optString("id"),
                            miniApp = appId,
                            payloadJson = o.optString("payload_json", "{}"),
                            createdAtMs = o.optLong("created_at_ms", 0L),
                        ),
                    )
                }
            }
        }
    }

    private fun persistLocked() {
        val file = backingFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val arr = JSONArray().apply {
                queue.forEach { cmd ->
                    put(
                        JSONObject()
                            .put("id", cmd.id)
                            .put("mini_app", cmd.miniApp.name)
                            .put("payload_json", cmd.payloadJson)
                            .put("created_at_ms", cmd.createdAtMs),
                    )
                }
            }
            val tmp = File(file.parentFile, ".${file.name}.tmp")
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }
}
