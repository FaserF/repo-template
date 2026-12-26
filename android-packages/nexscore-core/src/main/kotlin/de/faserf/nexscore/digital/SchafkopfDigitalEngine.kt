package de.faserf.nexscore.digital

import kotlin.random.Random

/** Contract types supported in the digital 4-player Schafkopf engine. */
enum class SchafkopfContract(val baseValue: Int, val trumpSuit: BavarianSuit? = null) {
    PASS(0, null),
    SAUSPIEL(10, BavarianSuit.HERZ),
    WENZ(50, null),
    SOLO_EICHEL(50, BavarianSuit.EICHEL),
    SOLO_GRAS(50, BavarianSuit.GRAS),
    SOLO_HERZ(50, BavarianSuit.HERZ),
    SOLO_SCHELLEN(50, BavarianSuit.SCHELLEN),
}

/** Game phases for Schafkopf. */
enum class SchafkopfPhase {
    GAME_SELECT,
    PLAYING,
    SCORING,
}

/** Summary of a completed 8-trick Schafkopf round. */
data class SchafkopfRoundSummary(
    val contract: SchafkopfContract,
    val activePoints: Int,
    val opponentPoints: Int,
    val activeWon: Boolean,
    val schneider: Boolean,
    val schwarz: Boolean,
    val scoreDeltas: Map<String, Int>,
)

/** A 4-card trick in Schafkopf. */
data class SchafkopfTrick(
    val playOrder: List<String> = emptyList(),
    val playedCards: Map<String, BavarianCard> = emptyMap(),
) {
    fun addCard(playerId: String, card: BavarianCard): SchafkopfTrick =
        copy(playedCards = playedCards + (playerId to card))

    val isComplete: Boolean get() = playedCards.size == 4
}

/** Immutable snapshot of a Schafkopf game. */
data class SchafkopfState(
    val playerOrder: List<String>,
    val currentDealerId: String,
    val currentPlayerId: String,
    val contract: SchafkopfContract = SchafkopfContract.PASS,
    val activePlayerId: String? = null,
    val partnerPlayerId: String? = null,
    val calledSuit: BavarianSuit? = null,
    val hands: Map<String, List<BavarianCard>> = emptyMap(),
    val currentTrick: SchafkopfTrick = SchafkopfTrick(),
    val completedTricks: List<SchafkopfTrick> = emptyList(),
    val tricksWon: Map<String, Int> = emptyMap(),
    val pointsWon: Map<String, Int> = emptyMap(),
    val totalScores: Map<String, Int> = emptyMap(),
    val roundNumber: Int = 1,
    val redealCount: Int = 0,
    val phase: SchafkopfPhase = SchafkopfPhase.GAME_SELECT,
    val lastRoundSummary: SchafkopfRoundSummary? = null,
)

/**
 * Digital Schafkopf engine (32-card Bavarian deck, 120 eye points, >= 61 to win).
 * Supports Sauspiel, Wenz, and all four Suit Solos.
 */
class SchafkopfDigitalEngine(
    private val random: Random = Random.Default,
) {
    fun initializeGame(playerIds: List<String>): SchafkopfState {
        require(playerIds.size == 4) { "Schafkopf requires exactly 4 players." }
        val base = SchafkopfState(
            playerOrder = playerIds,
            currentDealerId = playerIds.first(),
            currentPlayerId = playerIds[1],
            totalScores = playerIds.associateWith { 0 },
        )
        return dealRound(base)
    }

    fun dealRound(state: SchafkopfState): SchafkopfState {
        val deck = DeckBuilder.shuffled(DeckBuilder.bavarian32(), random)
        val hands = linkedMapOf<String, List<BavarianCard>>()
        state.playerOrder.forEachIndexed { idx, pid ->
            hands[pid] = deck.subList(idx * 8, (idx + 1) * 8)
        }
        val firstIdx = (state.playerOrder.indexOf(state.currentDealerId) + 1) % 4
        return state.copy(
            hands = hands,
            contract = SchafkopfContract.PASS,
            activePlayerId = null,
            partnerPlayerId = null,
            calledSuit = null,
            currentTrick = SchafkopfTrick(playOrder = rotatedOrder(state.playerOrder, firstIdx)),
            completedTricks = emptyList(),
            tricksWon = state.playerOrder.associateWith { 0 },
            pointsWon = state.playerOrder.associateWith { 0 },
            currentPlayerId = state.playerOrder[firstIdx],
            phase = SchafkopfPhase.GAME_SELECT,
            lastRoundSummary = null,
        )
    }

    /** Returns non-Herz suits eligible to be called in a Sauspiel for the given [hand]. */
    fun callableSauspielSuits(hand: List<BavarianCard>): List<BavarianSuit> =
        listOf(BavarianSuit.EICHEL, BavarianSuit.GRAS, BavarianSuit.SCHELLEN).filter { suit ->
            val hasAce = hand.any { it.suit == suit && it.rank == BavarianRank.ASS }
            val hasSuitCard = hand.any {
                !isTrump(it, SchafkopfContract.SAUSPIEL) && it.suit == suit
            }
            !hasAce && hasSuitCard
        }

    fun selectContract(
        state: SchafkopfState,
        playerId: String,
        contract: SchafkopfContract,
        calledSuit: BavarianSuit? = null,
    ): SchafkopfState {
        require(state.phase == SchafkopfPhase.GAME_SELECT) { "Not in game selection phase." }
        require(playerId == state.currentPlayerId) { "Not $playerId's turn to declare." }

        if (contract != SchafkopfContract.PASS) {
            val resolvedSuit = if (contract == SchafkopfContract.SAUSPIEL) {
                val allowed = callableSauspielSuits(state.hands[playerId].orEmpty())
                require(calledSuit != null && calledSuit in allowed) {
                    "Invalid Sauspiel called suit $calledSuit for $playerId."
                }
                calledSuit
            } else {
                null
            }
            val partnerId = if (contract == SchafkopfContract.SAUSPIEL && resolvedSuit != null) {
                state.playerOrder.firstOrNull { pid ->
                    pid != playerId && state.hands[pid].orEmpty().any {
                        it.suit == resolvedSuit && it.rank == BavarianRank.ASS
                    }
                }
            } else {
                null
            }
            val leaderIdx = (state.playerOrder.indexOf(state.currentDealerId) + 1) % 4
            val leadOrder = rotatedOrder(state.playerOrder, leaderIdx)
            return state.copy(
                contract = contract,
                activePlayerId = playerId,
                partnerPlayerId = partnerId,
                calledSuit = resolvedSuit,
                phase = SchafkopfPhase.PLAYING,
                currentPlayerId = leadOrder.first(),
                currentTrick = SchafkopfTrick(playOrder = leadOrder),
            )
        }

        val dealerIdx = state.playerOrder.indexOf(state.currentDealerId)
        val firstIdx = (dealerIdx + 1) % 4
        val nextIdx = (state.playerOrder.indexOf(playerId) + 1) % 4
        if (nextIdx == firstIdx) {
            return dealRound(
                state.copy(
                    currentDealerId = state.playerOrder[firstIdx],
                    redealCount = state.redealCount + 1,
                ),
            )
        }
        return state.copy(currentPlayerId = state.playerOrder[nextIdx])
    }

    /** True if [card] is a trump card under [contract] (Obers/Unters/Herz rules or Wenz). */
    fun isTrump(card: BavarianCard, contract: SchafkopfContract): Boolean = when (contract) {
        SchafkopfContract.PASS -> false
        SchafkopfContract.WENZ -> card.rank == BavarianRank.UNTER
        else -> card.rank == BavarianRank.OBER ||
            card.rank == BavarianRank.UNTER ||
            card.suit == contract.trumpSuit
    }

    /** Strength ordering among trumps (higher beats lower). */
    fun trumpStrength(card: BavarianCard, contract: SchafkopfContract): Int {
        if (!isTrump(card, contract)) return 0
        if (contract == SchafkopfContract.WENZ) return card.suit.trumpOrder
        return when (card.rank) {
            BavarianRank.OBER -> 100 + card.suit.trumpOrder
            BavarianRank.UNTER -> 50 + card.suit.trumpOrder
            else -> card.rank.nonTrumpOrder
        }
    }

    fun legalPlays(state: SchafkopfState, playerId: String): List<BavarianCard> =
        state.hands[playerId].orEmpty().filter { isValidPlay(state, playerId, it) }

    fun isValidPlay(state: SchafkopfState, playerId: String, card: BavarianCard): Boolean {
        val hand = state.hands[playerId] ?: return false
        if (hand.none { it.id == card.id }) return false
        if (state.contract == SchafkopfContract.PASS) return false
        if (state.currentTrick.playedCards.isEmpty()) return true

        val leadCard = state.currentTrick.playOrder.firstNotNullOfOrNull {
            state.currentTrick.playedCards[it]
        } ?: return true

        val leadIsTrump = isTrump(leadCard, state.contract)
        val cardIsTrump = isTrump(card, state.contract)
        return if (leadIsTrump) {
            val hasTrump = hand.any { isTrump(it, state.contract) }
            !hasTrump || cardIsTrump
        } else {
            val hasLeadSuit = hand.any {
                !isTrump(it, state.contract) && it.suit == leadCard.suit
            }
            !hasLeadSuit || (!cardIsTrump && card.suit == leadCard.suit)
        }
    }

    fun playCard(state: SchafkopfState, playerId: String, card: BavarianCard): SchafkopfState {
        require(state.phase == SchafkopfPhase.PLAYING) { "Not in playing phase." }
        require(playerId == state.currentPlayerId) { "Not $playerId's turn." }
        require(isValidPlay(state, playerId, card)) { "Illegal play ${card.shortLabel} by $playerId." }

        val updatedHands = state.hands.mapValues { (pid, hand) ->
            if (pid == playerId) hand.filterNot { it.id == card.id } else hand
        }
        val updatedTrick = state.currentTrick.addCard(playerId, card)

        if (!updatedTrick.isComplete) {
            val nextIdx = (state.playerOrder.indexOf(playerId) + 1) % 4
            return state.copy(
                hands = updatedHands,
                currentTrick = updatedTrick,
                currentPlayerId = state.playerOrder[nextIdx],
            )
        }

        val winnerId = evaluateTrickWinner(updatedTrick, state.contract)
        val trickPoints = updatedTrick.playedCards.values.sumOf { it.points }
        val updatedTricksWon = state.tricksWon.toMutableMap().apply {
            this[winnerId] = (this[winnerId] ?: 0) + 1
        }
        val updatedPointsWon = state.pointsWon.toMutableMap().apply {
            this[winnerId] = (this[winnerId] ?: 0) + trickPoints
        }
        val completed = state.completedTricks + updatedTrick

        if (completed.size == 8) {
            return scoreRound(
                state.copy(
                    hands = updatedHands,
                    currentTrick = updatedTrick,
                    completedTricks = completed,
                    tricksWon = updatedTricksWon,
                    pointsWon = updatedPointsWon,
                ),
            )
        }

        val winnerIdx = state.playerOrder.indexOf(winnerId)
        return state.copy(
            hands = updatedHands,
            currentTrick = SchafkopfTrick(playOrder = rotatedOrder(state.playerOrder, winnerIdx)),
            completedTricks = completed,
            tricksWon = updatedTricksWon,
            pointsWon = updatedPointsWon,
            currentPlayerId = winnerId,
        )
    }

    fun evaluateTrickWinner(trick: SchafkopfTrick, contract: SchafkopfContract): String {
        var winnerId: String? = null
        var winnerCard: BavarianCard? = null
        for (pid in trick.playOrder) {
            val card = trick.playedCards[pid] ?: continue
            if (winnerId == null || winnerCard == null) {
                winnerId = pid
                winnerCard = card
                continue
            }
            if (beats(card, winnerCard, contract)) {
                winnerId = pid
                winnerCard = card
            }
        }
        return winnerId ?: trick.playOrder.first()
    }

    private fun beats(
        challenger: BavarianCard,
        current: BavarianCard,
        contract: SchafkopfContract,
    ): Boolean {
        val cTrump = isTrump(challenger, contract)
        val wTrump = isTrump(current, contract)
        if (cTrump && !wTrump) return true
        if (!cTrump && wTrump) return false
        if (cTrump && wTrump) return trumpStrength(challenger, contract) > trumpStrength(current, contract)
        return challenger.suit == current.suit &&
            challenger.rank.nonTrumpOrder > current.rank.nonTrumpOrder
    }

    private fun scoreRound(state: SchafkopfState): SchafkopfState {
        val activeTeam = setOfNotNull(state.activePlayerId, state.partnerPlayerId)
        val activePoints = activeTeam.sumOf { state.pointsWon[it] ?: 0 }
        val opponentPoints = 120 - activePoints
        val activeTricks = activeTeam.sumOf { state.tricksWon[it] ?: 0 }

        val activeWon = activePoints >= 61
        val schneider = if (activeWon) activePoints > 90 else activePoints < 31
        val schwarz = if (activeWon) activeTricks == 8 else activeTricks == 0

        val unitValue = state.contract.baseValue + (if (schneider) 10 else 0) + (if (schwarz) 10 else 0)
        val deltas = linkedMapOf<String, Int>()
        val updatedScores = state.totalScores.toMutableMap()

        for (pid in state.playerOrder) {
            val delta = if (state.contract == SchafkopfContract.SAUSPIEL) {
                val sign = if ((pid in activeTeam) == activeWon) 1 else -1
                sign * unitValue
            } else {
                if (pid == state.activePlayerId) {
                    (if (activeWon) 1 else -1) * unitValue * 3
                } else {
                    (if (activeWon) -1 else 1) * unitValue
                }
            }
            deltas[pid] = delta
            updatedScores[pid] = (updatedScores[pid] ?: 0) + delta
        }

        val summary = SchafkopfRoundSummary(
            contract = state.contract,
            activePoints = activePoints,
            opponentPoints = opponentPoints,
            activeWon = activeWon,
            schneider = schneider,
            schwarz = schwarz,
            scoreDeltas = deltas,
        )
        return state.copy(
            totalScores = updatedScores,
            phase = SchafkopfPhase.SCORING,
            lastRoundSummary = summary,
        )
    }

    fun startNextRound(state: SchafkopfState): SchafkopfState {
        require(state.phase == SchafkopfPhase.SCORING) { "Round not finished." }
        val nextDealerIdx = (state.playerOrder.indexOf(state.currentDealerId) + 1) % 4
        return dealRound(
            state.copy(
                roundNumber = state.roundNumber + 1,
                currentDealerId = state.playerOrder[nextDealerIdx],
            ),
        )
    }

    /** AI bot contract selector evaluating trump length, Obers/Unters, and Aces. */
    fun chooseBotContract(
        state: SchafkopfState,
        playerId: String,
        difficulty: BotDifficulty = BotDifficulty.MEDIUM,
    ): Pair<SchafkopfContract, BavarianSuit?> {
        val hand = state.hands[playerId].orEmpty()
        val callable = callableSauspielSuits(hand)

        if (difficulty == BotDifficulty.EASY) {
            val sauspielTrumps = hand.count { isTrump(it, SchafkopfContract.SAUSPIEL) }
            return if (sauspielTrumps >= 4 && callable.isNotEmpty()) {
                SchafkopfContract.SAUSPIEL to callable.first()
            } else {
                SchafkopfContract.PASS to null
            }
        }

        val unters = hand.count { it.rank == BavarianRank.UNTER }
        val nonTrumpAces = hand.count { it.rank == BavarianRank.ASS && it.suit != BavarianSuit.HERZ }
        if (unters >= 3 && nonTrumpAces >= 2) {
            return SchafkopfContract.WENZ to null
        }

        val bestSolo = listOf(
            SchafkopfContract.SOLO_EICHEL,
            SchafkopfContract.SOLO_GRAS,
            SchafkopfContract.SOLO_HERZ,
            SchafkopfContract.SOLO_SCHELLEN,
        ).maxByOrNull { c ->
            hand.count { isTrump(it, c) } * 2 + hand.count { isTrump(it, c) && it.rank == BavarianRank.OBER }
        }
        if (bestSolo != null && hand.count { isTrump(it, bestSolo) } >= 6) {
            return bestSolo to null
        }

        val sauspielTrumps = hand.count { isTrump(it, SchafkopfContract.SAUSPIEL) }
        val obers = hand.count { it.rank == BavarianRank.OBER }
        if (callable.isNotEmpty() && (sauspielTrumps >= 5 || (sauspielTrumps >= 4 && obers >= 2))) {
            val chosen = callable.minByOrNull { suit -> hand.count { it.suit == suit && !isTrump(it, SchafkopfContract.SAUSPIEL) } }
                ?: callable.first()
            return SchafkopfContract.SAUSPIEL to chosen
        }
        return SchafkopfContract.PASS to null
    }

    /** AI bot card play honoring Schafkopf legality and eye-point capture. */
    fun chooseBotCard(
        state: SchafkopfState,
        playerId: String,
        difficulty: BotDifficulty = BotDifficulty.MEDIUM,
    ): BavarianCard {
        val legal = legalPlays(state, playerId)
        require(legal.isNotEmpty()) { "No legal Schafkopf cards for $playerId." }
        if (difficulty == BotDifficulty.EASY || legal.size == 1) {
            return legal[random.nextInt(legal.size)]
        }

        if (state.currentTrick.playedCards.isEmpty()) {
            val highNonTrump = legal.filter { !isTrump(it, state.contract) && it.rank == BavarianRank.ASS }
            if (highNonTrump.isNotEmpty()) return highNonTrump.first()
            return legal.minBy { cardStrength(it, state.contract) }
        }

        val trickPoints = state.currentTrick.playedCards.values.sumOf { it.points }
        val winning = legal.filter { card ->
            evaluateTrickWinner(state.currentTrick.addCard(playerId, card), state.contract) == playerId
        }
        if (trickPoints >= 10 && winning.isNotEmpty()) {
            return winning.minBy { cardStrength(it, state.contract) }
        }
        val lowDump = legal.filterNot { it in winning }
        return if (lowDump.isNotEmpty()) {
            lowDump.minBy { it.points * 10 + cardStrength(it, state.contract) }
        } else {
            winning.minBy { cardStrength(it, state.contract) }
        }
    }

    private fun cardStrength(card: BavarianCard, contract: SchafkopfContract): Int =
        if (isTrump(card, contract)) 100 + trumpStrength(card, contract) else card.rank.nonTrumpOrder

    private fun rotatedOrder(order: List<String>, startIdx: Int): List<String> =
        List(order.size) { offset -> order[(startIdx + offset) % order.size] }
}
