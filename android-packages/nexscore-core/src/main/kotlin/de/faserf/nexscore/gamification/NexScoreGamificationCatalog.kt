// SPDX-License-Identifier: MIT
package de.faserf.nexscore.gamification

/** Difficulty tiers matching the CUSM-adapted NexScore achievement economy. */
enum class AchievementDifficulty(val baseXp: Int) {
    EASY(100),
    MEDIUM(250),
    HARD(600),
    LEGENDARY(2000),
}

/** Supported leaderboard ranking modes (plus dynamic `game:<id>`). */
object LeaderboardMode {
    const val ALLTIME = "alltime"
    const val SEASON = "season"
    const val RECENT_30D = "recent30d"
    const val EFFICIENCY = "efficiency"
    const val ELO = "elo"
    const val GAME_PREFIX = "game:"

    fun forGame(gameId: String): String = "$GAME_PREFIX$gameId"
}

data class AchievementDef(
    val id: String,
    val title: String,
    val description: String,
    val category: String,
    val difficulty: AchievementDifficulty,
    val expReward: Int = difficulty.baseXp,
    val statKey: String? = null,
    val threshold: Int? = null,
    val gameId: String? = null,
)

data class DailyQuestDef(
    val id: String,
    val title: String,
    val description: String,
    val targetStat: String,
    val targetValue: Int,
    val expReward: Int,
)

data class TitleDef(
    val id: String,
    val label: String,
    val requiredLevel: Int = 1,
    val requiredAchievementId: String? = null,
)

data class AvatarFrameDef(
    val id: String,
    val label: String,
    val accentHex: String,
    val requiredLevel: Int = 1,
    val requiredAchievementId: String? = null,
)

data class PerGameStats(
    val gameId: String,
    val played: Int = 0,
    val wins: Int = 0,
    val bestScore: Int = 0,
    val totalXp: Int = 0,
)

data class MatchSummary(
    val sessionId: String,
    val gameId: String,
    val playedAtIso: String,
    val dateKey: String,
    val won: Boolean,
    val rank: Int = 1,
    val playerCount: Int = 2,
    val score: Int = 0,
    val hourOfDay: Int? = null,
    val dayOfWeek: Int? = null, // 1=Mon .. 7=Sun
    val perfectGame: Boolean = false,
    val comebackWin: Boolean = false,
    val exactBids: Int = 0,
)

data class MatchXpBreakdown(
    val basePlayXp: Int,
    val winBonusXp: Int,
    val podiumBonusXp: Int,
    val performanceBonusXp: Int,
    val streakMultiplier: Double,
    val rawSubtotal: Int,
    val totalXp: Int,
)

data class PlayerGamificationProfile(
    val playerId: String,
    val displayName: String,
    val totalXp: Int = 0,
    val seasonXp: Int = 0,
    val level: Int = 1,
    val recent30dXp: Int = 0,
    val gamesPlayed: Int = 0,
    val gamesWon: Int = 0,
    val currentWinStreak: Int = 0,
    val bestWinStreak: Int = 0,
    val currentPlayStreak: Int = 0,
    val bestPlayStreak: Int = 0,
    val lastPlayDate: String? = null,
    val accountDaysActive: Int = 1,
    val levelTrackingDate: String = "",
    val dayStartLevel: Int = 1,
    val levelUpsToday: Int = 0,
    val dailyQuestDate: String = "",
    val dailyQuestIds: List<String> = emptyList(),
    val previousDailyQuestIds: List<String> = emptyList(),
    val dailyStats: Map<String, Int> = emptyMap(),
    val completedDailyQuestIds: Set<String> = emptySet(),
    val stats: Map<String, Int> = emptyMap(),
    val perGameStats: Map<String, PerGameStats> = emptyMap(),
    val unlockedAchievements: Set<String> = emptySet(),
    val processedSessionIds: Set<String> = emptySet(),
    val unlockedTitles: Set<String> = setOf("rookie"),
    val unlockedFrames: Set<String> = setOf("default"),
    val selectedTitleId: String = "rookie",
    val selectedFrameId: String = "default",
    val gamificationOptedIn: Boolean = true,
    val leaderboardOptedIn: Boolean = true,
)

data class GamificationCheckResult(
    val profile: PlayerGamificationProfile,
    val xpBreakdown: MatchXpBreakdown,
    val newlyUnlockedAchievements: List<AchievementDef>,
    val completedQuests: List<DailyQuestDef>,
    val leveledUp: Boolean,
    val cappedByDailyLimit: Boolean,
)

data class LeaderboardEntry(
    val rank: Int,
    val playerId: String,
    val displayName: String,
    val level: Int,
    val score: Double,
    val totalXp: Int,
    val achievementsCount: Int,
    val selectedTitleId: String,
    val selectedFrameId: String,
    val isMe: Boolean = false,
)

data class LeaderboardResult(
    val mode: String,
    val visible: Boolean,
    val reason: String? = null,
    val entries: List<LeaderboardEntry> = emptyList(),
    val myRank: Int? = null,
)

/** Centralized catalog of NexScore quests, achievements, titles, and frames. */
object NexScoreGamificationCatalog {
    val DAILY_QUESTS: List<DailyQuestDef> = listOf(
        DailyQuestDef("q_play_1", "Warm Up", "Finish 1 match in any game", "matches_played", 1, 60),
        DailyQuestDef("q_play_3", "Game Night", "Finish 3 matches today", "matches_played", 3, 140),
        DailyQuestDef("q_win_1", "First Blood", "Win 1 match today", "matches_won", 1, 100),
        DailyQuestDef("q_win_2", "Double Crown", "Win 2 matches today", "matches_won", 2, 180),
        DailyQuestDef("q_unique_2", "All-Rounder", "Play 2 different games today", "unique_games", 2, 120),
        DailyQuestDef("q_wizard_1", "Spellcaster", "Complete 1 Wizard session", "game_wizard", 1, 90),
        DailyQuestDef("q_schafkopf_1", "Bavarian Spirit", "Complete 1 Schafkopf session", "game_schafkopf", 1, 90),
        DailyQuestDef("q_kniffel_1", "Dice Roller", "Complete 1 Kniffel session", "game_kniffel", 1, 80),
        DailyQuestDef("q_qwixx_1", "Cross Master", "Complete 1 Qwixx session", "game_qwixx", 1, 80),
        DailyQuestDef("q_sudoku_1", "Logic Spark", "Complete 1 Sudoku puzzle", "game_sudoku", 1, 95),
        DailyQuestDef("q_arschloch_1", "Court Intrigue", "Complete 1 Arschloch match", "game_arschloch", 1, 85),
        DailyQuestDef("q_exact_bids", "Oracle Touch", "Land 3 exact bids today", "exact_bids", 3, 110),
    )

    val TITLES: List<TitleDef> = listOf(
        TitleDef("rookie", "Table Rookie", requiredLevel = 1),
        TitleDef("contender", "Regular Contender", requiredLevel = 3),
        TitleDef("tactician", "Sharp Tactician", requiredLevel = 6),
        TitleDef("card_shark", "Card Shark", requiredLevel = 10),
        TitleDef("grandmaster", "NexScore Grandmaster", requiredLevel = 15),
        TitleDef("legend", "Living Legend", requiredLevel = 22),
        TitleDef("night_owl", "Midnight Strategist", requiredAchievementId = "special_night_owl"),
        TitleDef("early_bird", "Dawn Challenger", requiredAchievementId = "special_early_bird"),
        TitleDef("streak_master", "Unstoppable", requiredAchievementId = "win_streak_5"),
        TitleDef("perfectionist", "Flawless Victor", requiredAchievementId = "special_perfect_game"),
    )

    val FRAMES: List<AvatarFrameDef> = listOf(
        AvatarFrameDef("default", "Slate", "#64748B", requiredLevel = 1),
        AvatarFrameDef("emerald", "Emerald", "#10B981", requiredLevel = 4),
        AvatarFrameDef("cobalt", "Cobalt", "#3B82F6", requiredLevel = 8),
        AvatarFrameDef("amber", "Amber Gold", "#F59E0B", requiredLevel = 12),
        AvatarFrameDef("crimson", "Crimson Crown", "#EF4444", requiredAchievementId = "win_streak_5"),
        AvatarFrameDef("prism", "Prismatic Mythic", "#A855F7", requiredAchievementId = "special_max_level"),
    )

    val ACHIEVEMENTS: List<AchievementDef> by lazy { buildAchievements() }

    val ACHIEVEMENTS_BY_ID: Map<String, AchievementDef> by lazy {
        ACHIEVEMENTS.associateBy { it.id }
    }

    val TOTAL_AVAILABLE_XP: Int by lazy { ACHIEVEMENTS.sumOf { it.expReward } }

    private fun buildAchievements(): List<AchievementDef> = buildList {
        // Tiered match counters
        listOf(1, 5, 10, 25, 50, 100).forEachIndexed { idx, th ->
            val diff = tierDifficulty(idx)
            add(AchievementDef("games_$th", "Veteran ${roman(idx + 1)}", "Play $th matches", "Progression", diff, statKey = "matches_played", threshold = th))
        }
        listOf(1, 5, 10, 25, 50).forEachIndexed { idx, th ->
            val diff = tierDifficulty(idx)
            add(AchievementDef("wins_$th", "Champion ${roman(idx + 1)}", "Win $th matches", "Victory", diff, statKey = "matches_won", threshold = th))
        }
        listOf(3, 5, 10).forEachIndexed { idx, th ->
            add(AchievementDef("win_streak_$th", "Hot Streak $th", "Win $th matches in a row", "Streaks", tierDifficulty(idx + 1), statKey = "best_win_streak", threshold = th))
        }
        listOf(3, 7, 14, 30).forEachIndexed { idx, th ->
            add(AchievementDef("play_streak_$th", "Daily Ritual $th", "Play $th consecutive days", "Streaks", tierDifficulty(idx), statKey = "best_play_streak", threshold = th))
        }
        listOf(5, 20, 50).forEachIndexed { idx, th ->
            add(AchievementDef("exact_bids_$th", "Seer ${roman(idx + 1)}", "Nail $th exact bids", "Precision", tierDifficulty(idx + 1), statKey = "exact_bids", threshold = th))
        }

        // Per-game mastery
        val games = listOf(
            "wizard" to "Wizard",
            "schafkopf" to "Schafkopf",
            "kniffel" to "Kniffel",
            "qwixx" to "Qwixx",
            "arschloch" to "Arschloch",
            "phase10" to "Phase 10",
            "romme" to "Romme",
            "sudoku" to "Sudoku",
            "party" to "Party Decks",
        )
        for ((gid, label) in games) {
            add(AchievementDef("game_${gid}_play_1", "$label Debut", "Play your first $label match", "Games", AchievementDifficulty.EASY, statKey = "game_${gid}_played", threshold = 1, gameId = gid))
            add(AchievementDef("game_${gid}_win_5", "$label Tactician", "Win 5 $label matches", "Games", AchievementDifficulty.MEDIUM, statKey = "game_${gid}_wins", threshold = 5, gameId = gid))
            add(AchievementDef("game_${gid}_win_20", "$label Master", "Win 20 $label matches", "Games", AchievementDifficulty.HARD, statKey = "game_${gid}_wins", threshold = 20, gameId = gid))
        }

        // Special milestones & Easter eggs
        add(AchievementDef("special_night_owl", "Night Owl", "Finish a match between 00:00 and 04:00", "Special", AchievementDifficulty.EASY))
        add(AchievementDef("special_early_bird", "Early Bird", "Finish a match between 05:00 and 07:00", "Special", AchievementDifficulty.EASY))
        add(AchievementDef("special_weekend_warrior", "Weekend Warrior", "Finish a match on Sunday", "Special", AchievementDifficulty.EASY))
        add(AchievementDef("special_perfect_game", "Flawless Victory", "Complete a zero-mistake match", "Special", AchievementDifficulty.HARD))
        add(AchievementDef("special_comeback", "Comeback Kid", "Win from behind", "Special", AchievementDifficulty.MEDIUM))
        add(AchievementDef("special_explorer", "Polymath", "Play 5 distinct game types", "Special", AchievementDifficulty.MEDIUM, statKey = "unique_games_lifetime", threshold = 5))
        add(AchievementDef("special_max_level", "Apex Player", "Reach the dynamic max level cap", "Special", AchievementDifficulty.LEGENDARY))
    }

    private fun tierDifficulty(index: Int): AchievementDifficulty = when {
        index <= 1 -> AchievementDifficulty.EASY
        index <= 3 -> AchievementDifficulty.MEDIUM
        index == 4 -> AchievementDifficulty.HARD
        else -> AchievementDifficulty.LEGENDARY
    }

    private fun roman(n: Int): String = when (n) {
        1 -> "I"; 2 -> "II"; 3 -> "III"; 4 -> "IV"; 5 -> "V"; 6 -> "VI"; else -> n.toString()
    }
}
