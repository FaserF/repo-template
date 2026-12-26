// SPDX-License-Identifier: MIT
package de.faserf.nexscore.digital

import de.faserf.nexscore.scoreboards.JesterTrumpRule
import de.faserf.nexscore.scoreboards.WizardScoreEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ArschlochCardSwapTest {
    @Test
    fun interactiveCardSwapPhaseExchangesCardsAndStartsPlaying() {
        val engine = ArschlochDigitalEngine(Random(99))
        var state = engine.initializeGame(listOf("p1", "p2", "p3", "p4"))
        while (state.phase != ArschlochPhase.ROUND_END) {
            val pid = state.currentPlayerId
            val move = engine.chooseBotMove(state, pid, BotDifficulty.MEDIUM)
            state = if (move == null) engine.pass(state, pid) else engine.playCards(state, pid, move)
        }

        val swapState = engine.startNextRoundWithSwapPhase(state)
        assertEquals(ArschlochPhase.CARD_SWAP, swapState.phase)
        assertEquals(4, swapState.pendingSwaps.size)

        val finished = engine.autoCompletePendingSwaps(swapState)
        assertEquals(ArschlochPhase.PLAYING, finished.phase)
        assertEquals(4, finished.lastExchanges.size)
        val bottomId = finished.playerOrder.first { finished.playerStates[it]?.role == ArschlochRole.ARSCHLOCH }
        assertEquals(bottomId, finished.currentPlayerId)
    }

    @Test
    fun wizardForbiddenBidGermanFlagJesterRulesAndCustomRounds() {
        val wizard = WizardScoreEngine()
        wizard.initGame(
            playerIds = listOf("a", "b", "c"),
            customStartRound = 3,
            customTotalRounds = 7,
            ruleSticheDuertenNichtAufgehen = true,
            jesterTrumpRules = JesterTrumpRule.FIRST_CARD_SUIT,
        )
        assertEquals(listOf(3, 4, 5, 6, 7), wizard.state.roundSequence())
        assertEquals(JesterTrumpRule.FIRST_CARD_SUIT, wizard.state.jesterTrumpRules)
        assertEquals(1, wizard.forbiddenBid(mapOf("a" to 1, "b" to 1), roundIndex = 3))
        assertFalse(wizard.recordBids(mapOf("a" to 1, "b" to 1, "c" to 1), roundIndex = 3))
        assertTrue(wizard.recordBids(mapOf("a" to 1, "b" to 1, "c" to 0), roundIndex = 3))
    }
}
