// SPDX-License-Identifier: MIT
package de.faserf.nexscore.gamification

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure-JVM competitive Elo rating engine (1200 baseline, K=32 < 30 games, K=24 >= 30).
 * Supports pairwise multiplayer updates (2..8 players) and calibrated bot ratings.
 */
object EloRatingEngine {
    const val BASE_ELO = 1200
    const val K_PROVISIONAL = 32.0
    const val K_ESTABLISHED = 24.0
    const val PROVISIONAL_MATCHES = 30

    const val BOT_ELO_EASY = 1000
    const val BOT_ELO_MEDIUM = 1200
    const val BOT_ELO_HARD = 1450

    data class Participant(
        val id: String,
        val rating: Int = BASE_ELO,
        val rank: Int, // 1 = winner; equal ranks = draw
        val competitiveGamesPlayed: Int = 0,
    )

    fun expectedScore(ratingA: Int, ratingB: Int): Double =
        1.0 / (1.0 + 10.0.pow((ratingB - ratingA) / 400.0))

    fun kFactor(gamesPlayed: Int): Double =
        if (gamesPlayed < PROVISIONAL_MATCHES) K_PROVISIONAL else K_ESTABLISHED

    /** Returns map of `participant.id -> newRating` for competitive win/loss matches only. */
    fun updateRatings(participants: List<Participant>): Map<String, Int> {
        if (participants.size < 2) return participants.associate { it.id to it.rating }
        val scale = (participants.size - 1).toDouble()
        return participants.associate { a ->
            var delta = 0.0
            val k = kFactor(a.competitiveGamesPlayed) / scale
            for (b in participants) {
                if (a.id == b.id) continue
                val actual = when {
                    a.rank < b.rank -> 1.0
                    a.rank > b.rank -> 0.0
                    else -> 0.5
                }
                delta += k * (actual - expectedScore(a.rating, b.rating))
            }
            a.id to (a.rating + delta.roundToInt()).coerceAtLeast(100)
        }
    }

    fun botElo(difficulty: String): Int = when (difficulty.trim().lowercase()) {
        "easy" -> BOT_ELO_EASY
        "hard" -> BOT_ELO_HARD
        else -> BOT_ELO_MEDIUM
    }
}
