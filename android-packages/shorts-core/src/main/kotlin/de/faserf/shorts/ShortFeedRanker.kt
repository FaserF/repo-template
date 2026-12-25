// SPDX-License-Identifier: MIT
package de.faserf.shorts

import kotlin.math.max
import kotlin.random.Random

/**
 * Ranks short-form candidates using the local 256-dim vector engine, optional semantic
 * or PG18 pgvector similarity boosts, Maximal Marginal Relevance (MMR) diversity,
 * epsilon-greedy exploration, and unified Mix-mode provider interleaving.
 */
class ShortFeedRanker(
    private val vectorEngine: OnDeviceShortVectorEngine,
    private val mmrLambda: Float = 0.75f,
    private val explorationEpsilon: Float = 0.15f,
    private val random: Random = Random.Default,
) {
    fun rank(
        candidates: List<ShortItem>,
        filter: ShortFeedFilter = ShortFeedFilter.MIX,
        seenItemKeys: Set<String> = emptySet(),
        remoteSemanticScores: Map<String, Float> = emptyMap(),
        limit: Int = 40,
        nowEpochSec: Long = 0L,
    ): List<ShortItem> {
        val eligible = candidates
            .asSequence()
            .filter { filter.matches(it.provider) }
            .filter { it.itemKey !in seenItemKeys }
            .filterNot { vectorEngine.isBlocked(it) }
            .distinctBy { it.itemKey }
            .toList()
        if (eligible.isEmpty()) return emptyList()

        val vecs = eligible.associate { it.itemKey to vectorEngine.vectorize(it) }
        val baseScores = eligible.associate { item ->
            val local = vectorEngine.score(item, nowEpochSec)
            val remote = remoteSemanticScores[item.itemKey] ?: 0f
            val blended = if (item.itemKey in remoteSemanticScores) {
                (local * 0.65f) + (remote * 0.90f)
            } else {
                local
            }
            item.itemKey to blended
        }

        val diversified = applyMmrWithExploration(eligible, vecs, baseScores, max(1, limit))
        return if (filter == ShortFeedFilter.MIX) {
            interleaveMix(diversified)
        } else {
            diversified
        }
    }

    private fun applyMmrWithExploration(
        eligible: List<ShortItem>,
        vecs: Map<String, FloatArray>,
        baseScores: Map<String, Float>,
        targetCount: Int,
    ): List<ShortItem> {
        val remaining = eligible.toMutableList()
        val selected = mutableListOf<ShortItem>()
        while (remaining.isNotEmpty() && selected.size < targetCount) {
            val pick = if (selected.isNotEmpty() && remaining.size > 2 && random.nextFloat() < explorationEpsilon) {
                remaining[random.nextInt(remaining.size)]
            } else {
                remaining.maxBy { candidate ->
                    val relevance = baseScores[candidate.itemKey] ?: 0f
                    val maxSim = if (selected.isEmpty()) {
                        0f
                    } else {
                        val cVec = vecs.getValue(candidate.itemKey)
                        selected.maxOf { chosen ->
                            val sim = OnDeviceShortVectorEngine.dot(cVec, vecs.getValue(chosen.itemKey))
                            val sameCreatorPenalty = if (candidate.creatorId.isNotBlank() &&
                                candidate.creatorId.equals(chosen.creatorId, ignoreCase = true)
                            ) {
                                0.35f
                            } else {
                                0f
                            }
                            sim + sameCreatorPenalty
                        }
                    }
                    (mmrLambda * relevance) - ((1f - mmrLambda) * maxSim)
                }
            }
            selected += pick
            remaining.remove(pick)
        }
        return selected
    }

    /**
     * Interleaves providers harmoniously in MIX mode, guaranteeing YouTube Shorts as the
     * backbone while weaving in available Instagram Reels and TikTok clips.
     */
    private fun interleaveMix(items: List<ShortItem>): List<ShortItem> {
        val yt = ArrayDeque(items.filter { it.provider == ShortProvider.YOUTUBE })
        val ig = ArrayDeque(items.filter { it.provider == ShortProvider.INSTAGRAM })
        val tt = ArrayDeque(items.filter { it.provider == ShortProvider.TIKTOK })
        if (ig.isEmpty() && tt.isEmpty()) return items

        val out = mutableListOf<ShortItem>()
        while (yt.isNotEmpty() || ig.isNotEmpty() || tt.isNotEmpty()) {
            repeat(2) { if (yt.isNotEmpty()) out += yt.removeFirst() }
            if (ig.isNotEmpty()) out += ig.removeFirst()
            if (yt.isNotEmpty()) out += yt.removeFirst()
            if (tt.isNotEmpty()) out += tt.removeFirst()
        }
        return out
    }
}
