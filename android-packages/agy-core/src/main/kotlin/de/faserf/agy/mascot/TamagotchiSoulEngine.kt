// SPDX-License-Identifier: MIT
package de.faserf.agy.mascot

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/**
 * Unlockable cosmetic hats / accessories earned through Friendship Levels 1..10.
 */
enum class MascotHat(val wire: String, val unlockLevel: Int, val labelEn: String, val labelDe: String) {
    SEASONAL_AUTO("seasonal_auto", 1, "Seasonal Auto", "Jahreszeit"),
    NONE("none", 1, "Minimal", "Ohne"),
    PROPELLER_CAP("propeller_cap", 2, "Propeller Cap", "Propellermütze"),
    CYBER_VISOR("cyber_visor", 3, "Cyber Visor", "Cyber-Visor"),
    GAMER_HEADSET("gamer_headset", 3, "Gamer Headset", "Gaming-Headset"),
    DJ_HEADPHONES("dj_headphones", 4, "DJ Headphones", "DJ-Kopfhörer"),
    WIZARD_HAT("wizard_hat", 5, "Wizard Hat", "Zauberhut"),
    PIRATE_BANDANA("pirate_bandana", 6, "Pirate Bandana", "Piratentuch"),
    ASTRONAUT_HELMET("astronaut_helmet", 7, "Astro Dome", "Astro-Helm"),
    GRANDMASTER_CROWN("grandmaster_crown", 7, "GM Crown", "Großmeister-Krone"),
    HALO_CROWN("halo_crown", 8, "Gold Halo", "Heiligenschein"),
    PIXEL_SHADES("pixel_shades", 9, "Pixel Shades", "Pixel-Brille"),
    ROYAL_CROWN("royal_crown", 10, "Royal Crown", "Königskrone");

    fun label(lang: String): String = if (ZeroGGreetings.normalizeLang(lang) == "de") labelDe else labelEn

    companion object {
        fun fromWire(raw: String?): MascotHat = entries.firstOrNull { it.wire == raw } ?: SEASONAL_AUTO
        fun unlockedForLevel(level: Int): Set<MascotHat> = entries.filter { it.unlockLevel <= level }.toSet()
    }
}

/**
 * Persistent cross-device "Shared Soul" state synced between TV & Pixel via HA + backups.
 */
data class TamagotchiSoulState(
    val totalXp: Int = 0,
    val energy: Int = 85,
    val affection: Int = 75,
    val mood: MascotMood = MascotMood.HAPPY,
    val equippedHat: MascotHat = MascotHat.SEASONAL_AUTO,
    val unlockedHats: Set<MascotHat> = setOf(MascotHat.SEASONAL_AUTO, MascotHat.NONE),
    val lastInteractionMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val petCount: Int = 0,
    val cubesFed: Int = 0,
    val lastQuip: String = "",
) {
    val level: Int get() = TamagotchiSoulEngine.levelFromXp(totalXp)
    val xpIntoLevel: Int get() = totalXp - TamagotchiSoulEngine.xpThresholdForLevel(level)
    val xpToNextLevel: Int
        get() = if (level >= 10) 0 else TamagotchiSoulEngine.xpThresholdForLevel(level + 1) - TamagotchiSoulEngine.xpThresholdForLevel(level)

    fun toJson(): String = JSONObject()
        .put("total_xp", totalXp)
        .put("energy", energy)
        .put("affection", affection)
        .put("mood", mood.wire)
        .put("equipped_hat", equippedHat.wire)
        .put("unlocked_hats", JSONArray(unlockedHats.map { it.wire }))
        .put("last_interaction_ms", lastInteractionMs)
        .put("updated_at_ms", updatedAtMs)
        .put("pet_count", petCount)
        .put("cubes_fed", cubesFed)
        .put("last_quip", lastQuip)
        .toString()

    companion object {
        fun fromJson(raw: String?): TamagotchiSoulState {
            if (raw.isNullOrBlank()) return TamagotchiSoulState()
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return TamagotchiSoulState()
            val xp = max(0, obj.optInt("total_xp", 0))
            val lvl = TamagotchiSoulEngine.levelFromXp(xp)
            val arr = obj.optJSONArray("unlocked_hats") ?: JSONArray()
            val unlocked = buildSet {
                addAll(MascotHat.unlockedForLevel(lvl))
                for (i in 0 until arr.length()) add(MascotHat.fromWire(arr.optString(i)))
            }
            val moodRaw = obj.optString("mood", "happy")
            return TamagotchiSoulState(
                totalXp = xp,
                energy = obj.optInt("energy", 85).coerceIn(0, 100),
                affection = obj.optInt("affection", 75).coerceIn(0, 100),
                mood = MascotMood.entries.firstOrNull { it.wire == moodRaw } ?: MascotMood.HAPPY,
                equippedHat = MascotHat.fromWire(obj.optString("equipped_hat")),
                unlockedHats = unlocked,
                lastInteractionMs = obj.optLong("last_interaction_ms", 0L),
                updatedAtMs = obj.optLong("updated_at_ms", 0L),
                petCount = obj.optInt("pet_count", 0),
                cubesFed = obj.optInt("cubes_fed", 0),
                lastQuip = obj.optString("last_quip", ""),
            )
        }
    }
}

/**
 * Pure deterministic Tamagotchi care, mood, XP/leveling, and Shared-Soul CRDT merge engine.
 */
object TamagotchiSoulEngine {
    const val NEGLECT_SULKY_MS = 18L * 3_600L * 1_000L
    private val LEVEL_XP = intArrayOf(0, 0, 50, 120, 220, 350, 520, 740, 1000, 1320, 1700)

    fun xpThresholdForLevel(level: Int): Int = LEVEL_XP[level.coerceIn(1, 10)]

    fun levelFromXp(totalXp: Int): Int {
        var lvl = 1
        for (candidate in 2..10) {
            if (totalXp >= LEVEL_XP[candidate]) lvl = candidate else break
        }
        return lvl
    }

    fun evaluateMood(
        state: TamagotchiSoulState,
        nowMs: Long,
        agentRunning: Boolean = false,
        agentNeedsAttention: Boolean = false,
        allQuotaExhausted: Boolean = false,
        musicPlaying: Boolean = false,
        cinemaPlaying: Boolean = false,
    ): MascotMood = when {
        agentNeedsAttention -> MascotMood.ALERT_AGENT
        cinemaPlaying -> MascotMood.SLEEPY_CINEMA
        musicPlaying -> MascotMood.VIBING_MUSIC
        allQuotaExhausted -> MascotMood.SULKY
        state.lastInteractionMs > 0L && (nowMs - state.lastInteractionMs) >= NEGLECT_SULKY_MS -> MascotMood.SULKY
        state.energy <= 15 -> MascotMood.SULKY
        agentRunning -> MascotMood.FOCUSED
        else -> MascotMood.HAPPY
    }

    fun pet(state: TamagotchiSoulState, nowMs: Long, lang: String = "en"): TamagotchiSoulState {
        val xp = state.totalXp + 12
        val lvl = levelFromXp(xp)
        val unlocked = state.unlockedHats + MascotHat.unlockedForLevel(lvl)
        val wasSulky = state.mood == MascotMood.SULKY
        val nextMood = if (wasSulky && state.energy <= 20) MascotMood.SULKY else MascotMood.HAPPY
        val nextPetCount = state.petCount + 1
        val quip = when {
            lvl > state.level -> if (ZeroGGreetings.normalizeLang(lang) == "de") {
                "LEVEL $lvl erreicht! Neuer Hut freigeschaltet 🎉"
            } else {
                "LEVEL $lvl reached! New hat unlocked 🎉"
            }
            wasSulky -> if (ZeroGGreetings.normalizeLang(lang) == "de") {
                "Hmpf… na gut, das war nett. Nochmal!"
            } else {
                "Hmph… okay, that was nice. Again!"
            }
            else -> rotatedQuip("pet", nextPetCount, lang)
        }
        return state.copy(
            totalXp = xp,
            affection = min(100, state.affection + 15),
            energy = min(100, state.energy + 4),
            mood = nextMood,
            unlockedHats = unlocked,
            lastInteractionMs = nowMs,
            updatedAtMs = nowMs,
            petCount = nextPetCount,
            lastQuip = quip,
        )
    }

    fun feedCodeCube(state: TamagotchiSoulState, nowMs: Long, lang: String = "en"): TamagotchiSoulState {
        val xp = state.totalXp + 25
        val lvl = levelFromXp(xp)
        val unlocked = state.unlockedHats + MascotHat.unlockedForLevel(lvl)
        val nextCubesFed = state.cubesFed + 1
        val quip = if (lvl > state.level) {
            if (ZeroGGreetings.normalizeLang(lang) == "de") {
                "Mjam! Code-Cube! LEVEL $lvl erreicht 🎉"
            } else {
                "Yum! Code Cube! LEVEL $lvl unlocked 🎉"
            }
        } else {
            rotatedQuip("feed", nextCubesFed, lang)
        }
        return state.copy(
            totalXp = xp,
            energy = min(100, state.energy + 30),
            affection = min(100, state.affection + 12),
            mood = MascotMood.HAPPY,
            unlockedHats = unlocked,
            lastInteractionMs = nowMs,
            updatedAtMs = nowMs,
            cubesFed = nextCubesFed,
            lastQuip = quip,
        )
    }

    fun rotatedQuip(kind: String, count: Int, lang: String = "en"): String {
        val de = ZeroGGreetings.normalizeLang(lang) == "de"
        val pool = when (kind) {
            "feed" -> if (de) listOf(
                "Knuspriger Code-Cube! Danke 🚀",
                "Volle Energie — bereit für neue Aufgaben! ⚡",
                "Schmeckt nach frisch kompiliertem Code! ✨",
                "Nom nom! +25 XP aufgeladen.",
            ) else listOf(
                "Crunchy Code Cube! Thank you 🚀",
                "Energized and ready for your next task! ⚡",
                "Tastes like freshly compiled code! ✨",
                "Nom nom! +25 XP charged up.",
            )
            else -> if (de) listOf(
                "Piep! Fühlt sich gut an ✨",
                "Danke für die Aufmerksamkeit! ♥",
                "Schwebt gleich ein Stück höher!",
                "Motivation +15%! Weiter so.",
            ) else listOf(
                "Beep! Floating extra happily ✨",
                "Thanks for the check-in! ♥",
                "Drifting a little higher now!",
                "Morale boosted! Let's go.",
            )
        }
        return pool[kotlin.math.abs(count) % pool.size]
    }

    fun nextUnlockHat(state: TamagotchiSoulState): MascotHat? =
        MascotHat.entries
            .filter { it.unlockLevel > state.level && it !in state.unlockedHats }
            .minByOrNull { it.unlockLevel }

    fun careBonusHint(state: TamagotchiSoulState, lang: String = "en"): String {
        val de = ZeroGGreetings.normalizeLang(lang) == "de"
        if (state.energy <= 20) {
            return if (de) "Wenig Energie — Code-Cube geben" else "Low energy — toss a Code Cube"
        }
        val nextHat = nextUnlockHat(state)
        if (nextHat != null) {
            val remaining = (xpThresholdForLevel(nextHat.unlockLevel) - state.totalXp).coerceAtLeast(0)
            return if (de) "$remaining XP bis ${nextHat.label(lang)}" else "$remaining XP to ${nextHat.label(lang)}"
        }
        return if (de) "Max-Level · Alle Hüte frei" else "Max level · All hats unlocked"
    }

    fun onHealthyAgentRun(state: TamagotchiSoulState, nowMs: Long): TamagotchiSoulState {
        val xp = state.totalXp + 15
        val lvl = levelFromXp(xp)
        return state.copy(
            totalXp = xp,
            unlockedHats = state.unlockedHats + MascotHat.unlockedForLevel(lvl),
            energy = max(10, state.energy - 3),
            updatedAtMs = nowMs,
        )
    }

    fun equipHat(state: TamagotchiSoulState, hat: MascotHat, nowMs: Long): TamagotchiSoulState {
        if (hat !in state.unlockedHats && hat.unlockLevel > state.level) return state
        return state.copy(equippedHat = hat, updatedAtMs = nowMs)
    }

    /**
     * Deterministic conflict-free merge across TV & Pixel devices.
     */
    fun mergeSouls(local: TamagotchiSoulState, remote: TamagotchiSoulState): TamagotchiSoulState {
        val mergedXp = max(local.totalXp, remote.totalXp)
        val lvl = levelFromXp(mergedXp)
        val unlocked = local.unlockedHats + remote.unlockedHats + MascotHat.unlockedForLevel(lvl)
        val winner = if (remote.updatedAtMs > local.updatedAtMs) remote else local
        return TamagotchiSoulState(
            totalXp = mergedXp,
            energy = winner.energy,
            affection = max(local.affection, remote.affection).coerceAtMost(100),
            mood = winner.mood,
            equippedHat = if (winner.equippedHat in unlocked) winner.equippedHat else MascotHat.SEASONAL_AUTO,
            unlockedHats = unlocked,
            lastInteractionMs = max(local.lastInteractionMs, remote.lastInteractionMs),
            updatedAtMs = max(local.updatedAtMs, remote.updatedAtMs),
            petCount = max(local.petCount, remote.petCount),
            cubesFed = max(local.cubesFed, remote.cubesFed),
            lastQuip = winner.lastQuip.ifBlank { local.lastQuip.ifBlank { remote.lastQuip } },
        )
    }

    fun defaultQuip(mood: MascotMood, lang: String = "en"): String {
        val de = ZeroGGreetings.normalizeLang(lang) == "de"
        return when (mood) {
            MascotMood.HAPPY -> if (de) "Alles im grünen Bereich!" else "Zero-G vibes are immaculate!"
            MascotMood.FOCUSED -> if (de) "Ich halte Wache über deine Agenten." else "Watching your active agents closely."
            MascotMood.VIBING_MUSIC -> if (de) "Dieser Beat trägt mich durchs All ♪" else "This track is pure zero-G groove ♪"
            MascotMood.SLEEPY_CINEMA -> if (de) "Psst… Kino-Modus. Ich döse leise." else "Shh… cinema mode. Floating quietly."
            MascotMood.ALERT_AGENT -> if (de) "Hey! Ein Agent braucht kurz dich!" else "Hey! An agent needs your attention!"
            MascotMood.SULKY -> if (de) "Hmpf. Du schaust nie vorbei… fütter mich!" else "Hmph. Ignoring me? Toss me a Code Cube!"
        }
    }
}
