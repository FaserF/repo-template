// SPDX-License-Identifier: MIT
package de.faserf.nexscore.decks

import kotlin.random.Random

class SipDeckEngine(
    private val allCards: List<SipDeckCard> = PartyDeckRepository.loadSipDeck(),
    private val hydrationConfig: HydrationConfig = PartyDeckRepository.loadHydrationConfig(),
    seed: Long = Random.nextLong(),
    private val hydrationProbabilityOverride: Double? = null,
) {
    private val random = Random(seed)
    private val history = ArrayDeque<SipDeckState>()
    var state: SipDeckState = SipDeckState()
        private set

    fun updateFilter(filter: SipDeckFilter) {
        pushHistory()
        state = state.copy(filter = filter, canUndo = history.isNotEmpty())
    }

    fun availableCards(playerCount: Int = 2): List<SipDeckCard> {
        val f = state.filter
        if (!f.adultModeEnabled) return emptyList()
        val strict = allCards.filter { c ->
            c.category in f.categories &&
                (!c.adultOnly || f.adultModeEnabled) &&
                (!f.twoPlayerSafeOnly || c.twoPlayerSafe) &&
                (playerCount > 2 || !f.twoPlayerSafeOnly || c.minPlayers <= 2) &&
                (playerCount <= 2 || c.minPlayers <= playerCount) &&
                (playerCount != 1 || !c.en.contains("{1}")) &&
                c.tags.none { it in f.disabledTags }
        }
        if (strict.isNotEmpty()) return strict
        return allCards.filter { c ->
            c.category in f.categories &&
                (!f.twoPlayerSafeOnly || c.twoPlayerSafe)
        }
    }

    fun drawNext(players: List<DeckPlayer> = emptyList()): SipDeckCard? {
        val available = availableCards(players.size.coerceAtLeast(if (state.filter.twoPlayerSafeOnly) 2 else 4))
        if (available.isEmpty()) return null
        pushHistory()

        val f = state.filter
        if (f.enableHydrationCards && state.playedCards.isNotEmpty() && !state.playedCards.last().isHydration) {
            val prob = hydrationProbabilityOverride ?: f.intensity.hydrationProbability(f.customIntensityMultiplier)
            if (random.nextDouble() < prob) {
                val hydration = hydrationConfig.toCard(players.map { it.id })
                state = state.copy(playedCards = state.playedCards + hydration, canUndo = history.isNotEmpty())
                return hydration
            }
        }

        val unseen = available.filter { it.id !in state.seenCardIds }
        val pool: List<SipDeckCard>
        val nextSeen: MutableSet<String>
        if (unseen.isNotEmpty()) {
            pool = unseen
            nextSeen = state.seenCardIds.toMutableSet()
        } else {
            val lastId = state.playedCards.lastOrNull { !it.isHydration }?.id
            val noRepeat = available.filter { it.id != lastId }
            pool = noRepeat.ifEmpty { available }
            nextSeen = mutableSetOf()
        }

        val picked = pool[random.nextInt(pool.size)]
        nextSeen.add(picked.id)
        val hydrated = hydrateSipCard(picked, players, f.intensity, f.customIntensityMultiplier)

        val nextViruses = state.activeViruses.toMutableList()
        if (hydrated.isVirus) nextViruses.add(hydrated)
        if (hydrated.id == VIRUS_CURE_ID) nextViruses.clear()

        state = state.copy(
            playedCards = state.playedCards + hydrated,
            seenCardIds = nextSeen,
            activeViruses = nextViruses,
            canUndo = history.isNotEmpty(),
        )
        return hydrated
    }

    fun completeCard(skipped: Boolean) {
        val card = state.currentCard ?: return
        pushHistory()
        if (!skipped && card.sips > 0) {
            val sips = state.playerSips.toMutableMap()
            for (pid in card.targetIds) {
                sips[pid] = (sips[pid] ?: 0) + card.sips
            }
            state = state.copy(playerSips = sips, canUndo = history.isNotEmpty())
        }
    }

    fun incrementSips(playerId: String, amount: Int = 1) {
        pushHistory()
        val sips = state.playerSips.toMutableMap()
        sips[playerId] = (sips[playerId] ?: 0) + amount
        state = state.copy(playerSips = sips, canUndo = history.isNotEmpty())
    }

    fun decrementSips(playerId: String, amount: Int = 1) {
        pushHistory()
        val sips = state.playerSips.toMutableMap()
        sips[playerId] = maxOf(0, (sips[playerId] ?: 0) - amount)
        state = state.copy(playerSips = sips, canUndo = history.isNotEmpty())
    }

    fun cureVirus(cardId: String) {
        pushHistory()
        state = state.copy(activeViruses = state.activeViruses.filterNot { it.id == cardId }, canUndo = history.isNotEmpty())
    }

    fun undo(): Boolean {
        val prev = history.removeLastOrNull() ?: return false
        state = prev.copy(canUndo = history.isNotEmpty())
        return true
    }

    fun reset() {
        history.clear()
        state = SipDeckState(filter = state.filter)
    }

    private fun pushHistory() {
        history.addLast(state)
        if (history.size > MAX_HISTORY) history.removeFirst()
    }

    private fun hydrateSipCard(
        card: SipDeckCard,
        players: List<DeckPlayer>,
        intensity: DrinkIntensity,
        customMultiplier: Double,
    ): SipDeckCard {
        val (en, de, ids, targetType) = resolvePlaceholders(card.en, card.de, card.explanationEn, card.explanationDe, players, random)
        val finalSips = intensity.calculateSips(card.sips, customMultiplier)
        return card.copy(
            en = en.first,
            de = de.first,
            explanationEn = en.second,
            explanationDe = de.second,
            sips = finalSips,
            targetIds = ids,
            targetType = targetType,
        )
    }

    companion object {
        const val VIRUS_CURE_ID = "wc009"
        private const val MAX_HISTORY = 50
    }
}

class BuzzTapEngine(
    private val allCards: List<BuzzTapCard> = PartyDeckRepository.loadBuzzTap(),
    seed: Long = Random.nextLong(),
) {
    private val random = Random(seed)
    private val history = ArrayDeque<BuzzTapState>()
    var state: BuzzTapState = BuzzTapState()
        private set

    fun configure(
        categories: Set<BuzzTapCategory> = state.categories,
        intensity: DrinkIntensity = state.intensity,
        customIntensityMultiplier: Double = state.customIntensityMultiplier,
        twoPlayerSafeOnly: Boolean = state.twoPlayerSafeOnly,
        adultModeEnabled: Boolean = state.adultModeEnabled,
    ) {
        pushHistory()
        state = state.copy(
            categories = categories,
            intensity = intensity,
            customIntensityMultiplier = customIntensityMultiplier,
            twoPlayerSafeOnly = twoPlayerSafeOnly,
            adultModeEnabled = adultModeEnabled,
            canUndo = history.isNotEmpty(),
        )
    }

    fun availableCards(): List<BuzzTapCard> {
        if (!state.adultModeEnabled) return emptyList()
        return allCards.filter { c ->
            c.category in state.categories && (!state.twoPlayerSafeOnly || c.twoPlayerSafe)
        }
    }

    fun drawNext(players: List<DeckPlayer> = emptyList()): BuzzTapCard? {
        val available = availableCards()
        if (available.isEmpty()) return null
        pushHistory()

        val unseen = available.filter { it.id !in state.seenCardIds }
        val pool = unseen.ifEmpty {
            val lastId = state.playedCards.lastOrNull()?.id
            available.filter { it.id != lastId }.ifEmpty { available }
        }
        val nextSeen = if (unseen.isNotEmpty()) state.seenCardIds.toMutableSet() else mutableSetOf()
        val picked = pool[random.nextInt(pool.size)]
        nextSeen.add(picked.id)

        val (en, de, ids, targetType) = resolvePlaceholders(picked.en, picked.de, picked.explanationEn, picked.explanationDe, players, random)
        val finalSips = state.intensity.calculateSips(picked.sips, state.customIntensityMultiplier)
        val hydrated = picked.copy(
            en = en.first,
            de = de.first,
            explanationEn = en.second,
            explanationDe = de.second,
            sips = finalSips,
            targetIds = ids,
            targetType = targetType,
        )
        state = state.copy(
            playedCards = state.playedCards + hydrated,
            seenCardIds = nextSeen,
            canUndo = history.isNotEmpty(),
        )
        return hydrated
    }

    fun completeCard(skipped: Boolean) {
        val card = state.currentCard ?: return
        pushHistory()
        if (!skipped && card.sips > 0) {
            val sips = state.playerSips.toMutableMap()
            for (pid in card.targetIds) {
                sips[pid] = (sips[pid] ?: 0) + card.sips
            }
            state = state.copy(playerSips = sips, canUndo = history.isNotEmpty())
        }
    }

    fun undo(): Boolean {
        val prev = history.removeLastOrNull() ?: return false
        state = prev.copy(canUndo = history.isNotEmpty())
        return true
    }

    private fun pushHistory() {
        history.addLast(state)
        if (history.size > 50) history.removeFirst()
    }
}

class WayQuestEngine(
    private val allCards: List<WayQuestCard> = PartyDeckRepository.loadWayQuest(),
    seed: Long = Random.nextLong(),
) {
    private val random = Random(seed)
    private val history = ArrayDeque<WayQuestState>()
    var state: WayQuestState = WayQuestState()
        private set

    fun setCategories(categories: Set<WayQuestCategory>) {
        if (categories.isEmpty()) return
        pushHistory()
        state = state.copy(categories = categories, canUndo = history.isNotEmpty())
    }

    fun drawNext(players: List<DeckPlayer> = emptyList()): WayQuestCard? {
        val effectivePlayers = players.size.coerceAtLeast(1)
        val selected = allCards.filter { it.category in state.categories }
        val available = selected.filter { it.minPlayers <= effectivePlayers }.ifEmpty { selected }
        if (available.isEmpty()) return null
        pushHistory()

        val unseen = available.filter { it.id !in state.seenCardIds }
        val pool = unseen.ifEmpty {
            val lastId = state.playedCards.lastOrNull()?.id
            available.filter { it.id != lastId }.ifEmpty { available }
        }
        val nextSeen = if (unseen.isNotEmpty()) state.seenCardIds.toMutableSet() else mutableSetOf()
        val picked = pool[random.nextInt(pool.size)]
        nextSeen.add(picked.id)

        val (en, de, _, _) = resolvePlaceholders(picked.en, picked.de, null, null, players, random)
        val hydrated = picked.copy(en = en.first, de = de.first)
        state = state.copy(playedCards = state.playedCards + hydrated, seenCardIds = nextSeen, canUndo = history.isNotEmpty())
        return hydrated
    }

    fun recordWinner(playerId: String?, points: Int = 1) {
        pushHistory()
        val scores = state.scores.toMutableMap()
        if (playerId != null) scores[playerId] = (scores[playerId] ?: 0) + points
        state = state.copy(scores = scores, lastWinnerId = playerId, canUndo = history.isNotEmpty())
    }

    fun undo(): Boolean {
        val prev = history.removeLastOrNull() ?: return false
        state = prev.copy(canUndo = history.isNotEmpty())
        return true
    }

    private fun pushHistory() {
        history.addLast(state)
        if (history.size > 50) history.removeFirst()
    }
}

class FactQuestEngine(
    private val allCards: List<FactQuestCard> = PartyDeckRepository.loadFactQuest(),
    seed: Long = Random.nextLong(),
) {
    private val random = Random(seed)
    private val history = ArrayDeque<FactQuestState>()
    var state: FactQuestState = FactQuestState()
        private set

    fun setCategories(categories: Set<FactQuestCategory>) {
        if (categories.isEmpty()) return
        pushHistory()
        state = state.copy(categories = categories, canUndo = history.isNotEmpty())
    }

    fun drawNext(): FactQuestCard? {
        val available = allCards.filter { it.category in state.categories }
        if (available.isEmpty()) return null
        pushHistory()

        val unseen = available.filter { it.id !in state.seenCardIds }
        val pool = unseen.ifEmpty {
            val lastId = state.playedCards.lastOrNull()?.id
            available.filter { it.id != lastId }.ifEmpty { available }
        }
        val nextSeen = if (unseen.isNotEmpty()) state.seenCardIds.toMutableSet() else mutableSetOf()
        val picked = pool[random.nextInt(pool.size)]
        nextSeen.add(picked.id)
        state = state.copy(playedCards = state.playedCards + picked, seenCardIds = nextSeen, canUndo = history.isNotEmpty())
        return picked
    }

    fun undo(): Boolean {
        val prev = history.removeLastOrNull() ?: return false
        state = prev.copy(canUndo = history.isNotEmpty())
        return true
    }

    private fun pushHistory() {
        history.addLast(state)
        if (history.size > 50) history.removeFirst()
    }
}

private data class PlaceholderResult(
    val en: Pair<String, String?>,
    val de: Pair<String, String?>,
    val targetIds: List<String>,
    val targetType: DeckTargetType,
)

private fun resolvePlaceholders(
    rawEn: String,
    rawDe: String,
    explEn: String?,
    explDe: String?,
    players: List<DeckPlayer>,
    random: Random,
): PlaceholderResult {
    var en = rawEn
    var de = rawDe
    var eEn = explEn
    var eDe = explDe
    val targetIds = mutableListOf<String>()
    var targetType = DeckTargetType.MANUAL

    if (players.isNotEmpty()) {
        val p1Idx = random.nextInt(players.size)
        val p1 = players[p1Idx]
        en = en.replace("{0}", p1.name)
        de = de.replace("{0}", p1.name)
        eEn = eEn?.replace("{0}", p1.name)
        eDe = eDe?.replace("{0}", p1.name)

        val needsSecond = en.contains("{1}") || de.contains("{1}") || (eEn?.contains("{1}") == true) || (eDe?.contains("{1}") == true)
        if (needsSecond && players.size > 1) {
            var p2Idx = random.nextInt(players.size)
            while (p2Idx == p1Idx) p2Idx = random.nextInt(players.size)
            val p2 = players[p2Idx]
            en = en.replace("{1}", p2.name)
            de = de.replace("{1}", p2.name)
            eEn = eEn?.replace("{1}", p2.name)
            eDe = eDe?.replace("{1}", p2.name)
            targetIds.addAll(listOf(p1.id, p2.id))
            targetType = DeckTargetType.DUAL
        } else {
            targetIds.add(p1.id)
            targetType = DeckTargetType.SINGLE
        }
    }

    val lowerEn = rawEn.lowercase()
    val lowerDe = rawDe.lowercase()
    if (
        lowerEn.contains("everyone") ||
        lowerEn.contains("last place") ||
        lowerEn.contains("group vote") ||
        lowerEn.contains("group challenge") ||
        lowerDe.contains("alle ") ||
        lowerDe.contains("jeder ") ||
        lowerDe.contains("gruppenabstimmung") ||
        lowerDe.contains("gruppen-challenge")
    ) {
        targetIds.clear()
        targetIds.addAll(players.map { it.id })
        targetType = DeckTargetType.EVERYONE
    }

    return PlaceholderResult(en to eEn, de to eDe, targetIds, targetType)
}
