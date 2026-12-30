// SPDX-License-Identifier: MIT
package de.faserf.shorts

/**
 * Applies [ShortsFeedConfig] provider modes, keyword/creator blocklists, and
 * weighted deficit round-robin interleaving across YouTube Shorts, Instagram Reels, and TikTok.
 * Disabled or empty providers seamlessly cede their slots to active providers.
 */
object ShortsMixPlanner {
    fun filterAndInterleave(
        items: List<ShortItem>,
        config: ShortsFeedConfig,
        filter: ShortFeedFilter = ShortFeedFilter.MIX,
        limit: Int = 40,
    ): List<ShortItem> {
        if (items.isEmpty() || limit <= 0) return emptyList()
        val keywords = config.blockedKeywords.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val creators = config.blockedCreators.map { it.trim().lowercase() }.filter { it.isNotEmpty() }

        val eligible = items.asSequence()
            .filter { filter.matches(it.provider) }
            .filter { config.isNativeFeedEnabled(it.provider) }
            .filterNot { isBlocked(it, keywords, creators) }
            .distinctBy { it.itemKey }
            .toList()

        if (eligible.isEmpty()) return emptyList()
        if (filter != ShortFeedFilter.MIX) {
            return eligible.take(limit)
        }
        return weightedInterleave(eligible, config, limit)
    }

    private fun isBlocked(
        item: ShortItem,
        blockedKeywords: List<String>,
        blockedCreators: List<String>,
    ): Boolean {
        if (blockedCreators.isNotEmpty()) {
            val idLower = item.creatorId.trim().lowercase()
            val nameLower = item.creatorName.trim().lowercase()
            if (blockedCreators.any { it == idLower || (nameLower.isNotEmpty() && nameLower.contains(it)) }) {
                return true
            }
        }
        if (blockedKeywords.isNotEmpty()) {
            val haystack = buildString {
                append(item.title.lowercase())
                append(' ')
                append(item.description.lowercase())
                item.hashtags.forEach {
                    append(' ')
                    append(it.lowercase())
                }
            }
            if (blockedKeywords.any { haystack.contains(it) }) return true
        }
        return false
    }

    private fun weightedInterleave(
        items: List<ShortItem>,
        config: ShortsFeedConfig,
        limit: Int,
    ): List<ShortItem> {
        val queues = ShortProvider.entries.associateWith { p ->
            ArrayDeque(items.filter { it.provider == p })
        }
        val activeWithWeight = ShortProvider.entries.filter {
            queues.getValue(it).isNotEmpty() && config.weightFor(it) > 0
        }
        if (activeWithWeight.isEmpty()) {
            return items.take(limit)
        }
        val rawWeights = activeWithWeight.associateWith { config.weightFor(it).toDouble() }
        val totalWeight = rawWeights.values.sum().coerceAtLeast(1.0)
        val normalized = rawWeights.mapValues { (_, w) -> w / totalWeight }
        val emitted = activeWithWeight.associateWith { 0 }.toMutableMap()
        val result = mutableListOf<ShortItem>()

        while (result.size < limit) {
            val available = activeWithWeight.filter { queues.getValue(it).isNotEmpty() }
            if (available.isEmpty()) break
            val nextIdx = result.size + 1
            val chosen = available.maxByOrNull { provider ->
                val targetShare = normalized.getValue(provider) * nextIdx
                targetShare - emitted.getValue(provider)
            } ?: break
            result += queues.getValue(chosen).removeFirst()
            emitted[chosen] = emitted.getValue(chosen) + 1
        }
        return result
    }
}
