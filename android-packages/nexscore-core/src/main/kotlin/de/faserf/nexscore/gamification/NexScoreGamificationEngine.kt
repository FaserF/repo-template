// SPDX-License-Identifier: MIT
package de.faserf.nexscore.gamification

import java.security.MessageDigest
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Pure JVM NexScore Gamification engine ported from CUSM's progression model:
 * - Quadratic leveling (`EXP_FACTOR = 250`) with dynamic max level cap
 * - Daily 3-level-up cap that preserves achievement/quest XP permanently
 * - Play & win streaks with `1.0x..1.5x` XP multiplier
 * - MD5 anti-repeat 2/day Daily Quests
 * - 5 leaderboard modes with GDPR reciprocity
 * - Retroactive session backfill & monotonic CRDT-style union merge
 */
class NexScoreGamificationEngine(
    private val expFactor: Int = EXP_FACTOR,
    private val maxDailyLevelUps: Int = MAX_DAILY_LEVEL_UPS,
) {
    fun calculateLevel(totalXp: Int): Int {
        if (totalXp <= 0) return 1
        return minOf(getMaxAchievableLevel(), 1 + sqrt(totalXp.toDouble() / expFactor).toInt())
    }

    fun getLevelThresholds(level: Int): Pair<Int, Int> {
        val safe = max(1, level)
        val currentMin = (safe - 1) * (safe - 1) * expFactor
        val nextMin = safe * safe * expFactor
        return currentMin to nextMin
    }

    fun getMaxAchievableLevel(): Int =
        1 + sqrt(NexScoreGamificationCatalog.TOTAL_AVAILABLE_XP.toDouble() / expFactor).toInt()

    /** Streak multiplier: +5% per step from streak 2 onward, capped at 1.5x. */
    fun computeStreakMultiplier(playStreak: Int, winStreak: Int): Double {
        val effective = max(playStreak, winStreak)
        if (effective < 2) return 1.0
        val bonus = minOf(0.5, (effective - 1) * 0.05)
        return 1.0 + bonus
    }

    /** Compute transparent match XP breakdown before daily cap handling. */
    fun computeMatchXpBreakdown(
        summary: MatchSummary,
        playStreak: Int,
        winStreak: Int,
    ): MatchXpBreakdown {
        val basePlay = 40
        val winBonus = if (summary.won) 60 else 0
        val podiumBonus = when {
            summary.rank == 1 && summary.playerCount >= 2 -> 25
            summary.rank == 2 && summary.playerCount >= 3 -> 15
            summary.rank == 3 && summary.playerCount >= 4 -> 10
            else -> 0
        }
        val perfBonus = (if (summary.perfectGame) 35 else 0) +
            (if (summary.comebackWin) 25 else 0) +
            minOf(40, summary.exactBids * 8)
        val mult = computeStreakMultiplier(playStreak, winStreak)
        val subtotal = basePlay + winBonus + podiumBonus + perfBonus
        val total = (subtotal * mult).toInt()
        return MatchXpBreakdown(
            basePlayXp = basePlay,
            winBonusXp = winBonus,
            podiumBonusXp = podiumBonus,
            performanceBonusXp = perfBonus,
            streakMultiplier = mult,
            rawSubtotal = subtotal,
            totalXp = total,
        )
    }

    /** Deterministic MD5 anti-repeat selector returning exactly 2 Daily Quests for [todayIso]. */
    fun getOrGenerateDailyQuests(
        profile: PlayerGamificationProfile,
        todayIso: String,
    ): Pair<PlayerGamificationProfile, List<DailyQuestDef>> {
        val pool = NexScoreGamificationCatalog.DAILY_QUESTS
        if (profile.dailyQuestDate == todayIso && profile.dailyQuestIds.size == 2) {
            val resolved = profile.dailyQuestIds.mapNotNull { id -> pool.firstOrNull { it.id == id } }
            if (resolved.size == 2) return profile to resolved
        }

        val avoid = if (profile.dailyQuestDate.isNotEmpty() && profile.dailyQuestDate != todayIso) {
            profile.dailyQuestIds.toSet()
        } else {
            profile.previousDailyQuestIds.toSet()
        }
        val candidates = pool.filterNot { it.id in avoid }.ifEmpty { pool }
        val digest = md5Hex("${profile.playerId}:$todayIso")
        val hashInt = digest.take(12).toLong(16)
        val q1 = candidates[(hashInt % candidates.size).toInt()]
        val remaining = candidates.filterNot { it.id == q1.id }.ifEmpty { pool }
        val q2 = remaining[((hashInt / candidates.size) % remaining.size).toInt()]

        val updated = profile.copy(
            dailyQuestDate = todayIso,
            dailyQuestIds = listOf(q1.id, q2.id),
            previousDailyQuestIds = avoid.toList(),
            dailyStats = emptyMap(),
            completedDailyQuestIds = emptySet(),
        )
        return updated to listOf(q1, q2)
    }

    /** Process a completed match, updating XP, streaks, quests, achievements, cosmetics, and daily level cap. */
    fun recordMatch(
        profile: PlayerGamificationProfile,
        summary: MatchSummary,
    ): GamificationCheckResult {
        if (!profile.gamificationOptedIn || summary.sessionId in profile.processedSessionIds) {
            val zero = MatchXpBreakdown(0, 0, 0, 0, 1.0, 0, 0)
            return GamificationCheckResult(profile, zero, emptyList(), emptyList(), false, false)
        }

        val dayKey = summary.dateKey
        val (questReady, activeQuests) = getOrGenerateDailyQuests(profile, dayKey)

        // Daily level tracking reset
        val trackingDateChanged = questReady.levelTrackingDate != dayKey
        val dayStartLevel = if (trackingDateChanged) questReady.level else questReady.dayStartLevel
        val maxLevelToday = dayStartLevel + maxDailyLevelUps
        val wasLevelCapped = !trackingDateChanged && questReady.levelUpsToday >= maxDailyLevelUps

        // Update play & win streaks
        val nextPlayStreak = updatePlayStreak(questReady.lastPlayDate, dayKey, questReady.currentPlayStreak)
        val nextBestPlay = max(questReady.bestPlayStreak, nextPlayStreak)
        val nextWinStreak = if (summary.won) questReady.currentWinStreak + 1 else 0
        val nextBestWin = max(questReady.bestWinStreak, nextWinStreak)

        // Match XP breakdown (match XP suppressed while daily cap active; quest/achievement XP always kept)
        val breakdown = computeMatchXpBreakdown(summary, nextPlayStreak, nextWinStreak)
        var newTotalXp = questReady.totalXp + if (wasLevelCapped) 0 else breakdown.totalXp
        var newSeasonXp = questReady.seasonXp + if (wasLevelCapped) 0 else breakdown.totalXp
        var newRecent30dXp = questReady.recent30dXp + if (wasLevelCapped) 0 else breakdown.totalXp

        // Update global + per-game + daily stats
        val gameKey = summary.gameId.lowercase()
        val prevPerGame = questReady.perGameStats[gameKey] ?: PerGameStats(gameId = gameKey)
        val nextPerGame = prevPerGame.copy(
            played = prevPerGame.played + 1,
            wins = prevPerGame.wins + if (summary.won) 1 else 0,
            bestScore = max(prevPerGame.bestScore, summary.score),
            totalXp = prevPerGame.totalXp + breakdown.totalXp,
        )
        val nextPerGameMap = questReady.perGameStats + (gameKey to nextPerGame)

        val nextStats = questReady.stats.toMutableMap().apply {
            put("matches_played", (get("matches_played") ?: 0) + 1)
            if (summary.won) put("matches_won", (get("matches_won") ?: 0) + 1)
            put("best_win_streak", nextBestWin)
            put("best_play_streak", nextBestPlay)
            put("exact_bids", (get("exact_bids") ?: 0) + summary.exactBids)
            put("game_${gameKey}_played", nextPerGame.played)
            put("game_${gameKey}_wins", nextPerGame.wins)
            put("unique_games_lifetime", nextPerGameMap.size)
        }

        val nextDailyStats = questReady.dailyStats.toMutableMap().apply {
            put("matches_played", (get("matches_played") ?: 0) + 1)
            if (summary.won) put("matches_won", (get("matches_won") ?: 0) + 1)
            put("game_$gameKey", (get("game_$gameKey") ?: 0) + 1)
            put("exact_bids", (get("exact_bids") ?: 0) + summary.exactBids)
            put("unique_games", count { (k, v) -> k.startsWith("game_") && v > 0 })
        }

        // Evaluate Daily Quests (XP always awarded permanently even when level-capped)
        val completedQuestIds = questReady.completedDailyQuestIds.toMutableSet()
        val newlyCompletedQuests = mutableListOf<DailyQuestDef>()
        for (q in activeQuests) {
            if (q.id in completedQuestIds) continue
            if ((nextDailyStats[q.targetStat] ?: 0) >= q.targetValue) {
                completedQuestIds.add(q.id)
                newlyCompletedQuests.add(q)
                newTotalXp += q.expReward
                newSeasonXp += q.expReward
                newRecent30dXp += q.expReward
            }
        }

        // Evaluate Achievements (XP always awarded permanently even when level-capped)
        val unlockedAch = questReady.unlockedAchievements.toMutableSet()
        val newlyUnlocked = mutableListOf<AchievementDef>()
        fun tryUnlock(id: String) {
            if (id in unlockedAch) return
            val def = NexScoreGamificationCatalog.ACHIEVEMENTS_BY_ID[id] ?: return
            unlockedAch.add(id)
            newlyUnlocked.add(def)
            newTotalXp += def.expReward
            newSeasonXp += def.expReward
            newRecent30dXp += def.expReward
        }

        for (ach in NexScoreGamificationCatalog.ACHIEVEMENTS) {
            if (ach.id in unlockedAch) continue
            val key = ach.statKey ?: continue
            val threshold = ach.threshold ?: continue
            if ((nextStats[key] ?: 0) >= threshold) {
                tryUnlock(ach.id)
            }
        }
        summary.hourOfDay?.let { h ->
            if (h in 0..3) tryUnlock("special_night_owl")
            if (h in 5..6) tryUnlock("special_early_bird")
        }
        if (summary.dayOfWeek == 7) tryUnlock("special_weekend_warrior")
        if (summary.perfectGame) tryUnlock("special_perfect_game")
        if (summary.comebackWin) tryUnlock("special_comeback")

        // Dynamic max level check + daily visible level cap
        var computedLevel = calculateLevel(newTotalXp)
        if (computedLevel >= getMaxAchievableLevel()) {
            tryUnlock("special_max_level")
            computedLevel = calculateLevel(newTotalXp)
        }
        val cappedLevel = minOf(computedLevel, maxLevelToday)
        val levelUpsToday = max(0, cappedLevel - dayStartLevel)
        val cappedByLimit = computedLevel > maxLevelToday || wasLevelCapped

        val unlockedTitles = computeUnlockedTitles(cappedLevel, unlockedAch)
        val unlockedFrames = computeUnlockedFrames(cappedLevel, unlockedAch)

        val updatedProfile = questReady.copy(
            totalXp = newTotalXp,
            seasonXp = newSeasonXp,
            recent30dXp = newRecent30dXp,
            level = cappedLevel,
            gamesPlayed = questReady.gamesPlayed + 1,
            gamesWon = questReady.gamesWon + if (summary.won) 1 else 0,
            currentWinStreak = nextWinStreak,
            bestWinStreak = nextBestWin,
            currentPlayStreak = nextPlayStreak,
            bestPlayStreak = nextBestPlay,
            lastPlayDate = dayKey,
            levelTrackingDate = dayKey,
            dayStartLevel = dayStartLevel,
            levelUpsToday = levelUpsToday,
            dailyStats = nextDailyStats,
            completedDailyQuestIds = completedQuestIds,
            stats = nextStats,
            perGameStats = nextPerGameMap,
            unlockedAchievements = unlockedAch,
            processedSessionIds = questReady.processedSessionIds + summary.sessionId,
            unlockedTitles = unlockedTitles,
            unlockedFrames = unlockedFrames,
        )

        return GamificationCheckResult(
            profile = updatedProfile,
            xpBreakdown = breakdown,
            newlyUnlockedAchievements = newlyUnlocked,
            completedQuests = newlyCompletedQuests,
            leveledUp = cappedLevel > questReady.level,
            cappedByDailyLimit = cappedByLimit,
        )
    }

    /** Idempotently backfill historical sessions ordered chronologically. */
    fun backfillSessions(
        profile: PlayerGamificationProfile,
        sessions: List<MatchSummary>,
    ): PlayerGamificationProfile {
        var current = profile
        for (session in sessions.sortedBy { it.playedAtIso }) {
            current = recordMatch(current, session).profile
        }
        return current
    }

    /** Compute GDPR-reciprocal leaderboards across all 5 modes. */
    fun buildLeaderboard(
        mode: String,
        requester: PlayerGamificationProfile,
        participants: List<PlayerGamificationProfile>,
    ): LeaderboardResult {
        if (!requester.gamificationOptedIn || !requester.leaderboardOptedIn) {
            return LeaderboardResult(
                mode = mode,
                visible = false,
                reason = "Opt in to gamification and leaderboards to view rankings.",
            )
        }
        val eligible = participants.filter { it.gamificationOptedIn && it.leaderboardOptedIn && it.gamesPlayed > 0 }
        val scored: List<Pair<PlayerGamificationProfile, Double>> = when {
            mode == LeaderboardMode.ALLTIME -> eligible.map { it to it.totalXp.toDouble() }
            mode == LeaderboardMode.SEASON -> eligible.map { it to it.seasonXp.toDouble() }
            mode == LeaderboardMode.RECENT_30D -> eligible.map { it to it.recent30dXp.toDouble() }
            mode == LeaderboardMode.EFFICIENCY -> eligible.map {
                val days = max(1, it.accountDaysActive)
                val eff = it.level * 50.0 + (it.totalXp.toDouble() / (days + 1)) * 1.5 + it.gamesPlayed * 2.5
                it to kotlin.math.round(eff * 10.0) / 10.0
            }
            mode.startsWith(LeaderboardMode.GAME_PREFIX) -> {
                val gid = mode.removePrefix(LeaderboardMode.GAME_PREFIX).lowercase()
                eligible.mapNotNull { p ->
                    val gs = p.perGameStats[gid] ?: return@mapNotNull null
                    p to (gs.wins * 100.0 + gs.totalXp * 0.25)
                }
            }
            else -> throw IllegalArgumentException("Unsupported leaderboard mode: $mode")
        }.sortedWith(compareByDescending<Pair<PlayerGamificationProfile, Double>> { it.second }.thenByDescending { it.first.level })

        var rank = 1
        var prevScore: Double? = null
        var myRank: Int? = null
        val entries = scored.mapIndexed { idx, (p, s) ->
            if (prevScore != s) rank = idx + 1
            prevScore = s
            val isMe = p.playerId == requester.playerId
            if (isMe) myRank = rank
            LeaderboardEntry(
                rank = rank,
                playerId = p.playerId,
                displayName = p.displayName,
                level = p.level,
                score = s,
                totalXp = p.totalXp,
                achievementsCount = p.unlockedAchievements.size,
                selectedTitleId = p.selectedTitleId,
                selectedFrameId = p.selectedFrameId,
                isMe = isMe,
            )
        }
        return LeaderboardResult(mode = mode, visible = true, entries = entries, myRank = myRank)
    }

    /** Monotonic CRDT-style union merge preserving progress from offline/multi-device profiles. */
    fun mergeProfiles(local: PlayerGamificationProfile, remote: PlayerGamificationProfile): PlayerGamificationProfile {
        require(local.playerId == remote.playerId) { "Cannot merge profiles with different playerIds." }
        val mergedXp = max(local.totalXp, remote.totalXp)
        val mergedAch = local.unlockedAchievements + remote.unlockedAchievements
        val mergedLevel = max(max(local.level, remote.level), calculateLevel(mergedXp))
        val mergedStats = (local.stats.keys + remote.stats.keys).associateWith { key ->
            max(local.stats[key] ?: 0, remote.stats[key] ?: 0)
        }
        val mergedPerGame = (local.perGameStats.keys + remote.perGameStats.keys).associateWith { gid ->
            val a = local.perGameStats[gid]
            val b = remote.perGameStats[gid]
            when {
                a == null -> b!!
                b == null -> a
                else -> PerGameStats(
                    gameId = gid,
                    played = max(a.played, b.played),
                    wins = max(a.wins, b.wins),
                    bestScore = max(a.bestScore, b.bestScore),
                    totalXp = max(a.totalXp, b.totalXp),
                )
            }
        }
        val mergedTitles = local.unlockedTitles + remote.unlockedTitles + computeUnlockedTitles(mergedLevel, mergedAch)
        val mergedFrames = local.unlockedFrames + remote.unlockedFrames + computeUnlockedFrames(mergedLevel, mergedAch)
        val latestPlayDate = listOfNotNull(local.lastPlayDate, remote.lastPlayDate).maxOrNull()

        return local.copy(
            totalXp = mergedXp,
            seasonXp = max(local.seasonXp, remote.seasonXp),
            recent30dXp = max(local.recent30dXp, remote.recent30dXp),
            level = mergedLevel,
            gamesPlayed = max(local.gamesPlayed, remote.gamesPlayed),
            gamesWon = max(local.gamesWon, remote.gamesWon),
            currentWinStreak = max(local.currentWinStreak, remote.currentWinStreak),
            bestWinStreak = max(local.bestWinStreak, remote.bestWinStreak),
            currentPlayStreak = max(local.currentPlayStreak, remote.currentPlayStreak),
            bestPlayStreak = max(local.bestPlayStreak, remote.bestPlayStreak),
            lastPlayDate = latestPlayDate,
            accountDaysActive = max(local.accountDaysActive, remote.accountDaysActive),
            stats = mergedStats,
            perGameStats = mergedPerGame,
            unlockedAchievements = mergedAch,
            processedSessionIds = local.processedSessionIds + remote.processedSessionIds,
            unlockedTitles = mergedTitles,
            unlockedFrames = mergedFrames,
            selectedTitleId = if (local.selectedTitleId in mergedTitles) local.selectedTitleId else "rookie",
            selectedFrameId = if (local.selectedFrameId in mergedFrames) local.selectedFrameId else "default",
        )
    }

    private fun computeUnlockedTitles(level: Int, unlockedAch: Set<String>): Set<String> =
        NexScoreGamificationCatalog.TITLES
            .filter { level >= it.requiredLevel && (it.requiredAchievementId == null || it.requiredAchievementId in unlockedAch) }
            .map { it.id }
            .toSet()

    private fun computeUnlockedFrames(level: Int, unlockedAch: Set<String>): Set<String> =
        NexScoreGamificationCatalog.FRAMES
            .filter { level >= it.requiredLevel && (it.requiredAchievementId == null || it.requiredAchievementId in unlockedAch) }
            .map { it.id }
            .toSet()

    private fun updatePlayStreak(lastDateIso: String?, todayIso: String, currentStreak: Int): Int {
        if (lastDateIso.isNullOrBlank()) return 1
        if (lastDateIso == todayIso) return max(1, currentStreak)
        return try {
            val delta = ChronoUnit.DAYS.between(LocalDate.parse(lastDateIso), LocalDate.parse(todayIso))
            when {
                delta <= 0L -> max(1, currentStreak)
                delta == 1L -> currentStreak + 1
                else -> 1
            }
        } catch (_: RuntimeException) {
            1
        }
    }

    private fun md5Hex(value: String): String =
        MessageDigest.getInstance("MD5")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    companion object {
        const val EXP_FACTOR = 250
        const val MAX_DAILY_LEVEL_UPS = 3
    }
}
