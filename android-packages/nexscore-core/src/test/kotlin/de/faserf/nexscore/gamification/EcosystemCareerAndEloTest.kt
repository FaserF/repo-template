// SPDX-License-Identifier: MIT
package de.faserf.nexscore.gamification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EcosystemCareerAndEloTest {
    @Test
    fun `elo rating updates strictly competitive matches and keeps sum stable for equal k`() {
        val next = EloRatingEngine.updateRatings(
            listOf(
                EloRatingEngine.Participant("a", 1200, rank = 1, competitiveGamesPlayed = 5),
                EloRatingEngine.Participant("b", 1200, rank = 2, competitiveGamesPlayed = 5),
            ),
        )
        assertEquals(1216, next["a"])
        assertEquals(1184, next["b"])
        assertEquals(2400, (next["a"] ?: 0) + (next["b"] ?: 0))
    }

    @Test
    fun `ecosystem bridge caps playtime xp daily and awards wellbeing routine and mascot xp`() {
        val start = PlayerGamificationProfile(playerId = "p1", displayName = "Fabian")
        val r1 = EcosystemCareerBridge.awardEvent(start, EcosystemXpDomain.EXTERNAL_GAME_PLAYTIME, "2026-12-27", "e1", amount = 240)
        assertEquals(90, r1.xpAwarded) // capped at 180 min / 2 = 90 XP
        assertTrue("gamer_headset" in r1.unlockedHatIds)

        val r2 = EcosystemCareerBridge.awardEvent(r1.profile, EcosystemXpDomain.EXTERNAL_GAME_PLAYTIME, "2026-12-27", "e2", amount = 60)
        assertEquals(0, r2.xpAwarded) // daily cap exhausted

        val r3 = EcosystemCareerBridge.awardEvent(r2.profile, EcosystemXpDomain.WELLBEING_FOCUS_STREAK, "2026-12-27", "e3")
        assertEquals(EcosystemCareerBridge.WELLBEING_STREAK_XP, r3.xpAwarded)
        val r4 = EcosystemCareerBridge.awardEvent(r3.profile, EcosystemXpDomain.SMARTHOME_ROUTINE_RUN, "2026-12-27", "e4")
        assertEquals(EcosystemCareerBridge.ROUTINE_RUN_XP, r4.xpAwarded)
        val r5 = EcosystemCareerBridge.awardEvent(r4.profile, EcosystemXpDomain.TAMAGOTCHI_BOND, "2026-12-27", "e5")
        assertEquals(EcosystemCareerBridge.TAMAGOTCHI_BOND_XP, r5.xpAwarded)
        assertTrue(r5.toasts.isNotEmpty())
    }
}
