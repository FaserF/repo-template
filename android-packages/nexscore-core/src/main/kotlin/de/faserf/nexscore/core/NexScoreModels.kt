// SPDX-License-Identifier: MIT
package de.faserf.nexscore.core

enum class GameCategory {
    SCOREBOARD,
    DIGITAL,
    PARTY_DECK,
    BOARD_GAME,
    SUDOKU,
}

enum class CouchInteractionMode(val wire: String) {
    PRIVATE_HAND_OR_MOVE("private_hand_or_move"),
    VIP_REMOTE_AND_SPECTATOR("vip_remote_and_spectator"),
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
    val couchInteractionMode: CouchInteractionMode = CouchInteractionMode.VIP_REMOTE_AND_SPECTATOR,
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
     * All 29 canonical experiences across scoreboards (13), digital tables (7),
     * couch board games (4), party decks (4), and Sudoku (1).
     */
    val ALL_GAMES: List<GameCatalogEntry> = listOf(
        // Scoreboards (13)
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
            id = "skyjo",
            displayName = "Skyjo",
            category = GameCategory.SCOREBOARD,
            minPlayers = 2,
            maxPlayers = 8,
            emoji = "🃏",
            description = "Lowest total score wins with automatic ender-doubling penalty and 100-pt finish.",
        ),
        GameCatalogEntry(
            id = "doppelkopf",
            displayName = "Doppelkopf",
            category = GameCategory.SCOREBOARD,
            minPlayers = 4,
            maxPlayers = 5,
            emoji = "🃏",
            description = "Zero-sum Re vs. Kontra scoring with Solo, Ansagen, Bock, and 5-player sit-out.",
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
            description = "DVV Bo5, BVV Freizeitliga 3x25 scorer with rotation tracking and match report.",
        ),
        GameCatalogEntry(
            id = "volleyball_beach",
            displayName = "Beach Volleyball",
            category = GameCategory.SCOREBOARD,
            minPlayers = 2,
            maxPlayers = 4,
            emoji = "🏖️",
            description = "Beach Bo3 (21/15) scorer with auto side-switch every 7/5 points.",
        ),
        // Digital games (7)
        GameCatalogEntry(
            id = "wizard_digital",
            displayName = "Wizard Digital",
            category = GameCategory.DIGITAL,
            minPlayers = 3,
            maxPlayers = 6,
            emoji = "🧙",
            description = "Playable digital Wizard card table with trump and bid flow.",
            couchInteractionMode = CouchInteractionMode.PRIVATE_HAND_OR_MOVE,
        ),
        GameCatalogEntry(
            id = "qwixx_digital",
            displayName = "Qwixx Digital",
            category = GameCategory.DIGITAL,
            minPlayers = 2,
            maxPlayers = 5,
            emoji = "🎲",
            description = "Interactive digital Qwixx with dice roller and synchronized sheets.",
            couchInteractionMode = CouchInteractionMode.PRIVATE_HAND_OR_MOVE,
        ),
        GameCatalogEntry(
            id = "kniffel_digital",
            displayName = "Kniffel Digital",
            category = GameCategory.DIGITAL,
            minPlayers = 1,
            maxPlayers = 8,
            emoji = "🎲",
            description = "Digital dice cup with hold toggles and automatic category scoring.",
            couchInteractionMode = CouchInteractionMode.PRIVATE_HAND_OR_MOVE,
        ),
        GameCatalogEntry(
            id = "arschloch_digital",
            displayName = "Arschloch Digital",
            category = GameCategory.DIGITAL,
            minPlayers = 3,
            maxPlayers = 8,
            emoji = "👑",
            description = "Playable shedding card game with automatic rank and card swaps.",
            couchInteractionMode = CouchInteractionMode.PRIVATE_HAND_OR_MOVE,
        ),
        GameCatalogEntry(
            id = "phase10_digital",
            displayName = "Phase 10 Digital",
            category = GameCategory.DIGITAL,
            minPlayers = 2,
            maxPlayers = 6,
            emoji = "🔟",
            description = "Digital phase-building card game with meld validation.",
            couchInteractionMode = CouchInteractionMode.PRIVATE_HAND_OR_MOVE,
        ),
        GameCatalogEntry(
            id = "romme_digital",
            displayName = "Romme Digital",
            category = GameCategory.DIGITAL,
            minPlayers = 2,
            maxPlayers = 6,
            emoji = "🂡",
            description = "Digital rummy table with draw, discard, and meld laying.",
            couchInteractionMode = CouchInteractionMode.PRIVATE_HAND_OR_MOVE,
        ),
        GameCatalogEntry(
            id = "schafkopf_digital",
            displayName = "Schafkopf Digital",
            category = GameCategory.DIGITAL,
            minPlayers = 4,
            maxPlayers = 4,
            emoji = "🃏",
            description = "32-card Bavarian trick-taking table with contracts, Rufsau, and AI bots.",
            couchInteractionMode = CouchInteractionMode.PRIVATE_HAND_OR_MOVE,
        ),
        // Couch Board Games (4)
        GameCatalogEntry(
            id = "connect4",
            displayName = "Connect 4",
            category = GameCategory.BOARD_GAME,
            minPlayers = 2,
            maxPlayers = 2,
            emoji = "🔴",
            description = "7x6 vertical disc drop battle with couch multiplayer and AI bots.",
            couchInteractionMode = CouchInteractionMode.PRIVATE_HAND_OR_MOVE,
        ),
        GameCatalogEntry(
            id = "checkers",
            displayName = "Checkers",
            category = GameCategory.BOARD_GAME,
            minPlayers = 2,
            maxPlayers = 2,
            emoji = "⚫",
            description = "8x8 diagonal capture and kinging board game with AI bots.",
            couchInteractionMode = CouchInteractionMode.PRIVATE_HAND_OR_MOVE,
        ),
        GameCatalogEntry(
            id = "reversi",
            displayName = "Reversi",
            category = GameCategory.BOARD_GAME,
            minPlayers = 2,
            maxPlayers = 2,
            emoji = "⚪",
            description = "8x8 disc-flipping strategy classic with positional AI.",
            couchInteractionMode = CouchInteractionMode.PRIVATE_HAND_OR_MOVE,
        ),
        GameCatalogEntry(
            id = "ultimate_ttt",
            displayName = "Ultimate Tic-Tac-Toe",
            category = GameCategory.BOARD_GAME,
            minPlayers = 2,
            maxPlayers = 2,
            emoji = "❎",
            description = "9 nested boards where every move directs your opponent's next sub-board.",
            couchInteractionMode = CouchInteractionMode.PRIVATE_HAND_OR_MOVE,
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
            couchInteractionMode = CouchInteractionMode.PRIVATE_HAND_OR_MOVE,
        ),
    )

    fun byId(id: String): GameCatalogEntry? = ALL_GAMES.firstOrNull { it.id == id }

    fun byCategory(category: GameCategory): List<GameCatalogEntry> =
        ALL_GAMES.filter { it.category == category }
}
