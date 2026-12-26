package de.faserf.nexscore.digital

import kotlin.random.Random

/** Phases of a digital Romme game. */
enum class RommePhase {
    PLAYING,
    FINISHED,
}

/** A playing card for the 108-card Romme deck (2x52 + 4 jokers). */
data class RommeCard(
    val id: String,
    val suit: Int, // 0..3 for suits, 4 for joker
    val rank: Int, // 1=Ace .. 13=King, 0=joker
) {
    val isJoker: Boolean get() = suit == 4

    val points: Int
        get() = when {
            isJoker -> 20
            rank == 1 -> 11
            rank >= 10 -> 10
            else -> rank
        }
}

/** A validated set or run laid on the table in Romme. */
data class RommeMeld(val cards: List<RommeCard>) {
    val isValidSet: Boolean
        get() {
            if (cards.size !in 3..4) return false
            val normals = cards.filterNot { it.isJoker }
            if (normals.isEmpty()) return false
            val targetRank = normals.first().rank
            val suits = normals.map { it.suit }.toSet()
            return normals.all { it.rank == targetRank } && suits.size == normals.size
        }

    val isValidRun: Boolean
        get() {
            if (cards.size < 3) return false
            val normals = cards.filterNot { it.isJoker }
            if (normals.isEmpty()) return false
            val suit = normals.first().suit
            if (normals.any { it.suit != suit }) return false
            val jokerCount = cards.size - normals.size

            // Test Ace-low (1) and Ace-high (14) interpretations.
            return canFormRun(normals.map { it.rank }, jokerCount) ||
                canFormRun(normals.map { if (it.rank == 1) 14 else it.rank }, jokerCount)
        }

    val isValid: Boolean get() = isValidSet || isValidRun

    val totalPoints: Int get() = cards.sumOf { it.points }

    private fun canFormRun(ranks: List<Int>, jokers: Int): Boolean {
        val sorted = ranks.sorted()
        if (sorted.distinct().size != sorted.size) return false
        val span = sorted.last() - sorted.first() + 1
        val neededGaps = span - sorted.size
        return neededGaps <= jokers && sorted.size + jokers <= 13
    }
}

/** Per-player Romme state. */
data class RommePlayerState(
    val hand: List<RommeCard> = emptyList(),
    val melds: List<RommeMeld> = emptyList(),
    val hasDrawn: Boolean = false,
    val hasOpened: Boolean = false,
)

/** Immutable snapshot of a Romme game. */
data class RommeState(
    val playerOrder: List<String>,
    val playerStates: Map<String, RommePlayerState>,
    val drawPile: List<RommeCard> = emptyList(),
    val discardPile: List<RommeCard> = emptyList(),
    val currentPlayerIndex: Int = 0,
    val currentPlayerId: String,
    val winnerId: String? = null,
    val roundNumber: Int = 1,
    val totalScores: Map<String, Int> = emptyMap(),
    val phase: RommePhase = RommePhase.PLAYING,
)

/**
 * Digital Romme engine: 108-card deck, sets/runs >= 3, opening meld >= 40 pts,
 * lay-off, automatic discard reshuffle, and go-out penalty scoring.
 */
class RommeDigitalEngine(
    private val random: Random = Random.Default,
    private val openingMinimum: Int = 40,
) {
    fun generateDeck(): List<RommeCard> = buildList {
        for (copy in 0..1) {
            for (suit in 0..3) {
                for (rank in 1..13) {
                    add(RommeCard(id = "r_d${copy}_s${suit}_r$rank", suit = suit, rank = rank))
                }
            }
            add(RommeCard(id = "r_d${copy}_j1", suit = 4, rank = 0))
            add(RommeCard(id = "r_d${copy}_j2", suit = 4, rank = 0))
        }
    }

    fun initializeGame(playerIds: List<String>): RommeState {
        require(playerIds.size in 2..6) { "Romme supports 2 to 6 players." }
        val base = RommeState(
            playerOrder = playerIds,
            playerStates = playerIds.associateWith { RommePlayerState() },
            currentPlayerId = playerIds.first(),
            totalScores = playerIds.associateWith { 0 },
        )
        return dealRound(base)
    }

    fun dealRound(state: RommeState): RommeState {
        val deck = DeckBuilder.shuffled(generateDeck(), random)
        val cardsPerPlayer = if (state.playerOrder.size <= 3) 13 else 11
        var idx = 0
        val playerStates = linkedMapOf<String, RommePlayerState>()
        for (pid in state.playerOrder) {
            val hand = sortHand(deck.subList(idx, idx + cardsPerPlayer))
            playerStates[pid] = RommePlayerState(hand = hand)
            idx += cardsPerPlayer
        }
        return state.copy(
            playerStates = playerStates,
            discardPile = listOf(deck[idx]),
            drawPile = deck.subList(idx + 1, deck.size),
            currentPlayerIndex = 0,
            currentPlayerId = state.playerOrder.first(),
            winnerId = null,
            phase = RommePhase.PLAYING,
        )
    }

    fun drawFromPile(state: RommeState, playerId: String): RommeState {
        require(state.phase == RommePhase.PLAYING) { "Round not active." }
        require(playerId == state.currentPlayerId) { "Not $playerId's turn." }
        val pState = state.playerStates[playerId]!!
        require(!pState.hasDrawn) { "Player already drew this turn." }

        val replenished = ensureDrawPile(state)
        if (replenished.drawPile.isEmpty()) return replenished
        val drawn = replenished.drawPile.first()
        val updatedPlayer = pState.copy(hand = sortHand(pState.hand + drawn), hasDrawn = true)
        return replenished.copy(
            playerStates = replenished.playerStates + (playerId to updatedPlayer),
            drawPile = replenished.drawPile.drop(1),
        )
    }

    fun drawFromDiscard(state: RommeState, playerId: String): RommeState {
        require(state.phase == RommePhase.PLAYING) { "Round not active." }
        require(playerId == state.currentPlayerId) { "Not $playerId's turn." }
        val pState = state.playerStates[playerId]!!
        require(!pState.hasDrawn) { "Player already drew this turn." }
        require(state.discardPile.isNotEmpty()) { "Discard pile is empty." }

        val top = state.discardPile.last()
        val updatedPlayer = pState.copy(hand = sortHand(pState.hand + top), hasDrawn = true)
        return state.copy(
            playerStates = state.playerStates + (playerId to updatedPlayer),
            discardPile = state.discardPile.dropLast(1),
        )
    }

    /** Lays one or more melds. If not yet opened, total points must meet [openingMinimum] (40). */
    fun meldGroups(
        state: RommeState,
        playerId: String,
        groups: List<List<RommeCard>>,
    ): RommeState {
        require(state.phase == RommePhase.PLAYING) { "Round not active." }
        require(playerId == state.currentPlayerId) { "Not $playerId's turn." }
        val pState = state.playerStates[playerId]!!
        require(pState.hasDrawn) { "Must draw before melding." }
        require(groups.isNotEmpty()) { "No melds provided." }

        val melds = groups.map { RommeMeld(it) }
        require(melds.all { it.isValid }) { "All melds must be valid sets or runs." }
        val usedIds = groups.flatten().map { it.id }
        require(usedIds.size == usedIds.toSet().size) { "Duplicate cards across melds." }
        require(usedIds.all { id -> pState.hand.any { it.id == id } }) { "Meld cards must come from hand." }
        // Keep at least 1 card to discard, or allow emptying hand via final discard.
        if (!pState.hasOpened) {
            val totalPts = melds.sumOf { it.totalPoints }
            require(totalPts >= openingMinimum) {
                "Opening meld requires >= $openingMinimum pts (got $totalPts)."
            }
        }

        val usedSet = usedIds.toSet()
        val updatedPlayer = pState.copy(
            hand = pState.hand.filterNot { it.id in usedSet },
            melds = pState.melds + melds,
            hasOpened = true,
        )
        val updatedStates = state.playerStates + (playerId to updatedPlayer)
        return if (updatedPlayer.hand.isEmpty()) {
            finishRound(state.copy(playerStates = updatedStates), playerId)
        } else {
            state.copy(playerStates = updatedStates)
        }
    }

    /** Extends an existing meld on the table with a card from hand (requires player opened). */
    fun layOff(
        state: RommeState,
        playerId: String,
        card: RommeCard,
        targetOwnerId: String,
        meldIndex: Int,
    ): RommeState {
        require(state.phase == RommePhase.PLAYING) { "Round not active." }
        val pState = state.playerStates[playerId]!!
        require(pState.hasDrawn && pState.hasOpened) { "Player must have drawn and opened first." }
        require(pState.hand.any { it.id == card.id }) { "Card not in hand." }
        val ownerState = state.playerStates[targetOwnerId]!!
        val existing = ownerState.melds[meldIndex]
        val extended = RommeMeld(existing.cards + card)
        require(extended.isValid) { "Card does not validly extend target meld." }

        val updatedOwnerMelds = ownerState.melds.toMutableList().apply { this[meldIndex] = extended }
        val updatedStates = state.playerStates.toMutableMap()
        updatedStates[targetOwnerId] = ownerState.copy(melds = updatedOwnerMelds)
        val updatedActorHand = updatedStates[playerId]!!.hand.filterNot { it.id == card.id }
        updatedStates[playerId] = updatedStates[playerId]!!.copy(hand = updatedActorHand)

        return if (updatedActorHand.isEmpty()) {
            finishRound(state.copy(playerStates = updatedStates), playerId)
        } else {
            state.copy(playerStates = updatedStates)
        }
    }

    fun discardCard(state: RommeState, playerId: String, card: RommeCard): RommeState {
        require(state.phase == RommePhase.PLAYING) { "Round not active." }
        require(playerId == state.currentPlayerId) { "Not $playerId's turn." }
        val pState = state.playerStates[playerId]!!
        require(pState.hasDrawn) { "Must draw before discarding." }
        require(pState.hand.any { it.id == card.id }) { "Card not in hand." }

        val newHand = pState.hand.filterNot { it.id == card.id }
        val updatedStates = state.playerStates + (playerId to pState.copy(hand = newHand, hasDrawn = false))
        val newDiscard = state.discardPile + card

        if (newHand.isEmpty()) {
            return finishRound(
                state.copy(playerStates = updatedStates, discardPile = newDiscard),
                playerId,
            )
        }

        val nextIdx = (state.currentPlayerIndex + 1) % state.playerOrder.size
        return state.copy(
            playerStates = updatedStates,
            discardPile = newDiscard,
            currentPlayerIndex = nextIdx,
            currentPlayerId = state.playerOrder[nextIdx],
        )
    }

    /** Finds all disjoint candidate valid sets/runs in [hand]. */
    fun findCandidateMelds(hand: List<RommeCard>): List<List<RommeCard>> {
        val remaining = hand.toMutableList()
        val found = mutableListOf<List<RommeCard>>()

        // 1. Sets of 3-4 distinct suits.
        val byRank = remaining.filterNot { it.isJoker }.groupBy { it.rank }
        for (rank in byRank.keys.sortedDescending()) {
            val distinctSuit = byRank[rank].orEmpty().distinctBy { it.suit }
            if (distinctSuit.size >= 3) {
                val chosen = distinctSuit.take(4)
                if (chosen.all { it in remaining }) {
                    found.add(chosen)
                    remaining.removeAll(chosen.toSet())
                }
            }
        }

        // 2. Runs of 3+ consecutive same suit (including Ace-high Q-K-A).
        for (suit in 0..3) {
            val suited = remaining.filter { !it.isJoker && it.suit == suit }
                .distinctBy { it.rank }
                .sortedBy { it.rank }
            var run = mutableListOf<RommeCard>()
            for (c in suited) {
                if (run.isEmpty() || c.rank == run.last().rank + 1) {
                    run.add(c)
                } else {
                    if (run.size >= 3) {
                        found.add(run.toList())
                        remaining.removeAll(run.toSet())
                    }
                    run = mutableListOf(c)
                }
            }
            if (run.size >= 3) {
                found.add(run.toList())
                remaining.removeAll(run.toSet())
            }
        }

        // 3. Complete 2-card sets using available jokers to unlock openings.
        val jokers = remaining.filter { it.isJoker }.toMutableList()
        if (jokers.isNotEmpty()) {
            val pairsByRank = remaining.filterNot { it.isJoker }.groupBy { it.rank }
            for (rank in pairsByRank.keys.sortedDescending()) {
                if (jokers.isEmpty()) break
                val distinctSuit = pairsByRank[rank].orEmpty().distinctBy { it.suit }
                if (distinctSuit.size == 2 && distinctSuit.all { it in remaining }) {
                    val joker = jokers.removeAt(0)
                    val meld = distinctSuit + joker
                    found.add(meld)
                    remaining.removeAll(meld.toSet())
                }
            }
        }
        return found
    }

    /** Executes one full AI bot turn (draw -> optional meld/layoff -> discard). */
    fun playBotTurn(
        state: RommeState,
        playerId: String,
        difficulty: BotDifficulty = BotDifficulty.MEDIUM,
    ): RommeState {
        if (state.phase != RommePhase.PLAYING) return state
        var s = state
        val topDiscard = s.discardPile.lastOrNull()
        val takeDiscard = difficulty != BotDifficulty.EASY &&
            topDiscard != null &&
            findCandidateMelds(s.playerStates[playerId]!!.hand + topDiscard).isNotEmpty() &&
            findCandidateMelds(s.playerStates[playerId]!!.hand + topDiscard).size >
            findCandidateMelds(s.playerStates[playerId]!!.hand).size
        s = if (takeDiscard) drawFromDiscard(s, playerId) else drawFromPile(s, playerId)

        val pState = s.playerStates[playerId]!!
        val candidates = findCandidateMelds(pState.hand)
        if (candidates.isNotEmpty()) {
            val pts = candidates.sumOf { RommeMeld(it).totalPoints }
            val usable = if (!pState.hasOpened) {
                if (pts >= openingMinimum) candidates else emptyList()
            } else {
                candidates
            }
            if (usable.isNotEmpty() && usable.flatten().size < s.playerStates[playerId]!!.hand.size) {
                s = meldGroups(s, playerId, usable)
            }
        }

        if (s.phase != RommePhase.PLAYING) return s
        val current = s.playerStates[playerId]!!
        if (current.hasOpened && difficulty != BotDifficulty.EASY) {
            outer@ for (card in current.hand.filterNot { it.isJoker }.toList()) {
                for (owner in s.playerOrder) {
                    val melds = s.playerStates[owner]!!.melds
                    for (mIdx in melds.indices) {
                        if (RommeMeld(melds[mIdx].cards + card).isValid && current.hand.size > 1) {
                            s = layOff(s, playerId, card, owner, mIdx)
                            break@outer
                        }
                    }
                }
            }
        }

        if (s.phase != RommePhase.PLAYING) return s
        val hand = s.playerStates[playerId]!!.hand
        val discard = hand.filterNot { it.isJoker }.maxByOrNull { it.points } ?: hand.first()
        return discardCard(s, playerId, discard)
    }

    private fun finishRound(state: RommeState, winnerId: String): RommeState {
        val updatedScores = state.totalScores.toMutableMap()
        for (pid in state.playerOrder) {
            if (pid == winnerId) continue
            val penalty = state.playerStates[pid]!!.hand.sumOf { it.points }
            updatedScores[pid] = (updatedScores[pid] ?: 0) + penalty
        }
        return state.copy(
            winnerId = winnerId,
            totalScores = updatedScores,
            phase = RommePhase.FINISHED,
        )
    }

    private fun ensureDrawPile(state: RommeState): RommeState {
        if (state.drawPile.isNotEmpty() || state.discardPile.size <= 1) return state
        val top = state.discardPile.last()
        val reshuffled = DeckBuilder.shuffled(state.discardPile.dropLast(1), random)
        return state.copy(drawPile = reshuffled, discardPile = listOf(top))
    }

    private fun sortHand(cards: List<RommeCard>): List<RommeCard> =
        cards.sortedWith(compareBy<RommeCard>({ it.isJoker }, { it.suit }, { it.rank }))
}
