// SPDX-License-Identifier: MIT
package de.faserf.nexscore.gamification

import kotlin.math.min

enum class EcosystemXpDomain(val wire: String) {
    EXTERNAL_GAME_PLAYTIME("external_game_playtime"),
    WELLBEING_FOCUS_STREAK("wellbeing_focus_streak"),
    SMARTHOME_ROUTINE_RUN("smarthome_routine_run"),
    TAMAGOTCHI_BOND("tamagotchi_bond"),
}

data class CareerToastEvent(
    val id: String,
    val kind: String, // achievement | quest | level_up | elo
    val title: String,
    val subtitle: String,
    val xpReward: Int = 0,
)

data class EcosystemAwardResult(
    val profile: PlayerGamificationProfile,
    val xpAwarded: Int,
    val leveledUp: Boolean,
    val unlockedHatIds: List<String>,
    val toasts: List<CareerToastEvent>,
)

/**
 * Cross-app Ecosystem Career bridge awarding Play-Games-style XP, achievements & Tamagotchi
 * gamer hats from installed Android game playtime, Wellbeing streaks, Smart Home routines,
 * and Tamagotchi bonding (anti-AFK daily cap on playtime XP; Elo untouched!).
 */
object EcosystemCareerBridge {
    const val MAX_PLAYTIME_MINUTES_PER_DAY = 180
    const val MINUTES_PER_PLAYTIME_XP = 2
    const val WELLBEING_STREAK_XP = 35
    const val ROUTINE_RUN_XP = 15
    const val TAMAGOTCHI_BOND_XP = 12

    fun awardEvent(
        profile: PlayerGamificationProfile,
        domain: EcosystemXpDomain,
        dateKey: String,
        eventId: String,
        amount: Int = 1,
        engine: NexScoreGamificationEngine = NexScoreGamificationEngine(),
    ): EcosystemAwardResult {
        if (!profile.gamificationOptedIn || eventId in profile.processedSessionIds) {
            return EcosystemAwardResult(profile, 0, false, emptyList(), emptyList())
        }
        val dayKeyStats = profile.dailyStats.toMutableMap()
        val stats = profile.stats.toMutableMap()
        val xp = when (domain) {
            EcosystemXpDomain.EXTERNAL_GAME_PLAYTIME -> {
                val usedKey = "playtime_min_$dateKey"
                val used = dayKeyStats[usedKey] ?: 0
                val allowed = (MAX_PLAYTIME_MINUTES_PER_DAY - used).coerceAtLeast(0)
                val credited = min(allowed, amount.coerceAtLeast(0))
                dayKeyStats[usedKey] = used + credited
                stats["external_playtime_minutes"] = (stats["external_playtime_minutes"] ?: 0) + credited
                credited / MINUTES_PER_PLAYTIME_XP
            }
            EcosystemXpDomain.WELLBEING_FOCUS_STREAK -> {
                stats["wellbeing_streaks"] = (stats["wellbeing_streaks"] ?: 0) + 1
                WELLBEING_STREAK_XP
            }
            EcosystemXpDomain.SMARTHOME_ROUTINE_RUN -> {
                stats["routines_run"] = (stats["routines_run"] ?: 0) + 1
                ROUTINE_RUN_XP
            }
            EcosystemXpDomain.TAMAGOTCHI_BOND -> {
                stats["tamagotchi_bonds"] = (stats["tamagotchi_bonds"] ?: 0) + 1
                TAMAGOTCHI_BOND_XP
            }
        }
        val newXp = profile.totalXp + xp
        val newLevel = engine.calculateLevel(newXp)
        val leveledUp = newLevel > profile.level
        val toasts = mutableListOf<CareerToastEvent>()
        if (xp > 0) {
            toasts += CareerToastEvent(
                id = "eco:$eventId",
                kind = if (leveledUp) "level_up" else "quest",
                title = when (domain) {
                    EcosystemXpDomain.EXTERNAL_GAME_PLAYTIME -> "Playtime Reward"
                    EcosystemXpDomain.WELLBEING_FOCUS_STREAK -> "Focus Streak Bonus"
                    EcosystemXpDomain.SMARTHOME_ROUTINE_RUN -> "Smart Home Mastery"
                    EcosystemXpDomain.TAMAGOTCHI_BOND -> "Mascot Bond"
                },
                subtitle = if (leveledUp) "Reached Level $newLevel" else "Ecosystem Career XP",
                xpReward = xp,
            )
        }
        val hats = buildList {
            if ((stats["external_playtime_minutes"] ?: 0) >= 60 || newLevel >= 3) add("gamer_headset")
            if (newLevel >= 7 || (profile.stats["elo_rating"] ?: EloRatingEngine.BASE_ELO) >= 1350) {
                add("grandmaster_crown")
            }
        }
        val updated = profile.copy(
            totalXp = newXp,
            seasonXp = profile.seasonXp + xp,
            recent30dXp = profile.recent30dXp + xp,
            level = newLevel,
            dailyStats = dayKeyStats,
            stats = stats,
            processedSessionIds = profile.processedSessionIds + eventId,
        )
        return EcosystemAwardResult(updated, xp, leveledUp, hats, toasts)
    }
}
