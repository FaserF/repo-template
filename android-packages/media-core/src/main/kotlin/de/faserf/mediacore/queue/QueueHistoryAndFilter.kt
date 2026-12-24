// SPDX-License-Identifier: MIT
package de.faserf.mediacore.queue

data class SavedQueueSnapshot(
    val id: String,
    val contextTitle: String,
    val trackIds: List<String>,
    val savedAtMs: Long,
)

/**
 * Keeps bounded history of replaced queues ("Replay queue") with prefix deduplication
 * plus a lightweight Undo stack for queue mutations.
 */
class QueueHistoryStore(
    private val maxSaved: Int = 20,
    private val minTracks: Int = 2,
    private val maxUndoDepth: Int = 15,
) {
    private val saved = mutableListOf<SavedQueueSnapshot>()
    private val undoStack = ArrayDeque<List<String>>()

    @Synchronized
    fun recordReplacedQueue(snapshot: SavedQueueSnapshot): Boolean {
        if (snapshot.trackIds.size < minTracks) return false
        val head = saved.firstOrNull()
        val samePrefix = head != null &&
            head.trackIds.take(minTracks) == snapshot.trackIds.take(minTracks)
        if (samePrefix) {
            saved[0] = snapshot
            return true
        }
        saved.add(0, snapshot)
        if (saved.size > maxSaved) {
            saved.subList(maxSaved, saved.size).clear()
        }
        return true
    }

    @Synchronized
    fun listSaved(): List<SavedQueueSnapshot> = saved.toList()

    @Synchronized
    fun removeSaved(id: String): Boolean = saved.removeAll { it.id == id }

    @Synchronized
    fun clearSaved() = saved.clear()

    @Synchronized
    fun pushUndo(trackIds: List<String>) {
        if (undoStack.size >= maxUndoDepth) undoStack.removeFirst()
        undoStack.addLast(trackIds.toList())
    }

    @Synchronized
    fun popUndo(): List<String>? = if (undoStack.isEmpty()) null else undoStack.removeLast()
}

/** Filters recommendations and autoplay candidates using blocked keywords and Pure Music mode. */
class ContentFilterEngine(
    filteredWords: Collection<String> = emptyList(),
    val pureMusicMode: Boolean = false,
) {
    private val normalizedWords = filteredWords.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

    private val videoMarkers = listOf(
        "official video",
        "official music video",
        "music video",
        "lyric video",
        "reaction",
        "behind the scenes",
        "shorts",
        "teaser",
    )

    fun isVideoTitle(title: String): Boolean {
        val low = title.lowercase()
        return videoMarkers.any { low.contains(it) }
    }

    fun shouldBlock(title: String, artist: String = "", album: String = ""): Boolean {
        if (pureMusicMode && isVideoTitle(title)) return true
        if (normalizedWords.isEmpty()) return false
        val haystack = "$title $artist $album".lowercase()
        return normalizedWords.any { haystack.contains(it) }
    }
}
