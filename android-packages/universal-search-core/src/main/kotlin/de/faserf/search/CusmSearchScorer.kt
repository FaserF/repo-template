// SPDX-License-Identifier: MIT
package de.faserf.search

import java.util.Locale

/**
 * Port of FaserF/CUSM CommandPalette / searchConfig.js scoring algorithm:
 * - Exact / prefix / substring / subsequence fuzzy ranking
 * - Keyword & alias token matching
 * - Adaptive learning threshold before switching from static defaults to dynamic habits
 */
object CusmSearchScorer {
    const val LEARNING_THRESHOLD = 20
    private val TOKEN_SPLIT = Regex("[\\s\\-_/\\\\,.:;()]+")

    fun scoreMatch(
        query: String,
        label: String,
        keywords: String = "",
        description: String = "",
        aliases: List<String> = emptyList(),
        isCommandMode: Boolean = false,
        itemIsCommand: Boolean = false,
    ): Int {
        val original = query.trim().lowercase(Locale.ROOT)
        if (original.isEmpty() && !isCommandMode) return 0
        if (isCommandMode && !itemIsCommand) return 0

        val normLabel = label.lowercase(Locale.ROOT)
        val normDesc = description.lowercase(Locale.ROOT)
        val normKeywords = (keywords + " " + aliases.joinToString(" ")).lowercase(Locale.ROOT)
        var score = if (isCommandMode && itemIsCommand) 500 else 0

        if (original.isEmpty()) return score

        // Exact / prefix / substring priority
        score += when {
            normLabel == original -> 5000
            normLabel.startsWith(original) -> 2500
            normLabel.contains(original) -> 800
            original.contains(normLabel) && normLabel.length >= 2 -> 400
            else -> 0
        }

        // Character subsequence fuzzy check
        if (original.length > 2) {
            var i = 0
            var j = 0
            while (i < original.length && j < normLabel.length) {
                if (original[i] == normLabel[j]) i++
                j++
            }
            if (i == original.length) score += 150
        }

        if (normDesc.contains(original)) score += 200

        // Multi-word, bilingual synonym & typo-tolerant alias keyword token scoring
        val words = original.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val labelTokens = TOKEN_SPLIT.split(normLabel).filter { it.isNotEmpty() }
        val keywordTokens = TOKEN_SPLIT.split(normKeywords).filter { it.isNotEmpty() }
        for (word in words) {
            val variants = expandTokenSynonyms(word)
            for (v in variants) {
                val boost = if (v == word) 1.0 else 0.7
                score += (when {
                    normLabel == v -> 100
                    normLabel.startsWith(v) -> 50
                    normLabel.contains(v) -> 30
                    else -> 0
                } * boost).toInt()
                var matchedKw = false
                for (token in keywordTokens) {
                    val delta = when {
                        token == v -> { matchedKw = true; 40 }
                        token.startsWith(v) -> { matchedKw = true; 25 }
                        v.startsWith(token) -> { matchedKw = true; 20 }
                        token.contains(v) -> { matchedKw = true; 15 }
                        v.contains(token) -> { matchedKw = true; 10 }
                        else -> 0
                    }
                    score += (delta * boost).toInt()
                }
                if (!matchedKw && normKeywords.contains(v)) score += (10 * boost).toInt()
            }
            if (word.length >= 4 && score == 0) {
                val maxDist = if (word.length >= 7) 2 else 1
                if (labelTokens.any { it.length >= 3 && boundedEditDistance(word, it, maxDist) <= maxDist }) {
                    score += 120
                } else if (keywordTokens.any { it.length >= 4 && boundedEditDistance(word, it, 1) <= 1 }) {
                    score += 35
                }
            }
        }
        return score
    }

    private val SYNONYMS: Map<String, List<String>> = mapOf(
        "licht" to listOf("light", "lamp", "lampe", "stehlampe"),
        "light" to listOf("licht", "lamp", "lampe"),
        "lights" to listOf("licht", "lamp", "lampe"),
        "lampe" to listOf("light", "licht", "lamp"),
        "einstellungen" to listOf("settings", "config", "preferences"),
        "settings" to listOf("einstellungen", "config", "optionen"),
        "filme" to listOf("movies", "film", "cinema", "jellyfin"),
        "movies" to listOf("filme", "film", "cinema"),
        "serie" to listOf("series", "show", "tv"),
        "serien" to listOf("series", "shows", "tv"),
        "musik" to listOf("music", "song", "album", "spotify"),
        "music" to listOf("musik", "song", "album"),
        "wetter" to listOf("weather", "forecast"),
        "weather" to listOf("wetter", "forecast"),
        "heizung" to listOf("climate", "thermostat", "heating"),
        "fernseher" to listOf("tv", "television", "remote"),
    )

    fun isSmartModeActive(totalInteractions: Int): Boolean =
        totalInteractions >= LEARNING_THRESHOLD

    /** Expands a single normalized query token with bilingual DE/EN synonyms for smarter search. */
    fun expandTokenSynonyms(token: String): List<String> {
        val norm = token.trim().lowercase(Locale.ROOT)
        if (norm.isEmpty()) return emptyList()
        return buildList {
            add(norm)
            SYNONYMS[norm]?.let(::addAll)
        }.distinct()
    }

    /** Bounded Levenshtein distance for typo-tolerant matching (returns maxDist+1 when exceeded). */
    fun boundedEditDistance(a: String, b: String, maxDist: Int = 2): Int {
        if (a == b) return 0
        if (kotlin.math.abs(a.length - b.length) > maxDist) return maxDist + 1
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            var rowMin = curr[0]
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
                if (curr[j] < rowMin) rowMin = curr[j]
            }
            if (rowMin > maxDist) return maxDist + 1
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[b.length]
    }
}
