// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import android.content.Context
import android.os.Build
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class AppSearchDocument(
    val id: String,
    val namespace: String,
    val title: String,
    val subtitle: String = "",
    val keywords: String = "",
    val deepLink: String = "",
    val score: Float = 1.0f,
)

/**
 * Lightweight on-device AppSearch facade indexing apps, shortcuts, HA devices/scenes,
 * Scrum tasks, and Hermes items for instant local prefix/token recall.
 * Proves Android 12+ platform `AppSearchManager` readiness while keeping a zero-crash
 * bounded in-memory index across all API levels (API 26–37).
 */
class PixelAppSearchIndexer(context: Context) {
    private val app = context.applicationContext
    private val docs = ConcurrentHashMap<String, AppSearchDocument>()

    val platformAppSearchAvailable: Boolean by lazy {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { app.getSystemService("app_search") != null }.getOrDefault(false)
    }

    fun upsertAll(items: List<AppSearchDocument>) {
        if (items.isEmpty()) return
        for (item in items) {
            if (item.id.isBlank() || item.title.isBlank()) continue
            docs[item.id] = item
        }
        trimIfNeeded()
    }

    fun removeByNamespace(namespace: String) {
        docs.entries.removeIf { it.value.namespace == namespace }
    }

    fun search(query: String, namespace: String? = null, limit: Int = 10): List<AppSearchDocument> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.length < 2) return emptyList()
        return docs.values
            .asSequence()
            .filter { namespace == null || it.namespace == namespace }
            .mapNotNull { doc ->
                val t = doc.title.lowercase(Locale.ROOT)
                val kw = doc.keywords.lowercase(Locale.ROOT)
                val s = doc.subtitle.lowercase(Locale.ROOT)
                val rank = when {
                    t == q -> 100f
                    t.startsWith(q) -> 84f
                    t.contains(q) -> 62f
                    kw.contains(q) -> 48f
                    s.contains(q) -> 32f
                    else -> return@mapNotNull null
                }
                doc.copy(score = rank * doc.score)
            }
            .sortedByDescending { it.score }
            .take(limit)
            .toList()
    }

    fun size(): Int = docs.size

    private fun trimIfNeeded() {
        val overflow = docs.size - MAX_DOCS
        if (overflow <= 0) return
        docs.keys.take(overflow).forEach { docs.remove(it) }
    }

    companion object {
        private const val MAX_DOCS = 600
    }
}
