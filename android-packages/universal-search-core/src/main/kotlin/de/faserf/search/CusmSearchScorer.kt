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

        // Multi-word & alias keyword token scoring
        val words = original.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val keywordTokens = TOKEN_SPLIT.split(normKeywords).filter { it.isNotEmpty() }
        for (word in words) {
            score += when {
                normLabel == word -> 100
                normLabel.startsWith(word) -> 50
                normLabel.contains(word) -> 30
                else -> 0
            }
            var matchedKw = false
            for (token in keywordTokens) {
                when {
                    token == word -> { score += 40; matchedKw = true }
                    token.startsWith(word) -> { score += 25; matchedKw = true }
                    word.startsWith(token) -> { score += 20; matchedKw = true }
                    token.contains(word) -> { score += 15; matchedKw = true }
                    word.contains(token) -> { score += 10; matchedKw = true }
                }
            }
            if (!matchedKw && normKeywords.contains(word)) score += 10
        }
        return score
    }

    fun isSmartModeActive(totalInteractions: Int): Boolean =
        totalInteractions >= LEARNING_THRESHOLD
}
