// SPDX-License-Identifier: MIT
package de.faserf.nexscore.decks

import kotlin.math.floor
import kotlin.math.max

enum class DeckLanguage {
    EN,
    DE,
}

enum class DeckType {
    SIPDECK,
    BUZZTAP,
    WAYQUEST,
    FACTQUEST,
}

enum class DrinkIntensity {
    CHILL,
    NORMAL,
    EXTREME,
    CUSTOM;

    fun calculateSips(baseSips: Int, customMultiplier: Double = 1.0): Int {
        if (baseSips <= 0) return baseSips
        return when (this) {
            CHILL -> max(1, floor(baseSips * 0.5).toInt())
            NORMAL -> baseSips
            EXTREME -> baseSips * 2
            CUSTOM -> max(1, floor(baseSips * customMultiplier).toInt())
        }
    }

    fun hydrationProbability(customMultiplier: Double = 1.0): Double = when (this) {
        CHILL -> 0.05
        NORMAL -> 0.08
        EXTREME -> 0.15
        CUSTOM -> (0.08 * customMultiplier).coerceIn(0.0, 1.0)
    }
}

enum class SipDeckCategory {
    WARM_UP,
    WILD_CARDS,
    FLIRTY,
    BAR_NIGHT,
    LAUGHS,
}

enum class SipDeckTaskTag {
    DARES,
    SOCIAL,
    MESSAGING,
    PHYSICAL,
}

enum class BuzzTapCategory {
    WARMUP,
    PARTY,
    HOT,
    EXTREME,
}

enum class WayQuestCategory {
    DEEP_TALKS,
    WOULD_YOU_RATHER,
    ROAD_CHALLENGES,
    HYPOTHETICALS,
    STORY_STARTERS,
}

enum class FactQuestCategory {
    RANDOM_FACTS,
    DUMB_WAYS_TO_DIE,
}

enum class DeckTargetType {
    SINGLE,
    DUAL,
    EVERYONE,
    MANUAL,
}

data class DeckPlayer(
    val id: String,
    val name: String,
)

data class SipDeckCard(
    val id: String,
    val category: SipDeckCategory,
    val emoji: String,
    val sips: Int,
    val minPlayers: Int,
    val twoPlayerSafe: Boolean,
    val isVirus: Boolean,
    val adultOnly: Boolean,
    val tags: Set<SipDeckTaskTag>,
    val en: String,
    val de: String,
    val explanationEn: String? = null,
    val explanationDe: String? = null,
    val isHydration: Boolean = false,
    val targetIds: List<String> = emptyList(),
    val targetType: DeckTargetType = DeckTargetType.MANUAL,
) {
    fun text(language: DeckLanguage): String = if (language == DeckLanguage.DE) de else en

    fun explanation(language: DeckLanguage): String? =
        if (language == DeckLanguage.DE) explanationDe ?: explanationEn else explanationEn ?: explanationDe
}

data class BuzzTapCard(
    val id: String,
    val category: BuzzTapCategory,
    val emoji: String,
    val sips: Int,
    val minPlayers: Int,
    val twoPlayerSafe: Boolean,
    val adultOnly: Boolean,
    val en: String,
    val de: String,
    val explanationEn: String? = null,
    val explanationDe: String? = null,
    val targetIds: List<String> = emptyList(),
    val targetType: DeckTargetType = DeckTargetType.MANUAL,
) {
    fun text(language: DeckLanguage): String = if (language == DeckLanguage.DE) de else en

    fun explanation(language: DeckLanguage): String? =
        if (language == DeckLanguage.DE) explanationDe ?: explanationEn else explanationEn ?: explanationDe
}

data class WayQuestCard(
    val id: String,
    val category: WayQuestCategory,
    val emoji: String,
    val minPlayers: Int,
    val ttsReady: Boolean,
    val en: String,
    val de: String,
) {
    fun text(language: DeckLanguage): String = if (language == DeckLanguage.DE) de else en
}

data class FactQuestCard(
    val id: String,
    val category: FactQuestCategory,
    val emoji: String,
    val sourceUrl: String,
    val en: String,
    val de: String,
    val explanationEn: String,
    val explanationDe: String,
) {
    fun text(language: DeckLanguage): String = if (language == DeckLanguage.DE) de else en

    fun explanation(language: DeckLanguage): String =
        if (language == DeckLanguage.DE) explanationDe else explanationEn
}

data class HydrationConfig(
    val id: String,
    val emoji: String,
    val en: String,
    val de: String,
    val sipsAdjustedEn: String,
    val sipsAdjustedDe: String,
    val sipsAdjustedEn1: String,
    val sipsAdjustedDe1: String,
) {
    fun toCard(targetPlayerIds: List<String>): SipDeckCard = SipDeckCard(
        id = id,
        category = SipDeckCategory.WARM_UP,
        emoji = emoji,
        sips = 0,
        minPlayers = 1,
        twoPlayerSafe = true,
        isVirus = false,
        adultOnly = false,
        tags = emptySet(),
        en = en,
        de = de,
        isHydration = true,
        targetIds = targetPlayerIds,
        targetType = DeckTargetType.EVERYONE,
    )
}

data class SipDeckFilter(
    val categories: Set<SipDeckCategory> = SipDeckCategory.entries.toSet(),
    val disabledTags: Set<SipDeckTaskTag> = emptySet(),
    val intensity: DrinkIntensity = DrinkIntensity.NORMAL,
    val customIntensityMultiplier: Double = 1.0,
    val twoPlayerSafeOnly: Boolean = false,
    val adultModeEnabled: Boolean = false,
    val enableHydrationCards: Boolean = true,
)

data class SipDeckState(
    val filter: SipDeckFilter = SipDeckFilter(),
    val playedCards: List<SipDeckCard> = emptyList(),
    val seenCardIds: Set<String> = emptySet(),
    val activeViruses: List<SipDeckCard> = emptyList(),
    val playerSips: Map<String, Int> = emptyMap(),
    val canUndo: Boolean = false,
) {
    val currentCard: SipDeckCard? get() = playedCards.lastOrNull()
}

data class BuzzTapState(
    val categories: Set<BuzzTapCategory> = BuzzTapCategory.entries.toSet(),
    val intensity: DrinkIntensity = DrinkIntensity.NORMAL,
    val customIntensityMultiplier: Double = 1.0,
    val twoPlayerSafeOnly: Boolean = false,
    val adultModeEnabled: Boolean = false,
    val playedCards: List<BuzzTapCard> = emptyList(),
    val seenCardIds: Set<String> = emptySet(),
    val playerSips: Map<String, Int> = emptyMap(),
    val canUndo: Boolean = false,
) {
    val currentCard: BuzzTapCard? get() = playedCards.lastOrNull()
}

data class WayQuestState(
    val categories: Set<WayQuestCategory> = WayQuestCategory.entries.toSet(),
    val playedCards: List<WayQuestCard> = emptyList(),
    val seenCardIds: Set<String> = emptySet(),
    val scores: Map<String, Int> = emptyMap(),
    val lastWinnerId: String? = null,
    val canUndo: Boolean = false,
) {
    val currentCard: WayQuestCard? get() = playedCards.lastOrNull()
}

data class FactQuestState(
    val categories: Set<FactQuestCategory> = FactQuestCategory.entries.toSet(),
    val playedCards: List<FactQuestCard> = emptyList(),
    val seenCardIds: Set<String> = emptySet(),
    val canUndo: Boolean = false,
) {
    val currentCard: FactQuestCard? get() = playedCards.lastOrNull()
}
