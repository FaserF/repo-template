// SPDX-License-Identifier: MIT
package de.faserf.nexscore.core

enum class GameCategory {
    SCOREBOARD,
    DIGITAL,
    PARTY_DECK,
    SUDOKU,
}

data class Player(
    val id: String,
    val name: String,
    val avatarColor: String,
    val emoji: String? = null,
    val ownerUid: String? = null,
    val isDeleted: Boolean = false,
)

data class PlayerGroup(
    val id: String,
    val name: String,
    val playerIds: List<String> = emptyList(),
)

data class GameSession(
    val id: String,
    val gameType: String,
    val startTimeIso: String,
    val endTimeIso: String? = null,
    val durationSeconds: Long = 0L,
    val players: List<String> = emptyList(),
    val scores: Map<String, Int> = emptyMap(),
    val gameDataJson: String = "{}",
    val ownerUid: String? = null,
    val completed: Boolean = false,
)

data class LeaderboardEntry(
    val playerId: String,
    val playerName: String,
    val gamesPlayed: Int = 0,
    val wins: Int = 0,
    val totalScore: Int = 0,
    val bestScore: Int = 0,
) {
    val winRate: Double
        get() = if (gamesPlayed > 0) wins.toDouble() / gamesPlayed else 0.0
}

data class GameCatalogEntry(
    val id: String,
    val displayName: String,
    val category: GameCategory,
    val minPlayers: Int,
    val maxPlayers: Int,
    val emoji: String,
    val description: String,
    val isAdult: Boolean = false,
    val supportsOnlineSync: Boolean = true,
)

data class NexScoreBackup(
    val version: Int = CURRENT_BACKUP_VERSION,
    val exportedAtIso: String,
    val players: List<Player> = emptyList(),
    val groups: List<PlayerGroup> = emptyList(),
    val sessions: List<GameSession> = emptyList(),
    val leaderboards: Map<String, List<LeaderboardEntry>> = emptyMap(),
) {
    companion object {
        const val CURRENT_BACKUP_VERSION = 1
    }
}

object GameCatalog {
    /**
     * All 21 experiences across scoreboards (10), digital tables (6),
     * party decks (4), and Sudoku (1).
     */
    val ALL_GAMES: List<GameCatalogEntry> = listOf(
        // Scoreboards (10)
        GameCatalogEntry(
            id = "wizard",
            displayName = "Wizard",
            category = GameCategory.SCOREBOARD,
            minPlayers = 2,
            maxPlayers = 6,
            emoji = "🧙",
            description = "Trick-taking bid and score tracker with standard, lenient, and extreme variants.",
        ),
        GameCatalogEntry(
            id = "qwixx",
            displayName = "Qwixx",
            category = GameCategory.SCOREBOARD,
            minPlayers = 2,
            maxPlayers = 5,
            emoji = "🎲",
            description = "Four-row dice sheet with row locking, misthrows, and mixed variants.",
        ),
        GameCatalogEntry(
            id = "schafkopf",
            displayName = "Schafkopf",
            category = GameCategory.SCOREBOARD,
            minPlayers = 4,
            maxPlayers = 4,
            emoji = "🃏",
            description = "Bavarian trick-taking payout tracker with tariffs, runners, Schneider, and Ramsch.",
        ),
        GameCatalogEntry(
            id = "kniffel",
            displayName = "Kniffel",
            category = GameCategory.SCOREBOARD,
            minPlayers = 2,
            maxPlayers = 8,
            emoji = "🎲",
            description = "Upper and lower section dice scorecard with 35-point bonus and bonus Kniffels.",
        ),
        GameCatalogEntry(
            id = "arschloch",
            displayName = "Arschloch",
            category = GameCategory.SCOREBOARD,
            minPlayers = 2,
            maxPlayers = 8,
            emoji = "👑",
            description = "Rank hierarchy tracker with points and card-exchange prompts between rounds.",
        ),
        GameCatalogEntry(
            id = "darts",
            displayName = "Darts",
            category = GameCategory.SCOREBOARD,
            minPlayers = 1,
            maxPlayers = 8,
            emoji = "🎯",
            description = "X01 (301/501) scorer with double-out rules and checkout suggestions.",
        ),
        GameCatalogEntry(
            id = "phase10",
            displayName = "Phase 10",
            category = GameCategory.SCOREBOARD,
            minPlayers = 2,
            maxPlayers = 6,
            emoji = "🔟",
            description = "Phase progression and penalty point tracker across classic and masters sets.",
        ),
        GameCatalogEntry(
            id = "romme",
            displayName = "Romme",
            category = GameCategory.SCOREBOARD,
            minPlayers = 2,
            maxPlayers = 6,
            emoji = "🂡",
            description = "Meld and penalty score tracker with Hand-Romme doubling support.",
        ),
        GameCatalogEntry(
            id = "generic",
            displayName = "Generic Scoreboard",
            category = GameCategory.SCOREBOARD,
            minPlayers = 1,
            maxPlayers = 16,
            emoji = "🏆",
            description = "Flexible round-by-round and quick-entry scoreboard for any game.",
        ),
        GameCatalogEntry(
            id = "volleyball",
            displayName = "Volleyball",
            category = GameCategory.SCOREBOARD,
            minPlayers = 4,
            maxPlayers = 12,
            emoji = "🏐",
            description = "DVV Bo5, BVV Freizeitliga 3x25, and Beach Bo3 scorer with side-switches and match report.",
        ),
        // Digital games (6)
        GameCatalogEntry(
            id = "wizard_digital",
            displayName = "Wizard Digital",
            category = GameCategory.DIGITAL,
            minPlayers = 3,
            maxPlayers = 6,
            emoji = "🧙",
            description = "Playable digital Wizard card table with trump and bid flow.",
        ),
        GameCatalogEntry(
            id = "qwixx_digital",
            displayName = "Qwixx Digital",
            category = GameCategory.DIGITAL,
            minPlayers = 2,
            maxPlayers = 5,
            emoji = "🎲",
            description = "Interactive digital Qwixx with dice roller and synchronized sheets.",
        ),
        GameCatalogEntry(
            id = "kniffel_digital",
            displayName = "Kniffel Digital",
            category = GameCategory.DIGITAL,
            minPlayers = 1,
            maxPlayers = 8,
            emoji = "🎲",
            description = "Digital dice cup with hold toggles and automatic category scoring.",
        ),
        GameCatalogEntry(
            id = "arschloch_digital",
            displayName = "Arschloch Digital",
            category = GameCategory.DIGITAL,
            minPlayers = 3,
            maxPlayers = 8,
            emoji = "👑",
            description = "Playable shedding card game with automatic rank and card swaps.",
        ),
        GameCatalogEntry(
            id = "phase10_digital",
            displayName = "Phase 10 Digital",
            category = GameCategory.DIGITAL,
            minPlayers = 2,
            maxPlayers = 6,
            emoji = "🔟",
            description = "Digital phase-building card game with meld validation.",
        ),
        GameCatalogEntry(
            id = "romme_digital",
            displayName = "Romme Digital",
            category = GameCategory.DIGITAL,
            minPlayers = 2,
            maxPlayers = 6,
            emoji = "🂡",
            description = "Digital rummy table with draw, discard, and meld laying.",
        ),
        // Party decks (4)
        GameCatalogEntry(
            id = "sipdeck",
            displayName = "SipDeck",
            category = GameCategory.PARTY_DECK,
            minPlayers = 2,
            maxPlayers = 20,
            emoji = "🍺",
            description = "Social party card deck with configurable drink intensity.",
            isAdult = true,
        ),
        GameCatalogEntry(
            id = "buzztap",
            displayName = "BuzzTap",
            category = GameCategory.PARTY_DECK,
            minPlayers = 2,
            maxPlayers = 20,
            emoji = "⚡",
            description = "Fast reaction and dare prompt deck for group nights.",
            isAdult = true,
        ),
        GameCatalogEntry(
            id = "wayquest",
            displayName = "WayQuest",
            category = GameCategory.PARTY_DECK,
            minPlayers = 2,
            maxPlayers = 12,
            emoji = "🗺️",
            description = "Road-trip prompts, spotting challenges, and travel trivia.",
        ),
        GameCatalogEntry(
            id = "factquest",
            displayName = "FactQuest",
            category = GameCategory.PARTY_DECK,
            minPlayers = 1,
            maxPlayers = 20,
            emoji = "❓",
            description = "Curated trivia and surprising-fact question deck.",
        ),
        // Sudoku (1)
        GameCatalogEntry(
            id = "sudoku",
            displayName = "Sudoku",
            category = GameCategory.SUDOKU,
            minPlayers = 1,
            maxPlayers = 1,
            emoji = "🧩",
            description = "Sudoku puzzles with campaign, hints, analyzer, and sharing.",
        ),
    )

    fun byId(id: String): GameCatalogEntry? = ALL_GAMES.firstOrNull { it.id == id }

    fun byCategory(category: GameCategory): List<GameCatalogEntry> =
        ALL_GAMES.filter { it.category == category }
}
