// SPDX-License-Identifier: MIT
package de.faserf.mediacore.queue

import kotlin.random.Random

/**
 * Artist-spaced Fisher-Yates shuffle order keeping `anchorIndex` pinned at slot 0
 * while minimizing back-to-back tracks from the same normalized artist.
 */
class SmartShuffleOrder internal constructor(
    private val order: IntArray,
    private val positionOf: IntArray,
) {
    val size: Int get() = order.size
    val firstIndex: Int get() = if (order.isEmpty()) -1 else order[0]

    fun nextIndex(currentIndex: Int): Int {
        if (order.isEmpty()) return -1
        if (currentIndex !in positionOf.indices) return order[0]
        val nextPos = (positionOf[currentIndex] + 1) % order.size
        return order[nextPos]
    }

    fun previousIndex(currentIndex: Int): Int {
        if (order.isEmpty()) return -1
        if (currentIndex !in positionOf.indices) return order[order.lastIndex]
        val prevPos = (positionOf[currentIndex] - 1 + order.size) % order.size
        return order[prevPos]
    }

    fun toOrderList(): List<Int> = order.toList()
}

object SmartShuffleEngine {
    fun create(
        artists: List<String>,
        anchorIndex: Int = -1,
        random: Random = Random.Default,
    ): SmartShuffleOrder {
        val n = artists.size
        if (n == 0) return SmartShuffleOrder(IntArray(0), IntArray(0))
        val normArtists = artists.map { it.trim().lowercase().substringBefore(',').substringBefore(" feat").trim() }
        val pool = (0 until n).toMutableList()
        for (i in pool.lastIndex downTo 1) {
            val j = random.nextInt(i + 1)
            val tmp = pool[i]; pool[i] = pool[j]; pool[j] = tmp
        }

        val result = IntArray(n)
        var outIdx = 0
        if (anchorIndex in 0 until n) {
            pool.remove(anchorIndex)
            result[outIdx++] = anchorIndex
        }

        while (pool.isNotEmpty()) {
            val prevArtist = if (outIdx > 0) normArtists[result[outIdx - 1]] else ""
            val pickPos = pool.indexOfFirst { idx ->
                val a = normArtists[idx]
                a.isEmpty() || prevArtist.isEmpty() || a != prevArtist
            }.takeIf { it >= 0 } ?: 0
            result[outIdx++] = pool.removeAt(pickPos)
        }

        val inverse = IntArray(n) { -1 }
        for (pos in result.indices) inverse[result[pos]] = pos
        return SmartShuffleOrder(result, inverse)
    }
}
