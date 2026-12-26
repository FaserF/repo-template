package de.faserf.nexscore.digital

import kotlin.random.Random

/** Finishing social ranks assigned at the end of an Arschloch round. */
enum class ArschlochRole(val label: String) {
    PRESIDENT("President"),
    VICE_PRESIDENT("Vice President"),
    NEUTRAL("Neutral"),
    VICE_ARSCHLOCH("Vice Bottom"),
    ARSCHLOCH("Bottom"),
}

/** Game phases for Arschloch (President). */
enum class ArschlochPhase {
    PLAYING,
    CARD_SWAP,
    ROUND_END,
}

/** Pending inter-round card transfer between social ranks. */
data class PendingCardSwap(
    val fromPlayerId: String,
    val toPlayerId: String,
    val count: Int,
    val mustGiveBest: Boolean,
)

/** Per-player state in Arschloch. */
data class ArschlochPlayerState(
    val hand: List<PlayingCard> = emptyList(),
    val role: ArschlochRole = ArschlochRole.NEUTRAL,
    val totalPoints: Int = 0,
    val finishPosition: Int = 0,
)

/** Summary of a completed card exchange between roles. */
data class ArschlochExchange(
    val fromPlayerId: String,
    val toPlayerId: String,
    val cards: List<PlayingCard>,
)

/** Immutable snapshot of an Arschloch game. */
data class ArschlochState(
    val playerOrder: List<String>,
    val playerStates: Map<String, ArschlochPlayerState>,
    val currentPlayerId: String,
    val lastPlayedByPlayerId: String? = null,
    val currentPile: List<PlayingCard> = emptyList(),
    val currentPileRank: Int = 0,
    val currentPileCount: Int = 0,
    val consecutivePasses: Int = 0,
    val finishOrder: List<String> = emptyList(),
    val roundNumber: Int = 1,
    val lastExchanges: List<ArschlochExchange> = emptyList(),
    val phase: ArschlochPhase = ArschlochPhase.PLAYING,
    val pendingSwaps: List<PendingCardSwap> = emptyList(),
    val submittedSwaps: Map<String, List<PlayingCard>> = emptyMap(),
)

/**
 * Digital Arschloch (President) engine.
 * Standard 52-card deck (2 lowest .. Ace highest). Players match set size with strictly higher rank.
 * Supports multi-card sets, role assignment, and round-start card exchange.
 */
class ArschlochDigitalEngine(
    private val random: Random = Random.Default,
) {
    fun initializeGame(playerIds: List<String>): ArschlochState {
        require(playerIds.size in 3..8) { "Arschloch supports 3 to 8 players." }
        val base = ArschlochState(
            playerOrder = playerIds,
            playerStates = playerIds.associateWith { ArschlochPlayerState() },
            currentPlayerId = playerIds.first(),
        )
        return dealRound(base, applyExchange = false)
    }

    fun dealRound(
        state: ArschlochState,
        applyExchange: Boolean = true,
        interactiveSwap: Boolean = false,
    ): ArschlochState {
        val deck = DeckBuilder.shuffled(DeckBuilder.standard52(), random)
        val count = state.playerOrder.size
        val dealt = state.playerOrder.associateWith { mutableListOf<PlayingCard>() }
        deck.forEachIndexed { idx, card ->
            dealt[state.playerOrder[idx % count]]?.add(card)
        }
        val newStates = state.playerStates.mapValues { (pid, ps) ->
            ps.copy(
                hand = dealt[pid].orEmpty().sortedBy { it.rank.numericValue },
                finishPosition = 0,
            )
        }
        val base = state.copy(
            playerStates = newStates,
            currentPlayerId = state.playerOrder.first(),
            lastPlayedByPlayerId = null,
            currentPile = emptyList(),
            currentPileRank = 0,
            currentPileCount = 0,
            consecutivePasses = 0,
            finishOrder = emptyList(),
            lastExchanges = emptyList(),
            phase = ArschlochPhase.PLAYING,
            pendingSwaps = emptyList(),
            submittedSwaps = emptyMap(),
        )
        if (interactiveSwap && state.roundNumber > 1) {
            val swaps = buildPendingSwaps(base)
            if (swaps.isNotEmpty()) {
                return base.copy(
                    phase = ArschlochPhase.CARD_SWAP,
                    pendingSwaps = swaps,
                    submittedSwaps = emptyMap(),
                )
            }
        }
        return if (applyExchange && state.roundNumber > 1) {
            performCardExchange(base)
        } else {
            base
        }
    }

    /** Build role-pair swap requirements (President<->Arschloch 2, Vices 1 for >=4 players). */
    fun buildPendingSwaps(state: ArschlochState): List<PendingCardSwap> {
        val president = state.playerOrder.firstOrNull { state.playerStates[it]?.role == ArschlochRole.PRESIDENT }
        val bottom = state.playerOrder.firstOrNull { state.playerStates[it]?.role == ArschlochRole.ARSCHLOCH }
        if (president == null || bottom == null) return emptyList()

        val swaps = mutableListOf(
            PendingCardSwap(fromPlayerId = bottom, toPlayerId = president, count = 2, mustGiveBest = true),
            PendingCardSwap(fromPlayerId = president, toPlayerId = bottom, count = 2, mustGiveBest = false),
        )
        if (state.playerOrder.size >= 4) {
            val vicePres = state.playerOrder.firstOrNull { state.playerStates[it]?.role == ArschlochRole.VICE_PRESIDENT }
            val viceBottom = state.playerOrder.firstOrNull { state.playerStates[it]?.role == ArschlochRole.VICE_ARSCHLOCH }
            if (vicePres != null && viceBottom != null) {
                swaps.add(PendingCardSwap(fromPlayerId = viceBottom, toPlayerId = vicePres, count = 1, mustGiveBest = true))
                swaps.add(PendingCardSwap(fromPlayerId = vicePres, toPlayerId = viceBottom, count = 1, mustGiveBest = false))
            }
        }
        return swaps
    }

    /** Submit cards for a pending inter-round CARD_SWAP transfer; finalizes into PLAYING once complete. */
    fun submitCardSwap(
        state: ArschlochState,
        fromPlayerId: String,
        cards: List<PlayingCard>,
    ): ArschlochState {
        require(state.phase == ArschlochPhase.CARD_SWAP) { "Not in CARD_SWAP phase." }
        val swap = state.pendingSwaps.firstOrNull { it.fromPlayerId == fromPlayerId }
            ?: throw IllegalArgumentException("No pending swap for $fromPlayerId.")
        val hand = state.playerStates[fromPlayerId]!!.hand.sortedBy { it.rank.numericValue }
        val requiredCount = minOf(swap.count, hand.size)
        require(cards.size == requiredCount) { "Must submit exactly $requiredCount cards." }
        val cardIds = cards.map { it.id }.toSet()
        require(cardIds.size == cards.size && cardIds.all { id -> hand.any { it.id == id } }) {
            "Submitted cards must be distinct cards in $fromPlayerId's hand."
        }
        if (swap.mustGiveBest) {
            val minRequiredRank = hand.takeLast(requiredCount).minOf { it.rank.numericValue }
            val chosenMinRank = cards.minOf { it.rank.numericValue }
            require(chosenMinRank >= minRequiredRank) {
                "Arschloch/Vice-Arschloch must give their highest-ranked cards."
            }
        }

        val updatedSubmitted = state.submittedSwaps + (fromPlayerId to cards)
        val allDone = state.pendingSwaps.all { it.fromPlayerId in updatedSubmitted }
        if (!allDone) {
            return state.copy(submittedSwaps = updatedSubmitted)
        }

        val mutableStates = state.playerStates.toMutableMap()
        val exchanges = mutableListOf<ArschlochExchange>()
        for (req in state.pendingSwaps) {
            val sent = updatedSubmitted.getValue(req.fromPlayerId)
            val sentIds = sent.map { it.id }.toSet()
            val fromHand = mutableStates[req.fromPlayerId]!!.hand.filterNot { it.id in sentIds }
            mutableStates[req.fromPlayerId] = mutableStates[req.fromPlayerId]!!.copy(hand = fromHand)
            exchanges.add(ArschlochExchange(fromPlayerId = req.fromPlayerId, toPlayerId = req.toPlayerId, cards = sent))
        }
        for (ex in exchanges) {
            val toHand = (mutableStates[ex.toPlayerId]!!.hand + ex.cards).sortedBy { it.rank.numericValue }
            mutableStates[ex.toPlayerId] = mutableStates[ex.toPlayerId]!!.copy(hand = toHand)
        }
        val bottom = state.playerOrder.firstOrNull { mutableStates[it]?.role == ArschlochRole.ARSCHLOCH }
            ?: state.playerOrder.first()
        return state.copy(
            playerStates = mutableStates,
            currentPlayerId = bottom,
            lastExchanges = exchanges,
            pendingSwaps = emptyList(),
            submittedSwaps = emptyMap(),
            phase = ArschlochPhase.PLAYING,
        )
    }

    /** Automatically complete remaining swaps (highest for bottom roles, lowest for top roles). */
    fun autoCompletePendingSwaps(state: ArschlochState): ArschlochState {
        var current = state
        for (swap in state.pendingSwaps) {
            if (current.phase != ArschlochPhase.CARD_SWAP) break
            if (swap.fromPlayerId in current.submittedSwaps) continue
            val hand = current.playerStates[swap.fromPlayerId]!!.hand.sortedBy { it.rank.numericValue }
            val pick = if (swap.mustGiveBest) hand.takeLast(swap.count) else hand.take(swap.count)
            current = submitCardSwap(current, swap.fromPlayerId, pick)
        }
        return current
    }

    /** Exchanges best/worst cards between President/Arschloch (2) and Vices (1, for >= 4 players). */
    fun performCardExchange(state: ArschlochState): ArschlochState {
        val president = state.playerOrder.firstOrNull { state.playerStates[it]?.role == ArschlochRole.PRESIDENT }
        val bottom = state.playerOrder.firstOrNull { state.playerStates[it]?.role == ArschlochRole.ARSCHLOCH }
        if (president == null || bottom == null) return state

        val mutableStates = state.playerStates.toMutableMap()
        val exchanges = mutableListOf<ArschlochExchange>()

        fun swap(highId: String, lowId: String, swapCount: Int) {
            val highHand = mutableStates[highId]!!.hand.sortedBy { it.rank.numericValue }.toMutableList()
            val lowHand = mutableStates[lowId]!!.hand.sortedBy { it.rank.numericValue }.toMutableList()
            val actual = minOf(swapCount, highHand.size, lowHand.size)
            if (actual <= 0) return

            val givenToHigh = lowHand.takeLast(actual)
            val givenToLow = highHand.take(actual)
            lowHand.removeAll(givenToHigh.toSet())
            highHand.removeAll(givenToLow.toSet())
            highHand.addAll(givenToHigh)
            lowHand.addAll(givenToLow)

            mutableStates[highId] = mutableStates[highId]!!.copy(hand = highHand.sortedBy { it.rank.numericValue })
            mutableStates[lowId] = mutableStates[lowId]!!.copy(hand = lowHand.sortedBy { it.rank.numericValue })
            exchanges.add(ArschlochExchange(fromPlayerId = lowId, toPlayerId = highId, cards = givenToHigh))
            exchanges.add(ArschlochExchange(fromPlayerId = highId, toPlayerId = lowId, cards = givenToLow))
        }

        swap(president, bottom, swapCount = 2)
        if (state.playerOrder.size >= 4) {
            val vicePres = state.playerOrder.firstOrNull { state.playerStates[it]?.role == ArschlochRole.VICE_PRESIDENT }
            val viceBottom = state.playerOrder.firstOrNull { state.playerStates[it]?.role == ArschlochRole.VICE_ARSCHLOCH }
            if (vicePres != null && viceBottom != null) {
                swap(vicePres, viceBottom, swapCount = 1)
            }
        }
        return state.copy(
            playerStates = mutableStates,
            currentPlayerId = bottom,
            lastExchanges = exchanges,
        )
    }

    /** Returns all legal multi-card sets for [playerId] (empty list means player must pass). */
    fun legalPlays(state: ArschlochState, playerId: String): List<List<PlayingCard>> {
        val hand = state.playerStates[playerId]?.hand.orEmpty()
        if (hand.isEmpty()) return emptyList()
        val grouped = hand.groupBy { it.rank.numericValue }.toSortedMap()

        val result = mutableListOf<List<PlayingCard>>()
        if (state.currentPileRank == 0) {
            for (cards in grouped.values) {
                for (size in 1..cards.size) {
                    result.add(cards.subList(0, size).toList())
                }
            }
        } else {
            val required = state.currentPileCount
            for ((rank, cards) in grouped) {
                if (rank > state.currentPileRank && cards.size >= required) {
                    result.add(cards.subList(0, required).toList())
                }
            }
        }
        return result
    }

    fun playCards(state: ArschlochState, playerId: String, cards: List<PlayingCard>): ArschlochState {
        require(state.phase == ArschlochPhase.PLAYING) { "Round not active." }
        require(playerId == state.currentPlayerId) { "Not $playerId's turn." }
        require(cards.isNotEmpty()) { "Cannot play empty card list." }
        val rank = cards.first().rank.numericValue
        require(cards.all { it.rank.numericValue == rank }) { "All played cards must share the same rank." }
        val hand = state.playerStates[playerId]!!.hand
        val ids = cards.map { it.id }.toSet()
        require(ids.size == cards.size && ids.all { id -> hand.any { it.id == id } }) {
            "Played cards must be distinct cards from $playerId's hand."
        }
        if (state.currentPileRank > 0) {
            require(cards.size == state.currentPileCount && rank > state.currentPileRank) {
                "Play must match count ${state.currentPileCount} and beat rank ${state.currentPileRank}."
            }
        }

        val updatedStates = state.playerStates.toMutableMap()
        val newHand = hand.filterNot { it.id in ids }
        val newFinishOrder = state.finishOrder.toMutableList()
        var finishPos = updatedStates[playerId]!!.finishPosition
        if (newHand.isEmpty()) {
            newFinishOrder.add(playerId)
            finishPos = newFinishOrder.size
        }
        updatedStates[playerId] = updatedStates[playerId]!!.copy(hand = newHand, finishPosition = finishPos)

        val remainingPlayers = state.playerOrder.filter { updatedStates[it]!!.hand.isNotEmpty() }
        if (remainingPlayers.size <= 1) {
            if (remainingPlayers.size == 1) {
                val lastId = remainingPlayers.first()
                newFinishOrder.add(lastId)
                updatedStates[lastId] = updatedStates[lastId]!!.copy(
                    finishPosition = newFinishOrder.size,
                )
            }
            return endRound(
                state.copy(
                    playerStates = updatedStates,
                    currentPile = cards,
                    currentPileRank = rank,
                    currentPileCount = cards.size,
                    lastPlayedByPlayerId = playerId,
                    finishOrder = newFinishOrder,
                ),
            )
        }

        val nextPlayer = nextActivePlayer(state.playerOrder, playerId, updatedStates)
        return state.copy(
            playerStates = updatedStates,
            currentPile = cards,
            currentPileRank = rank,
            currentPileCount = cards.size,
            currentPlayerId = nextPlayer,
            lastPlayedByPlayerId = playerId,
            consecutivePasses = 0,
            finishOrder = newFinishOrder,
        )
    }

    fun pass(state: ArschlochState, playerId: String): ArschlochState {
        require(state.phase == ArschlochPhase.PLAYING) { "Round not active." }
        require(playerId == state.currentPlayerId) { "Not $playerId's turn." }
        require(state.currentPileRank > 0) { "Cannot pass when leading a new trick." }

        val activeCount = state.playerOrder.count { state.playerStates[it]!!.hand.isNotEmpty() }
        val lastStillActive = state.lastPlayedByPlayerId?.let {
            state.playerStates[it]?.hand?.isNotEmpty() == true
        } ?: false
        val requiredPasses = if (lastStillActive) activeCount - 1 else activeCount
        val newPasses = state.consecutivePasses + 1

        if (newPasses >= requiredPasses) {
            val nextLeader = if (lastStillActive && state.lastPlayedByPlayerId != null) {
                state.lastPlayedByPlayerId
            } else {
                nextActivePlayer(state.playerOrder, playerId, state.playerStates)
            }
            return state.copy(
                currentPile = emptyList(),
                currentPileRank = 0,
                currentPileCount = 0,
                currentPlayerId = nextLeader,
                lastPlayedByPlayerId = null,
                consecutivePasses = 0,
            )
        }

        val nextPlayer = nextActivePlayer(state.playerOrder, playerId, state.playerStates)
        return state.copy(
            currentPlayerId = nextPlayer,
            consecutivePasses = newPasses,
        )
    }

    private fun nextActivePlayer(
        order: List<String>,
        currentId: String,
        states: Map<String, ArschlochPlayerState>,
    ): String {
        val start = order.indexOf(currentId)
        for (offset in 1..order.size) {
            val pid = order[(start + offset) % order.size]
            if (states[pid]?.hand?.isNotEmpty() == true) return pid
        }
        return currentId
    }

    private fun endRound(state: ArschlochState): ArschlochState {
        val total = state.playerOrder.size
        val updatedStates = state.playerStates.toMutableMap()
        state.finishOrder.forEachIndexed { idx, pid ->
            val role = when {
                idx == 0 -> ArschlochRole.PRESIDENT
                idx == 1 && total >= 4 -> ArschlochRole.VICE_PRESIDENT
                idx == total - 1 -> ArschlochRole.ARSCHLOCH
                idx == total - 2 && total >= 4 -> ArschlochRole.VICE_ARSCHLOCH
                else -> ArschlochRole.NEUTRAL
            }
            val current = updatedStates[pid]!!
            updatedStates[pid] = current.copy(
                role = role,
                totalPoints = current.totalPoints + (total - idx),
                finishPosition = idx + 1,
            )
        }
        return state.copy(
            playerStates = updatedStates,
            phase = ArschlochPhase.ROUND_END,
        )
    }

    fun startNextRound(state: ArschlochState): ArschlochState {
        require(state.phase == ArschlochPhase.ROUND_END) { "Round not finished." }
        return dealRound(state.copy(roundNumber = state.roundNumber + 1), applyExchange = true)
    }

    /** Starts the next round in interactive CARD_SWAP phase so players choose exchanged cards. */
    fun startNextRoundWithSwapPhase(state: ArschlochState): ArschlochState {
        require(state.phase == ArschlochPhase.ROUND_END) { "Round not finished." }
        return dealRound(
            state.copy(roundNumber = state.roundNumber + 1),
            applyExchange = false,
            interactiveSwap = true,
        )
    }

    /** AI bot move selector. Returns null to pass. */
    fun chooseBotMove(
        state: ArschlochState,
        playerId: String,
        difficulty: BotDifficulty = BotDifficulty.MEDIUM,
    ): List<PlayingCard>? {
        val legal = legalPlays(state, playerId)
        if (legal.isEmpty()) return null
        if (difficulty == BotDifficulty.EASY) {
            return if (state.currentPileRank > 0 && random.nextInt(4) == 0) {
                null
            } else {
                legal[random.nextInt(legal.size)]
            }
        }
        // Prefer larger sets when leading to shed cards quickly, and lowest winning rank otherwise.
        return if (state.currentPileRank == 0) {
            legal.sortedWith(
                compareByDescending<List<PlayingCard>> { it.size }
                    .thenBy { it.first().rank.numericValue },
            ).first()
        } else {
            val lowest = legal.minBy { it.first().rank.numericValue }
            // Hard bot preserves Aces when pile is small and hand still has many cards.
            val handSize = state.playerStates[playerId]?.hand?.size ?: 0
            if (difficulty == BotDifficulty.HARD && lowest.first().rank == Rank.ACE && handSize > 4 && random.nextBoolean()) {
                null
            } else {
                lowest
            }
        }
    }
}
