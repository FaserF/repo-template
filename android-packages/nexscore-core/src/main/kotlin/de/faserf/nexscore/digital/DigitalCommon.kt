package de.faserf.nexscore.digital

import org.json.JSONObject
import kotlin.random.Random

/** AI bot skill tiers shared across all digital tabletop simulators. */
enum class BotDifficulty {
    EASY,
    MEDIUM,
    HARD,
}

/** Standard French playing card suits. */
enum class Suit(val symbol: String, val displayName: String) {
    CLUBS("\u2663", "Clubs"),
    SPADES("\u2660", "Spades"),
    HEARTS("\u2665", "Hearts"),
    DIAMONDS("\u2666", "Diamonds"),
}

/** Standard playing card ranks (2 low .. Ace high). */
enum class Rank(val numericValue: Int, val symbol: String, val displayName: String) {
    TWO(2, "2", "2"),
    THREE(3, "3", "3"),
    FOUR(4, "4", "4"),
    FIVE(5, "5", "5"),
    SIX(6, "6", "6"),
    SEVEN(7, "7", "7"),
    EIGHT(8, "8", "8"),
    NINE(9, "9", "9"),
    TEN(10, "10", "10"),
    JACK(11, "J", "Jack"),
    QUEEN(12, "Q", "Queen"),
    KING(13, "K", "King"),
    ACE(14, "A", "Ace"),
}

/** Standard playing card with JSON serialization helpers. */
data class PlayingCard(
    val id: String,
    val suit: Suit,
    val rank: Rank,
) {
    val shortLabel: String get() = "${suit.symbol}${rank.symbol}"
    val displayName: String get() = "${rank.displayName} of ${suit.displayName}"

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("suit", suit.name)
        put("rank", rank.name)
    }

    companion object {
        fun fromJson(json: JSONObject): PlayingCard = PlayingCard(
            id = json.getString("id"),
            suit = Suit.valueOf(json.getString("suit")),
            rank = Rank.valueOf(json.getString("rank")),
        )
    }
}

/** The four Bavarian suits used in Schafkopf (32-card deck). */
enum class BavarianSuit(val symbol: String, val displayName: String, val trumpOrder: Int) {
    EICHEL("E", "Eichel", 4),
    GRAS("G", "Gras", 3),
    HERZ("H", "Herz", 2),
    SCHELLEN("S", "Schellen", 1),
}

/** The eight Bavarian ranks with Schafkopf eye points and non-trump trick order. */
enum class BavarianRank(
    val eyePoints: Int,
    val nonTrumpOrder: Int,
    val symbol: String,
    val displayName: String,
) {
    SIEBEN(0, 1, "7", "7"),
    ACHT(0, 2, "8", "8"),
    NEUN(0, 3, "9", "9"),
    UNTER(2, 4, "U", "Unter"),
    OBER(3, 5, "O", "Ober"),
    KOENIG(4, 6, "K", "Koenig"),
    ZEHN(10, 7, "10", "10"),
    ASS(11, 8, "A", "Ass"),
}

/** A single Bavarian playing card (32-card deck, 120 total eye points). */
data class BavarianCard(
    val id: String,
    val suit: BavarianSuit,
    val rank: BavarianRank,
) {
    val points: Int get() = rank.eyePoints
    val shortLabel: String get() = "${suit.symbol}${rank.symbol}"
    val displayName: String get() = "${suit.displayName} ${rank.displayName}"

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("suit", suit.name)
        put("rank", rank.name)
    }

    companion object {
        fun fromJson(json: JSONObject): BavarianCard = BavarianCard(
            id = json.getString("id"),
            suit = BavarianSuit.valueOf(json.getString("suit")),
            rank = BavarianRank.valueOf(json.getString("rank")),
        )
    }
}

/** Factory helpers for deterministic, reproducible deck construction. */
object DeckBuilder {
    /** Builds a standard 52-card French deck. */
    fun standard52(): List<PlayingCard> = Suit.entries.flatMap { suit ->
        Rank.entries.map { rank ->
            PlayingCard(
                id = "${suit.name.lowercase()}_${rank.name.lowercase()}",
                suit = suit,
                rank = rank,
            )
        }
    }

    /** Builds a standard 32-card Bavarian deck (total eye points = 120). */
    fun bavarian32(): List<BavarianCard> = BavarianSuit.entries.flatMap { suit ->
        BavarianRank.entries.map { rank ->
            BavarianCard(
                id = "${suit.name.lowercase()}_${rank.name.lowercase()}",
                suit = suit,
                rank = rank,
            )
        }
    }

    /** Builds a 60-card Wizard deck (52 suited 1..13 + 4 Wizards + 4 Jesters). */
    fun wizard60(): List<WizardCard> {
        val cards = mutableListOf<WizardCard>()
        var idx = 0
        for (suit in WizardSuit.entries) {
            for (value in 1..13) {
                cards.add(
                    WizardCard(
                        id = "wiz_c_${idx++}",
                        type = WizardCardType.NORMAL,
                        suit = suit,
                        value = value,
                    ),
                )
            }
        }
        repeat(4) { i ->
            cards.add(WizardCard(id = "wiz_w_$i", type = WizardCardType.WIZARD))
        }
        repeat(4) { i ->
            cards.add(WizardCard(id = "wiz_j_$i", type = WizardCardType.JESTER))
        }
        return cards
    }

    /** Returns a shuffled copy using the supplied deterministic [Random]. */
    fun <T> shuffled(cards: List<T>, random: Random): List<T> = cards.shuffled(random)
}
