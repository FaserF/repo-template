package de.faserf.nexscore.digital

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

/** Four generic suits for the 60-card Wizard-style trick-taking deck. */
enum class WizardSuit(val code: String) {
    FLAME("F"),
    FROST("I"),
    EARTH("E"),
    WIND("A"),
}

/** Card roles in the 60-card Wizard deck. */
enum class WizardCardType {
    NORMAL,
    WIZARD,
    JESTER,
}

/** Single card in a Wizard deck. */
data class WizardCard(
    val id: String,
    val type: WizardCardType,
    val suit: WizardSuit? = null,
    val value: Int? = null,
) {
    val shortLabel: String
        get() = when (type) {
            WizardCardType.WIZARD -> "W"
            WizardCardType.JESTER -> "J"
            WizardCardType.NORMAL -> "${suit?.code ?: "?"}${value ?: 0}"
        }
}

/** Phases of a Wizard game. */
enum class WizardPhase {
    BIDDING,
    PLAYING,
    SCORING,
    FINISHED,
}

/** A trick containing cards played in turn order. */
data class WizardTrick(
    val playOrder: List<String> = emptyList(),
    val playedCards: Map<String, WizardCard> = emptyMap(),
) {
    fun addCard(playerId: String, card: WizardCard): WizardTrick =
        copy(playedCards = playedCards + (playerId to card))

    val isComplete: Boolean get() = playOrder.isNotEmpty() && playedCards.size == playOrder.size
}

/** Immutable snapshot of a Wizard game. */
data class WizardState(
    val currentRound: Int,
    val totalRounds: Int,
    val playerOrder: List<String>,
    val currentDealerId: String,
    val currentPlayerId: String,
    val hands: Map<String, List<WizardCard>> = emptyMap(),
    val trumpCard: WizardCard? = null,
    val trumpSuit: WizardSuit? = null,
    val bids: Map<String, Int> = emptyMap(),
    val tricksWon: Map<String, Int> = emptyMap(),
    val currentTrick: WizardTrick = WizardTrick(),
    val completedTricks: List<WizardTrick> = emptyList(),
    val totalScores: Map<String, Int> = emptyMap(),
    val phase: WizardPhase = WizardPhase.BIDDING,
)

/**
 * Digital Wizard engine (60-card deck: 4x13 + 4 Wizards + 4 Jesters).
 * Scoring: exact bid = +20 + 10*tricks; miss = -10*|bid - won|.
 */
class WizardDigitalEngine(
    private val random: Random = Random.Default,
) {
    fun initializeGame(playerIds: List<String>, totalRounds: Int? = null): WizardState {
        require(playerIds.size in 3..6) { "Wizard supports 3 to 6 players." }
        val maxRounds = 60 / playerIds.size
        val rounds = (totalRounds ?: maxRounds).coerceIn(1, maxRounds)
        val initial = WizardState(
            currentRound = 1,
            totalRounds = rounds,
            playerOrder = playerIds,
            currentDealerId = playerIds.first(),
            currentPlayerId = playerIds.first(),
            totalScores = playerIds.associateWith { 0 },
        )
        return dealRound(initial)
    }

    fun dealRound(state: WizardState): WizardState {
        val deck = DeckBuilder.shuffled(DeckBuilder.wizard60(), random)
        val cardsPerPlayer = state.currentRound
        val hands = linkedMapOf<String, List<WizardCard>>()
        var idx = 0
        for (pid in state.playerOrder) {
            hands[pid] = deck.subList(idx, idx + cardsPerPlayer)
            idx += cardsPerPlayer
        }

        val trumpCard = if (idx < deck.size) deck[idx] else null
        val trumpSuit = when (trumpCard?.type) {
            WizardCardType.NORMAL -> trumpCard.suit
            WizardCardType.WIZARD -> chooseTrumpSuit(hands[state.currentDealerId].orEmpty())
            WizardCardType.JESTER, null -> null
        }

        val dealerIdx = state.playerOrder.indexOf(state.currentDealerId)
        val firstBidderIdx = (dealerIdx + 1) % state.playerOrder.size
        val leadOrder = rotatedOrder(state.playerOrder, firstBidderIdx)

        return state.copy(
            hands = hands,
            trumpCard = trumpCard,
            trumpSuit = trumpSuit,
            bids = emptyMap(),
            tricksWon = state.playerOrder.associateWith { 0 },
            currentTrick = WizardTrick(playOrder = leadOrder),
            completedTricks = emptyList(),
            currentPlayerId = state.playerOrder[firstBidderIdx],
            phase = WizardPhase.BIDDING,
        )
    }

    /** Chooses the dealer's strongest suit when a Wizard is flipped as trump. */
    fun chooseTrumpSuit(hand: List<WizardCard>): WizardSuit {
        val counts = WizardSuit.entries.associateWith { suit ->
            val suitCards = hand.filter { it.type == WizardCardType.NORMAL && it.suit == suit }
            suitCards.size * 15 + suitCards.sumOf { it.value ?: 0 }
        }
        return counts.maxByOrNull { it.value }?.key ?: WizardSuit.FLAME
    }

    fun placeBid(state: WizardState, playerId: String, bid: Int): WizardState {
        require(state.phase == WizardPhase.BIDDING) { "Not in bidding phase." }
        require(playerId == state.currentPlayerId) { "Not $playerId's turn to bid." }
        require(bid in 0..state.currentRound) { "Bid must be in 0..${state.currentRound}." }

        val updatedBids = state.bids + (playerId to bid)
        val allPlaced = updatedBids.size == state.playerOrder.size
        if (allPlaced) {
            val dealerIdx = state.playerOrder.indexOf(state.currentDealerId)
            val leaderIdx = (dealerIdx + 1) % state.playerOrder.size
            val leadOrder = rotatedOrder(state.playerOrder, leaderIdx)
            return state.copy(
                bids = updatedBids,
                phase = WizardPhase.PLAYING,
                currentPlayerId = leadOrder.first(),
                currentTrick = WizardTrick(playOrder = leadOrder),
            )
        }
        val nextIdx = (state.playerOrder.indexOf(playerId) + 1) % state.playerOrder.size
        return state.copy(
            bids = updatedBids,
            currentPlayerId = state.playerOrder[nextIdx],
        )
    }

    fun legalPlays(state: WizardState, playerId: String): List<WizardCard> {
        val hand = state.hands[playerId].orEmpty()
        return hand.filter { isValidPlay(state, playerId, it) }
    }

    fun isValidPlay(state: WizardState, playerId: String, card: WizardCard): Boolean {
        val hand = state.hands[playerId] ?: return false
        if (hand.none { it.id == card.id }) return false
        if (card.type == WizardCardType.WIZARD || card.type == WizardCardType.JESTER) return true
        if (state.currentTrick.playedCards.isEmpty()) return true

        val leadSuit = findLeadSuit(state.currentTrick) ?: return true
        val hasLeadSuit = hand.any { it.type == WizardCardType.NORMAL && it.suit == leadSuit }
        return !hasLeadSuit || card.suit == leadSuit
    }

    fun playCard(state: WizardState, playerId: String, card: WizardCard): WizardState {
        require(state.phase == WizardPhase.PLAYING) { "Not in playing phase." }
        require(playerId == state.currentPlayerId) { "Not $playerId's turn to play." }
        require(isValidPlay(state, playerId, card)) { "Illegal play: ${card.shortLabel} by $playerId." }

        val updatedHands = state.hands.mapValues { (pid, hand) ->
            if (pid == playerId) hand.filterNot { it.id == card.id } else hand
        }
        val updatedTrick = state.currentTrick.addCard(playerId, card)
        if (!updatedTrick.isComplete) {
            val nextIdx = (state.playerOrder.indexOf(playerId) + 1) % state.playerOrder.size
            return state.copy(
                hands = updatedHands,
                currentTrick = updatedTrick,
                currentPlayerId = state.playerOrder[nextIdx],
            )
        }

        val winnerId = evaluateTrickWinner(updatedTrick, state.trumpSuit)
        val updatedTricksWon = state.tricksWon.toMutableMap().apply {
            this[winnerId] = (this[winnerId] ?: 0) + 1
        }
        val completed = state.completedTricks + updatedTrick

        if (completed.size == state.currentRound) {
            return scoreRound(
                state.copy(
                    hands = updatedHands,
                    currentTrick = updatedTrick,
                    completedTricks = completed,
                    tricksWon = updatedTricksWon,
                ),
            )
        }

        val winnerIdx = state.playerOrder.indexOf(winnerId)
        return state.copy(
            hands = updatedHands,
            currentTrick = WizardTrick(playOrder = rotatedOrder(state.playerOrder, winnerIdx)),
            completedTricks = completed,
            tricksWon = updatedTricksWon,
            currentPlayerId = winnerId,
        )
    }

    /** Evaluates the winner of a completed trick: first Wizard wins; Jesters never win. */
    fun evaluateTrickWinner(trick: WizardTrick, trumpSuit: WizardSuit?): String {
        var winnerId: String? = null
        var winnerCard: WizardCard? = null
        var leadSuit: WizardSuit? = null

        for (pid in trick.playOrder) {
            val card = trick.playedCards[pid] ?: continue
            if (card.type == WizardCardType.WIZARD) {
                if (winnerCard?.type != WizardCardType.WIZARD) {
                    winnerId = pid
                    winnerCard = card
                }
                continue
            }
            if (card.type == WizardCardType.JESTER) continue
            if (leadSuit == null) leadSuit = card.suit
            if (winnerId == null || winnerCard == null) {
                winnerId = pid
                winnerCard = card
                continue
            }
            if (winnerCard.type == WizardCardType.WIZARD) continue
            if (beats(card, winnerCard, leadSuit, trumpSuit)) {
                winnerId = pid
                winnerCard = card
            }
        }
        return winnerId ?: trick.playOrder.first()
    }

    private fun beats(
        challenger: WizardCard,
        current: WizardCard,
        leadSuit: WizardSuit?,
        trumpSuit: WizardSuit?,
    ): Boolean {
        val cVal = challenger.value ?: 0
        val wVal = current.value ?: 0
        if (trumpSuit != null) {
            val cTrump = challenger.suit == trumpSuit
            val wTrump = current.suit == trumpSuit
            if (cTrump && !wTrump) return true
            if (!cTrump && wTrump) return false
            if (cTrump && wTrump) return cVal > wVal
        }
        if (challenger.suit == current.suit) return cVal > wVal
        return leadSuit != null && challenger.suit == leadSuit && current.suit != leadSuit
    }

    private fun findLeadSuit(trick: WizardTrick): WizardSuit? =
        trick.playOrder.firstNotNullOfOrNull { pid ->
            val card = trick.playedCards[pid]
            if (card?.type == WizardCardType.NORMAL) card.suit else null
        }

    private fun scoreRound(state: WizardState): WizardState {
        val updatedScores = state.totalScores.toMutableMap()
        for (pid in state.playerOrder) {
            val bid = state.bids[pid] ?: 0
            val won = state.tricksWon[pid] ?: 0
            val delta = if (bid == won) 20 + 10 * won else -10 * abs(bid - won)
            updatedScores[pid] = (updatedScores[pid] ?: 0) + delta
        }
        val nextPhase = if (state.currentRound >= state.totalRounds) {
            WizardPhase.FINISHED
        } else {
            WizardPhase.SCORING
        }
        return state.copy(totalScores = updatedScores, phase = nextPhase)
    }

    fun startNextRound(state: WizardState): WizardState {
        require(state.phase == WizardPhase.SCORING) { "Round is not ready to advance." }
        val nextDealerIdx = (state.playerOrder.indexOf(state.currentDealerId) + 1) % state.playerOrder.size
        return dealRound(
            state.copy(
                currentRound = state.currentRound + 1,
                currentDealerId = state.playerOrder[nextDealerIdx],
            ),
        )
    }

    /** AI bot bid heuristic scaled by [difficulty]. */
    fun computeBotBid(
        state: WizardState,
        playerId: String,
        difficulty: BotDifficulty = BotDifficulty.MEDIUM,
    ): Int {
        val hand = state.hands[playerId].orEmpty()
        if (difficulty == BotDifficulty.EASY) {
            return random.nextInt(0, (state.currentRound / 2).coerceAtLeast(1) + 1)
        }
        var expected = 0.0
        val playerCount = state.playerOrder.size.coerceAtLeast(3)
        for (card in hand) {
            expected += when (card.type) {
                WizardCardType.WIZARD -> 0.95
                WizardCardType.JESTER -> 0.0
                WizardCardType.NORMAL -> {
                    val v = card.value ?: 0
                    val isTrump = state.trumpSuit != null && card.suit == state.trumpSuit
                    when {
                        isTrump && v >= 10 -> 0.8
                        isTrump && v >= 6 -> 0.45
                        isTrump -> 0.2
                        v >= 12 -> 0.6 / (playerCount / 3.0)
                        v >= 10 -> 0.3
                        else -> 0.05
                    }
                }
            }
        }
        val bid = expected.roundToInt().coerceIn(0, state.currentRound)
        return if (difficulty == BotDifficulty.HARD) bid else bid.coerceIn(0, state.currentRound)
    }

    /** AI bot card selector honoring legal moves and bid target. */
    fun chooseBotCard(
        state: WizardState,
        playerId: String,
        difficulty: BotDifficulty = BotDifficulty.MEDIUM,
    ): WizardCard {
        val legal = legalPlays(state, playerId)
        require(legal.isNotEmpty()) { "No legal cards available for $playerId." }
        if (difficulty == BotDifficulty.EASY || legal.size == 1) {
            return legal[random.nextInt(legal.size)]
        }

        val wantMore = (state.tricksWon[playerId] ?: 0) < (state.bids[playerId] ?: 0)
        val ranked = legal.sortedBy { cardStrength(it, state.trumpSuit) }

        if (difficulty == BotDifficulty.HARD && state.currentTrick.playedCards.isNotEmpty()) {
            val winning = legal.filter { candidate ->
                val hypothetical = state.currentTrick.addCard(playerId, candidate)
                evaluateTrickWinner(hypothetical, state.trumpSuit) == playerId
            }
            val losing = legal.filterNot { it in winning }
            if (wantMore && winning.isNotEmpty()) {
                return winning.minBy { cardStrength(it, state.trumpSuit) }
            }
            if (!wantMore && losing.isNotEmpty()) {
                return losing.maxBy { cardStrength(it, state.trumpSuit) }
            }
        }
        return if (wantMore) ranked.last() else ranked.first()
    }

    private fun cardStrength(card: WizardCard, trumpSuit: WizardSuit?): Int = when (card.type) {
        WizardCardType.WIZARD -> 100
        WizardCardType.JESTER -> 0
        WizardCardType.NORMAL -> {
            val base = card.value ?: 0
            if (trumpSuit != null && card.suit == trumpSuit) 40 + base else base
        }
    }

    private fun rotatedOrder(order: List<String>, startIdx: Int): List<String> =
        List(order.size) { offset -> order[(startIdx + offset) % order.size] }
}
