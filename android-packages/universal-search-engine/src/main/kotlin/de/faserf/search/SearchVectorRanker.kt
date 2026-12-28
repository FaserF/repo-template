// SPDX-License-Identifier: MIT
package de.faserf.search

import java.util.Locale
import kotlin.math.sqrt

/**
 * Lightweight deterministic on-device vector similarity ranker using hashed
 * word tokens + character 3-grams with L2-normalized dense embeddings (64 dims).
 * Embeds both queries AND items for zero-latency semantic overlap scoring on JVM/Android.
 */
object SearchVectorRanker {
    const val VECTOR_DIMS = 64
    private val TOKEN_SPLIT = Regex("[^a-z0-9äöüß]+")

    fun embed(text: String): FloatArray {
        val vec = FloatArray(VECTOR_DIMS)
        val norm = text.trim().lowercase(Locale.ROOT)
        if (norm.isEmpty()) return vec

        val tokens = TOKEN_SPLIT.split(norm).filter { it.isNotEmpty() }
        for (tok in tokens) {
            val expanded = CusmSearchScorer.expandTokenSynonyms(tok)
            for (v in expanded) {
                addHashed(vec, "w:$v", if (v == tok) 2.0f else 1.2f)
            }
            if (tok.length >= 3) {
                for (i in 0..(tok.length - 3)) {
                    addHashed(vec, "g:${tok.substring(i, i + 3)}", 1.0f)
                }
            } else {
                addHashed(vec, "g:$tok", 1.0f)
            }
        }
        return normalize(vec)
    }

    /** Builds a canonical text signature for embedding any [UniversalSearchItem]. */
    fun itemSignature(item: UniversalSearchItem): String = buildString {
        append(item.title)
        if (item.subtitle.isNotBlank()) append(' ').append(item.subtitle)
        item.badge?.takeIf { it.isNotBlank() }?.let { append(' ').append(it) }
        append(' ').append(item.scope.id)
    }

    /** Computes semantic cosine similarity combining query->item overlap and optional learned centroid. */
    fun semanticSimilarity(
        query: String,
        item: UniversalSearchItem,
        learnedQueryCentroid: FloatArray? = null,
    ): Double {
        val qVec = embed(query)
        val itemSim = cosineSimilarity(qVec, embed(itemSignature(item)))
        val centroidSim = cosineSimilarity(qVec, learnedQueryCentroid)
        return maxOf(itemSim * 0.85, centroidSim)
    }

    /** Exponential moving update of an item's learned query centroid vector. */
    fun updateCentroid(existing: FloatArray?, queryVector: FloatArray, weight: Float = 0.35f): FloatArray {
        val out = FloatArray(VECTOR_DIMS)
        if (existing == null || existing.size != VECTOR_DIMS) {
            return queryVector.copyOf()
        }
        val keep = 1.0f - weight.coerceIn(0.05f, 1.0f)
        for (i in 0 until VECTOR_DIMS) {
            out[i] = existing[i] * keep + queryVector[i] * weight
        }
        return normalize(out)
    }

    fun cosineSimilarity(a: FloatArray?, b: FloatArray?): Double {
        if (a == null || b == null || a.size != VECTOR_DIMS || b.size != VECTOR_DIMS) return 0.0
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in 0 until VECTOR_DIMS) {
            val av = a[i].toDouble()
            val bv = b[i].toDouble()
            dot += av * bv
            normA += av * av
            normB += bv * bv
        }
        if (normA <= 1e-12 || normB <= 1e-12) return 0.0
        return (dot / (sqrt(normA) * sqrt(normB))).coerceIn(0.0, 1.0)
    }

    /** Encodes a float vector compactly for JSON persistence (2-decimal rounding). */
    fun toCompactList(vec: FloatArray): List<Double> =
        vec.map { Math.round(it.toDouble() * 100.0) / 100.0 }

    private fun addHashed(vec: FloatArray, feature: String, weight: Float) {
        var h = 0x811c9dc5.toInt()
        for (ch in feature) {
            h = h xor ch.code
            h *= 0x01000193
        }
        val idx = (h and 0x7fffffff) % VECTOR_DIMS
        val sign = if ((h and 1) == 0) 1.0f else -1.0f
        vec[idx] += sign * weight
    }

    private fun normalize(vec: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in vec) sumSq += v * v
        if (sumSq <= 1e-12) return vec
        val inv = (1.0 / sqrt(sumSq)).toFloat()
        for (i in vec.indices) vec[i] *= inv
        return vec
    }
}
