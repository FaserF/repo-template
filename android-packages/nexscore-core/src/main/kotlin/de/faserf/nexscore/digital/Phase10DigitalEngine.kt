package de.faserf.nexscore.digital

import kotlin.random.Random

/** Requirement atoms for the 10 phases of Phase 10. */
enum class Phase10Requirement { SET_2, SET_3, SET_4, SET_5, RUN_4, RUN_7, RUN_8, RUN_9, COLOR_7 }

/** Official Phase 10 definitions (phases 1..10). */
data class Phase10Definition(
    val number: Int,
    val description: String,
    val requirements: List<Phase10Requirement>,
) {
    companion object {
        val ALL: List<Phase10Definition> = listOf(
            Phase10Definition(1, "2 sets of 3", listOf(Phase10Requirement.SET_3, Phase10Requirement.SET_3)),
            Phase10Definition(2, "1 set of 3 + 1 run of 4", listOf(Phase10Requirement.SET_3, Phase10Requirement.RUN_4)),
            Phase10Definition(3, "1 set of 4 + 1 run of 4", listOf(Phase10Requirement.SET_4, Phase10Requirement.RUN_4)),
            Phase10Definition(4, "1 run of 7", listOf(Phase10Requirement.RUN_7)),
            Phase10Definition(5, "1 run of 8", listOf(Phase10Requirement.RUN_8)),
            Phase10Definition(6, "1 run of 9", listOf(Phase10Requirement.RUN_9)),
            Phase10Definition(7, "2 sets of 4", listOf(Phase10Requirement.SET_4, Phase10Requirement.SET_4)),
            Phase10Definition(8, "7 cards of one color", listOf(Phase10Requirement.COLOR_7)),
            Phase10Definition(9, "1 set of 5 + 1 set of 2", listOf(Phase10Requirement.SET_5, Phase10Requirement.SET_2)),
            Phase10Definition(10, "1 set of 5 + 1 set of 3", listOf(Phase10Requirement.SET_5, Phase10Requirement.SET_3)),
        )

        fun forPhase(number: Int): Phase10Definition = ALL[(number - 1).coerceIn(0, 9)]
    }
}

/** Card in the 108-card Phase 10 deck (colors 0..3 x values 1..12 x 2 + 8 Wild + 4 Skip). */
data class Phase10Card(
    val id: String,
    val value: Int, // 1..12 normal, 0=Wild, 13=Skip
    val colorIndex: Int, // 0..3
    val isWild: Boolean = false,
    val isSkip: Boolean = false,
) {
    val points: Int get() = when {
        isSkip -> 15
        isWild -> 25
        value >= 10 -> 10
        else -> 5
    }
}

/** A laid-down group matching one requirement atom (allows subsequent hits). */
data class Phase10LaidGroup(
    val requirement: Phase10Requirement,
    val cards: List<Phase10Card>,
)

/** Game phases for Phase 10. */
enum class Phase10GamePhase { PLAYING, ROUND_END, FINISHED }

/** Per-player state in Phase 10. */
data class Phase10PlayerState(
    val hand: List<Phase10Card> = emptyList(),
    val currentPhase: Int = 1,
    val hasLaidPhase: Boolean = false,
    val laidGroups: List<Phase10LaidGroup> = emptyList(),
    val hasDrawn: Boolean = false,
    val skipTurns: Int = 0,
    val totalPoints: Int = 0,
)

/** Immutable snapshot of a Phase 10 game. */
data class Phase10State(
    val playerOrder: List<String>,
    val playerStates: Map<String, Phase10PlayerState>,
    val drawPile: List<Phase10Card> = emptyList(),
    val discardPile: List<Phase10Card> = emptyList(),
    val currentPlayerIndex: Int = 0,
    val currentPlayerId: String,
    val winnerId: String? = null,
    val roundNumber: Int = 1,
    val phase: Phase10GamePhase = Phase10GamePhase.PLAYING,
)

/**
 * Digital Phase 10 engine: 108-card deck, full validator for phases 1..10,
 * draw / lay-down / hit / skip / discard, automatic discard reshuffle, and AI bot.
 */
class Phase10DigitalEngine(
    private val random: Random = Random.Default,
) {
    fun generateDeck(): List<Phase10Card> = buildList {
        var idx = 0
        repeat(2) {
            for (color in 0..3) {
                for (value in 1..12) {
                    add(Phase10Card(id = "p10_${idx++}", value = value, colorIndex = color))
                }
            }
        }
        repeat(8) { add(Phase10Card(id = "p10_w_${idx++}", value = 0, colorIndex = 0, isWild = true)) }
        repeat(4) { add(Phase10Card(id = "p10_s_${idx++}", value = 13, colorIndex = 0, isSkip = true)) }
    }

    fun initializeGame(playerIds: List<String>): Phase10State {
        require(playerIds.size in 2..6) { "Phase 10 supports 2 to 6 players." }
        val base = Phase10State(
            playerOrder = playerIds,
            playerStates = playerIds.associateWith { Phase10PlayerState() },
            currentPlayerId = playerIds.first(),
        )
        return dealRound(base)
    }

    fun dealRound(state: Phase10State): Phase10State {
        val deck = DeckBuilder.shuffled(generateDeck(), random)
        var idx = 0
        val newStates = linkedMapOf<String, Phase10PlayerState>()
        for (pid in state.playerOrder) {
            val prev = state.playerStates[pid] ?: Phase10PlayerState()
            val hand = sortHand(deck.subList(idx, idx + 10))
            newStates[pid] = prev.copy(
                hand = hand,
                hasLaidPhase = false,
                laidGroups = emptyList(),
                hasDrawn = false,
                skipTurns = 0,
            )
            idx += 10
        }
        return state.copy(
            playerStates = newStates,
            discardPile = listOf(deck[idx]),
            drawPile = deck.subList(idx + 1, deck.size),
            currentPlayerIndex = 0,
            currentPlayerId = state.playerOrder.first(),
            phase = Phase10GamePhase.PLAYING,
        )
    }

    /** Validates whether [cards] satisfy a single [requirement]. */
    fun satisfiesRequirement(cards: List<Phase10Card>, requirement: Phase10Requirement): Boolean {
        if (cards.any { it.isSkip }) return false
        val normals = cards.filterNot { it.isWild }
        val wilds = cards.size - normals.size
        return when (requirement) {
            Phase10Requirement.SET_2 -> isValidSet(cards, normals, 2)
            Phase10Requirement.SET_3 -> isValidSet(cards, normals, 3)
            Phase10Requirement.SET_4 -> isValidSet(cards, normals, 4)
            Phase10Requirement.SET_5 -> isValidSet(cards, normals, 5)
            Phase10Requirement.RUN_4 -> isValidRun(normals, wilds, 4)
            Phase10Requirement.RUN_7 -> isValidRun(normals, wilds, 7)
            Phase10Requirement.RUN_8 -> isValidRun(normals, wilds, 8)
            Phase10Requirement.RUN_9 -> isValidRun(normals, wilds, 9)
            Phase10Requirement.COLOR_7 -> cards.size >= 7 && (normals.isEmpty() || normals.all { it.colorIndex == normals.first().colorIndex })
        }
    }

    /** Validates full phase qualification for [phaseNumber] (1..10). */
    fun validatePhase(phaseNumber: Int, groups: List<List<Phase10Card>>): Boolean {
        val reqs = Phase10Definition.forPhase(phaseNumber).requirements
        if (groups.size != reqs.size) return false
        val allIds = groups.flatten().map { it.id }
        if (allIds.size != allIds.toSet().size) return false
        return reqs.indices.all { i -> satisfiesRequirement(groups[i], reqs[i]) }
    }

    fun drawFromPile(state: Phase10State, playerId: String): Phase10State {
        require(state.phase == Phase10GamePhase.PLAYING) { "Round not active." }
        require(playerId == state.currentPlayerId) { "Not $playerId's turn." }
        val pState = state.playerStates[playerId]!!
        require(!pState.hasDrawn) { "Already drew this turn." }
        val replenished = ensureDrawPile(state)
        if (replenished.drawPile.isEmpty()) return replenished
        val card = replenished.drawPile.first()
        return replenished.copy(
            playerStates = replenished.playerStates + (playerId to pState.copy(hand = sortHand(pState.hand + card), hasDrawn = true)),
            drawPile = replenished.drawPile.drop(1),
        )
    }

    fun drawFromDiscard(state: Phase10State, playerId: String): Phase10State {
        require(state.phase == Phase10GamePhase.PLAYING) { "Round not active." }
        require(playerId == state.currentPlayerId) { "Not $playerId's turn." }
        val pState = state.playerStates[playerId]!!
        require(!pState.hasDrawn) { "Already drew this turn." }
        val top = state.discardPile.lastOrNull() ?: return state
        require(!top.isSkip) { "Cannot draw a Skip card from the discard pile." }
        return state.copy(
            playerStates = state.playerStates + (playerId to pState.copy(hand = sortHand(pState.hand + top), hasDrawn = true)),
            discardPile = state.discardPile.dropLast(1),
        )
    }

    fun layDownPhase(
        state: Phase10State,
        playerId: String,
        groups: List<List<Phase10Card>>,
    ): Phase10State {
        require(state.phase == Phase10GamePhase.PLAYING) { "Round not active." }
        require(playerId == state.currentPlayerId) { "Not $playerId's turn." }
        val pState = state.playerStates[playerId]!!
        require(pState.hasDrawn && !pState.hasLaidPhase) { "Must draw and not yet have laid phase." }
        require(validatePhase(pState.currentPhase, groups)) {
            "Cards do not satisfy Phase ${pState.currentPhase}."
        }
        val usedIds = groups.flatten().map { it.id }.toSet()
        require(usedIds.all { id -> pState.hand.any { it.id == id } }) { "Cards must be in hand." }
        val reqs = Phase10Definition.forPhase(pState.currentPhase).requirements
        val laid = reqs.indices.map { i -> Phase10LaidGroup(reqs[i], groups[i]) }
        val updatedPlayer = pState.copy(
            hand = pState.hand.filterNot { it.id in usedIds },
            hasLaidPhase = true,
            laidGroups = laid,
        )
        return state.copy(playerStates = state.playerStates + (playerId to updatedPlayer))
    }

    /** Hits (adds a card) to an existing laid phase group on the table. */
    fun hitOnPhase(
        state: Phase10State,
        playerId: String,
        card: Phase10Card,
        targetPlayerId: String,
        groupIndex: Int,
    ): Phase10State {
        require(state.phase == Phase10GamePhase.PLAYING) { "Round not active." }
        val actor = state.playerStates[playerId]!!
        require(actor.hasDrawn && actor.hasLaidPhase) { "Must have drawn and laid own phase before hitting." }
        require(actor.hand.any { it.id == card.id }) { "Card not in hand." }
        require(!card.isSkip) { "Skip cards cannot hit a phase." }
        val target = state.playerStates[targetPlayerId]!!
        val group = target.laidGroups[groupIndex]
        val extended = group.cards + card
        require(satisfiesRequirement(extended, group.requirement)) { "Card cannot hit that group." }

        val newGroups = target.laidGroups.toMutableList().apply {
            this[groupIndex] = group.copy(cards = extended)
        }
        val updatedStates = state.playerStates.toMutableMap()
        updatedStates[targetPlayerId] = target.copy(laidGroups = newGroups)
        updatedStates[playerId] = updatedStates[playerId]!!.copy(
            hand = updatedStates[playerId]!!.hand.filterNot { it.id == card.id },
        )
        return state.copy(playerStates = updatedStates)
    }

    fun discardCard(
        state: Phase10State,
        playerId: String,
        card: Phase10Card,
        skipTargetId: String? = null,
    ): Phase10State {
        require(state.phase == Phase10GamePhase.PLAYING) { "Round not active." }
        require(playerId == state.currentPlayerId) { "Not $playerId's turn." }
        val pState = state.playerStates[playerId]!!
        require(pState.hasDrawn) { "Must draw before discarding." }
        require(pState.hand.any { it.id == card.id }) { "Card not in hand." }

        val remaining = pState.hand.filterNot { it.id == card.id }
        val updatedStates = state.playerStates.toMutableMap()
        updatedStates[playerId] = pState.copy(hand = remaining, hasDrawn = false)
        val newDiscard = state.discardPile + card
        if (card.isSkip && remaining.isNotEmpty()) {
            val target = skipTargetId ?: state.playerOrder[(state.currentPlayerIndex + 1) % state.playerOrder.size]
            if (target != playerId && target in updatedStates) {
                val ts = updatedStates[target]!!
                updatedStates[target] = ts.copy(skipTurns = ts.skipTurns + 1)
            }
        }
        return if (remaining.isEmpty()) {
            endRound(state.copy(playerStates = updatedStates, discardPile = newDiscard))
        } else {
            advanceTurn(state.copy(playerStates = updatedStates, discardPile = newDiscard))
        }
    }

    fun startNextRound(state: Phase10State): Phase10State {
        require(state.phase == Phase10GamePhase.ROUND_END) { "Round not finished." }
        return dealRound(state.copy(roundNumber = state.roundNumber + 1))
    }

    /** Attempts to find valid disjoint card groups in [hand] for [phaseNumber]. */
    fun findPhaseGroups(hand: List<Phase10Card>, phaseNumber: Int): List<List<Phase10Card>>? {
        val reqs = Phase10Definition.forPhase(phaseNumber).requirements
        val pool = hand.filterNot { it.isSkip }.toMutableList()
        val chosen = mutableListOf<List<Phase10Card>>()

        for (req in reqs) {
            val match = pickRequirement(pool, req) ?: return null
            chosen.add(match)
            val ids = match.map { it.id }.toSet()
            pool.removeAll { it.id in ids }
        }
        return chosen
    }

    /** Executes one AI bot turn (draw -> lay down -> hit -> discard). */
    fun playBotTurn(
        state: Phase10State,
        playerId: String,
        difficulty: BotDifficulty = BotDifficulty.MEDIUM,
    ): Phase10State {
        if (state.phase != Phase10GamePhase.PLAYING) return state
        var s = state
        val topDiscard = s.discardPile.lastOrNull()
        val takeDiscard = difficulty != BotDifficulty.EASY &&
            topDiscard != null &&
            !topDiscard.isSkip &&
            (topDiscard.isWild ||
                (s.playerStates[playerId]!!.hasLaidPhase &&
                    canHitAny(s, topDiscard)) ||
                findPhaseGroups(s.playerStates[playerId]!!.hand + topDiscard, s.playerStates[playerId]!!.currentPhase) != null)
        s = if (takeDiscard) drawFromDiscard(s, playerId) else drawFromPile(s, playerId)

        var ps = s.playerStates[playerId]!!
        if (!ps.hasLaidPhase) {
            val match = findPhaseGroups(ps.hand, ps.currentPhase)
            if (match != null && match.flatten().size < ps.hand.size) {
                s = layDownPhase(s, playerId, match)
            }
        }

        ps = s.playerStates[playerId]!!
        if (ps.hasLaidPhase && difficulty != BotDifficulty.EASY) {
            outer@ for (card in ps.hand.filterNot { it.isSkip }) {
                if (s.playerStates[playerId]!!.hand.size <= 1) break
                for (owner in s.playerOrder) {
                    val groups = s.playerStates[owner]!!.laidGroups
                    for (gIdx in groups.indices) {
                        if (satisfiesRequirement(groups[gIdx].cards + card, groups[gIdx].requirement)) {
                            s = hitOnPhase(s, playerId, card, owner, gIdx)
                            break@outer
                        }
                    }
                }
            }
        }

        val hand = s.playerStates[playerId]!!.hand
        val skipCard = hand.firstOrNull { it.isSkip }
        val discard = skipCard ?: hand.filterNot { it.isWild }.maxByOrNull { it.points } ?: hand.first()
        val target = if (discard.isSkip) {
            s.playerOrder.filter { it != playerId }.maxByOrNull { s.playerStates[it]!!.currentPhase }
        } else {
            null
        }
        return discardCard(s, playerId, discard, skipTargetId = target)
    }

    private fun endRound(state: Phase10State): Phase10State {
        val updated = state.playerStates.toMutableMap()
        var winnerId: String? = null
        var finished = false
        for (pid in state.playerOrder) {
            val ps = updated[pid]!!
            val penalty = ps.hand.sumOf { it.points }
            if (ps.hasLaidPhase && ps.currentPhase == 10) {
                finished = true
                updated[pid] = ps.copy(totalPoints = ps.totalPoints + penalty, hasDrawn = false)
            } else {
                val nextPhase = if (ps.hasLaidPhase) (ps.currentPhase + 1).coerceAtMost(10) else ps.currentPhase
                updated[pid] = ps.copy(
                    currentPhase = nextPhase,
                    totalPoints = ps.totalPoints + penalty,
                    hasDrawn = false,
                )
            }
        }
        if (finished) {
            winnerId = state.playerOrder
                .filter { updated[it]!!.hasLaidPhase && updated[it]!!.currentPhase == 10 }
                .minByOrNull { updated[it]!!.totalPoints }
        }
        return state.copy(
            playerStates = updated,
            winnerId = winnerId,
            phase = if (finished) Phase10GamePhase.FINISHED else Phase10GamePhase.ROUND_END,
        )
    }

    private fun advanceTurn(state: Phase10State): Phase10State {
        val updatedStates = state.playerStates.toMutableMap()
        var idx = state.currentPlayerIndex
        repeat(state.playerOrder.size) {
            idx = (idx + 1) % state.playerOrder.size
            val pid = state.playerOrder[idx]
            val ps = updatedStates[pid]!!
            if (ps.skipTurns > 0) {
                updatedStates[pid] = ps.copy(skipTurns = ps.skipTurns - 1)
            } else {
                return state.copy(
                    playerStates = updatedStates,
                    currentPlayerIndex = idx,
                    currentPlayerId = pid,
                )
            }
        }
        val fallbackIdx = (state.currentPlayerIndex + 1) % state.playerOrder.size
        return state.copy(
            playerStates = updatedStates,
            currentPlayerIndex = fallbackIdx,
            currentPlayerId = state.playerOrder[fallbackIdx],
        )
    }

    private fun isValidSet(cards: List<Phase10Card>, normals: List<Phase10Card>, minSize: Int): Boolean =
        cards.size >= minSize && (normals.isEmpty() || normals.all { it.value == normals.first().value })

    private fun isValidRun(normals: List<Phase10Card>, wilds: Int, minLength: Int): Boolean {
        val total = normals.size + wilds
        if (total < minLength || total > 12) return false
        if (normals.isEmpty()) return true
        val values = normals.map { it.value }.sorted()
        if (values.distinct().size != values.size) return false
        val gaps = (values.last() - values.first() + 1) - values.size
        return gaps <= wilds
    }

    private fun pickRequirement(pool: List<Phase10Card>, req: Phase10Requirement): List<Phase10Card>? {
        val wilds = pool.filter { it.isWild }
        val normals = pool.filterNot { it.isWild }
        return when (req) {
            Phase10Requirement.SET_2 -> pickSet(normals, wilds, 2)
            Phase10Requirement.SET_3 -> pickSet(normals, wilds, 3)
            Phase10Requirement.SET_4 -> pickSet(normals, wilds, 4)
            Phase10Requirement.SET_5 -> pickSet(normals, wilds, 5)
            Phase10Requirement.RUN_4 -> pickRun(normals, wilds, 4)
            Phase10Requirement.RUN_7 -> pickRun(normals, wilds, 7)
            Phase10Requirement.RUN_8 -> pickRun(normals, wilds, 8)
            Phase10Requirement.RUN_9 -> pickRun(normals, wilds, 9)
            Phase10Requirement.COLOR_7 -> pickColor(normals, wilds, 7)
        }
    }

    private fun pickSet(normals: List<Phase10Card>, wilds: List<Phase10Card>, size: Int): List<Phase10Card>? {
        val byValue = normals.groupBy { it.value }.entries.sortedByDescending { it.value.size }
        for ((_, group) in byValue) {
            val needWilds = (size - group.size).coerceAtLeast(0)
            if (needWilds <= wilds.size) {
                return group.take(size) + wilds.take(needWilds)
            }
        }
        return if (wilds.size >= size) wilds.take(size) else null
    }

    private fun pickRun(normals: List<Phase10Card>, wilds: List<Phase10Card>, length: Int): List<Phase10Card>? {
        val uniqueByVal = normals.associateBy { it.value }
        for (start in 1..(13 - length)) {
            val chosen = mutableListOf<Phase10Card>()
            var usedWilds = 0
            for (v in start until start + length) {
                val card = uniqueByVal[v]
                if (card != null) {
                    chosen.add(card)
                } else if (usedWilds < wilds.size) {
                    chosen.add(wilds[usedWilds++])
                } else {
                    break
                }
            }
            if (chosen.size == length) return chosen
        }
        return null
    }

    private fun pickColor(normals: List<Phase10Card>, wilds: List<Phase10Card>, size: Int): List<Phase10Card>? {
        val best = normals.groupBy { it.colorIndex }.values.maxByOrNull { it.size }.orEmpty()
        val needWilds = (size - best.size).coerceAtLeast(0)
        return if (needWilds <= wilds.size) best.take(size) + wilds.take(needWilds) else null
    }

    private fun canHitAny(state: Phase10State, card: Phase10Card): Boolean =
        state.playerOrder.any { pid ->
            state.playerStates[pid]!!.laidGroups.any { g ->
                satisfiesRequirement(g.cards + card, g.requirement)
            }
        }

    private fun ensureDrawPile(state: Phase10State): Phase10State {
        if (state.drawPile.isNotEmpty() || state.discardPile.size <= 1) return state
        val top = state.discardPile.last()
        return state.copy(
            drawPile = DeckBuilder.shuffled(state.discardPile.dropLast(1), random),
            discardPile = listOf(top),
        )
    }

    private fun sortHand(cards: List<Phase10Card>): List<Phase10Card> =
        cards.sortedWith(compareBy<Phase10Card>({ it.isSkip }, { it.isWild }, { it.value }, { it.colorIndex }))
}
