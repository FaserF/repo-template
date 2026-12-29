// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediacore.queue

import kotlin.random.Random

/**
 * Bias-free Fisher-Yates shuffle order keeping an optional `anchorIndex` pinned at slot 0.
 * Pure JVM equivalent of Rhythm's `RhythmShuffleOrder` for Phone, TV & Desktop queues.
 */
class FisherYatesShuffleOrder private constructor(
    private val shuffled: IntArray,
    private val indexInShuffled: IntArray,
) {
    val length: Int get() = shuffled.size
    val firstIndex: Int get() = if (shuffled.isEmpty()) -1 else shuffled[0]
    val lastIndex: Int get() = if (shuffled.isEmpty()) -1 else shuffled[shuffled.lastIndex]

    fun nextIndex(index: Int): Int {
        if (index !in indexInShuffled.indices) return -1
        val pos = indexInShuffled[index] + 1
        return if (pos < shuffled.size) shuffled[pos] else -1
    }

    fun previousIndex(index: Int): Int {
        if (index !in indexInShuffled.indices) return -1
        val pos = indexInShuffled[index] - 1
        return if (pos >= 0) shuffled[pos] else -1
    }

    fun toOrderList(): List<Int> = shuffled.toList()

    fun withRemoved(index: Int): FisherYatesShuffleOrder {
        if (index !in indexInShuffled.indices) return this
        val next = IntArray(shuffled.size - 1)
        var cursor = 0
        for (v in shuffled) {
            if (v == index) continue
            next[cursor++] = if (v > index) v - 1 else v
        }
        return fromArray(next)
    }

    fun withInsertedAfter(anchorIndex: Int, newIndex: Int): FisherYatesShuffleOrder {
        val shifted = shuffled.map { if (it >= newIndex) it + 1 else it }.toMutableList()
        val insertPos = if (anchorIndex >= 0) (shifted.indexOf(if (anchorIndex >= newIndex) anchorIndex + 1 else anchorIndex) + 1) else shifted.size
        shifted.add(insertPos.coerceIn(0, shifted.size), newIndex)
        return fromArray(shifted.toIntArray())
    }

    companion object {
        fun create(length: Int, anchorIndex: Int = -1, random: Random = Random.Default): FisherYatesShuffleOrder {
            val n = length.coerceAtLeast(0)
            val arr = IntArray(n) { it }
            for (i in n - 1 downTo 1) {
                val j = random.nextInt(i + 1)
                val tmp = arr[i]; arr[i] = arr[j]; arr[j] = tmp
            }
            if (anchorIndex in 0 until n) {
                val pos = arr.indexOf(anchorIndex)
                if (pos > 0) {
                    val tmp = arr[0]; arr[0] = arr[pos]; arr[pos] = tmp
                }
            }
            return fromArray(arr)
        }

        private fun fromArray(arr: IntArray): FisherYatesShuffleOrder {
            val inverse = IntArray(arr.size) { -1 }
            for (pos in arr.indices) {
                val value = arr[pos]
                if (value in inverse.indices) inverse[value] = pos
            }
            return FisherYatesShuffleOrder(arr, inverse)
        }
    }
}

/** Cache entry descriptor for frequency-aware LRU eviction. */
data class CacheEntryMeta(
    val key: String,
    val sizeBytes: Long,
    val lastAccessEpochMs: Long,
    val playCount: Int = 1,
    val pinned: Boolean = false,
)

/**
 * Selects eviction candidates when cached audio exceeds [maxBudgetBytes].
 * Pinned/offline-saved entries are never evicted; remaining entries are scored
 * by recency and play frequency.
 */
object AdaptiveCacheEvictor {
    fun selectEvictionCandidates(
        entries: List<CacheEntryMeta>,
        maxBudgetBytes: Long,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): List<String> {
        val total = entries.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        if (total <= maxBudgetBytes) return emptyList()
        var bytesToFree = total - maxBudgetBytes.coerceAtLeast(0L)
        val candidates = entries
            .filterNot { it.pinned }
            .sortedBy { entry ->
                val ageHours = ((nowEpochMs - entry.lastAccessEpochMs).coerceAtLeast(0L)) / 3_600_000.0
                val freqBonus = entry.playCount.coerceAtLeast(1) * 18.0
                freqBonus - ageHours // Lowest score evicted first
            }
        val evicted = mutableListOf<String>()
        for (c in candidates) {
            if (bytesToFree <= 0L) break
            evicted += c.key
            bytesToFree -= c.sizeBytes.coerceAtLeast(0L)
        }
        return evicted
    }
}
