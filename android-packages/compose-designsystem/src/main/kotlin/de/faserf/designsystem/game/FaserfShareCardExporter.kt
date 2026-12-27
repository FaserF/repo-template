// SPDX-License-Identifier: MIT
package de.faserf.designsystem.game

/** Pure-JVM share card data models shared across Android, Desktop, and Web exports. */
data class FaserfSharePodiumEntry(
    val rank: Int,
    val playerName: String,
    val scoreText: String,
    val emoji: String = "🎮",
)

data class FaserfShareScorecardSpec(
    val gameTitle: String,
    val winnerName: String,
    val subtitle: String = "",
    val entries: List<FaserfSharePodiumEntry>,
    val accentHex: Long = 0xFF7C3AEDL,
    val footerLabel: String = "NexScore · SmartHome Launcher",
)

data class FaserfSharePartyCardSpec(
    val deckTitle: String,
    val categoryLabel: String,
    val promptText: String,
    val subText: String = "",
    val accentHex: Long = 0xFFEC4899L,
    val footerLabel: String = "NexScore Party Deck",
)
