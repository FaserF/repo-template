// SPDX-License-Identifier: MIT
package de.faserf.nexscore.gamification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NexScoreGamificationEngineTest {
    private val engine = NexScoreGamificationEngine()

    @Test
    fun quadraticLevelCurveAndDynamicCap() {
        assertEquals(1, engine.calculateLevel(0))
        assertEquals(2, engine.calculateLevel(250))
        assertEquals(3, engine.calculateLevel(1000))
        assertEquals(0 to 250, engine.getLevelThresholds(1))
        assertEquals(250 to 1000, engine.getLevelThresholds(2))
        assertTrue(engine.getMaxAchievableLevel() > 5)
    }

    @Test
    fun antiRepeatDailyQuestsAndStreaks() {
        val base = PlayerGamificationProfile(playerId = "u1", displayName = "Alice")
        val (day1Profile, qDay1) = engine.getOrGenerateDailyQuests(base, "2026-12-20")
        assertEquals(2, qDay1.size)
        val (_, qDay1Again) = engine.getOrGenerateDailyQuests(day1Profile, "2026-12-20")
        assertEquals(qDay1.map { it.id }, qDay1Again.map { it.id })

        val (_, qDay2) = engine.getOrGenerateDailyQuests(day1Profile, "2026-12-21")
        assertTrue(qDay2.none { d2 -> qDay1.any { it.id == d2.id } })

        assertEquals(1.0, engine.computeStreakMultiplier(1, 1), 0.001)
        assertEquals(1.05, engine.computeStreakMultiplier(2, 1), 0.001)
        assertEquals(1.5, engine.computeStreakMultiplier(20, 1), 0.001)
    }

    @Test
    fun dailyLevelCapPreservesAchievementXp() {
        val start = PlayerGamificationProfile(
            playerId = "cap",
            displayName = "Cap",
            totalXp = 2250,
            level = 4,
            levelTrackingDate = "2026-12-26",
            dayStartLevel = 1,
            levelUpsToday = 3,
        )
        val res = engine.recordMatch(
            start,
            MatchSummary(
                sessionId = "s1",
                gameId = "wizard",
                playedAtIso = "2026-12-26T02:00:00Z",
                dateKey = "2026-12-26",
                won = true,
                hourOfDay = 2,
                perfectGame = true,
            ),
        )
        assertTrue(res.cappedByDailyLimit)
        assertEquals(4, res.profile.level) // capped at dayStartLevel (1) + 3
        assertTrue(res.profile.totalXp > 0) // achievement/quest XP permanently kept
        assertTrue("special_night_owl" in res.profile.unlockedAchievements)
        assertTrue("special_perfect_game" in res.profile.unlockedAchievements)
    }

    @Test
    fun leaderboardsGdprBackfillAndMonotonicMerge() {
        val p1 = engine.backfillSessions(
            PlayerGamificationProfile("p1", "Alice"),
            listOf(
                MatchSummary("m1", "wizard", "2026-12-20T18:00:00Z", "2026-12-20", won = true, score = 120),
                MatchSummary("m2", "wizard", "2026-12-21T18:00:00Z", "2026-12-21", won = true, score = 140),
                MatchSummary("m1", "wizard", "2026-12-20T18:00:00Z", "2026-12-20", won = true, score = 120), // dup
            ),
        )
        assertEquals(2, p1.gamesPlayed)

        val p2 = engine.recordMatch(
            PlayerGamificationProfile("p2", "Bob"),
            MatchSummary("b1", "kniffel", "2026-12-21T19:00:00Z", "2026-12-21", won = false, score = 200),
        ).profile

        val hidden = engine.buildLeaderboard(
            LeaderboardMode.ALLTIME,
            p1.copy(leaderboardOptedIn = false),
            listOf(p1, p2),
        )
        assertFalse(hidden.visible)

        for (mode in listOf(
            LeaderboardMode.ALLTIME,
            LeaderboardMode.SEASON,
            LeaderboardMode.RECENT_30D,
            LeaderboardMode.EFFICIENCY,
            LeaderboardMode.forGame("wizard"),
        )) {
            val board = engine.buildLeaderboard(mode, p1, listOf(p1, p2))
            assertTrue(board.visible)
            assertEquals(1, board.myRank)
        }

        val remote = p1.copy(
            totalXp = p1.totalXp + 500,
            unlockedAchievements = p1.unlockedAchievements + "special_comeback",
            processedSessionIds = p1.processedSessionIds + "m3",
        )
        val merged = engine.mergeProfiles(p1, remote)
        assertEquals(remote.totalXp, merged.totalXp)
        assertTrue("special_comeback" in merged.unlockedAchievements)
        assertTrue("m3" in merged.processedSessionIds)
    }
}
