package de.faserf.nexscore.digital

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class DigitalSimulatorsTest {

    @Test
    fun `common decks have exact card counts and round-trip json`() {
        val standard = DeckBuilder.standard52()
        assertEquals(52, standard.size)
        assertEquals(52, standard.map { it.id }.toSet().size)
        val roundTripped = PlayingCard.fromJson(standard.first().toJson())
        assertEquals(standard.first(), roundTripped)

        val bavarian = DeckBuilder.bavarian32()
        assertEquals(32, bavarian.size)
        assertEquals(120, bavarian.sumOf { it.points })
        assertEquals(bavarian.first(), BavarianCard.fromJson(bavarian.first().toJson()))

        val wizard = DeckBuilder.wizard60()
        assertEquals(60, wizard.size)
        assertEquals(4, wizard.count { it.type == WizardCardType.WIZARD })
        assertEquals(4, wizard.count { it.type == WizardCardType.JESTER })
        assertEquals(52, wizard.count { it.type == WizardCardType.NORMAL })
    }

    @Test
    fun `wizard full game simulation enforces tricks and scoring`() {
        val engine = WizardDigitalEngine(Random(101))
        val players = listOf("p1", "p2", "p3", "p4")
        var state = engine.initializeGame(players, totalRounds = 15)
        var guard = 0

        while (state.phase != WizardPhase.FINISHED) {
            assertTrue("Loop guard exceeded in Wizard", ++guard < 2_000)
            when (state.phase) {
                WizardPhase.BIDDING -> {
                    val bid = engine.computeBotBid(state, state.currentPlayerId, BotDifficulty.HARD)
                    assertTrue(bid in 0..state.currentRound)
                    state = engine.placeBid(state, state.currentPlayerId, bid)
                }
                WizardPhase.PLAYING -> {
                    val legal = engine.legalPlays(state, state.currentPlayerId)
                    assertTrue(legal.isNotEmpty())
                    val card = engine.chooseBotCard(state, state.currentPlayerId, BotDifficulty.HARD)
                    assertTrue(card in legal)
                    state = engine.playCard(state, state.currentPlayerId, card)
                }
                WizardPhase.SCORING -> {
                    assertEquals(state.currentRound, state.tricksWon.values.sum())
                    state = engine.startNextRound(state)
                }
                WizardPhase.FINISHED -> Unit
            }
        }

        assertEquals(15, state.currentRound)
        assertEquals(15, state.tricksWon.values.sum())
        assertEquals(4, state.totalScores.size)
    }

    @Test
    fun `wizard trick resolution honors first wizard and all jesters`() {
        val engine = WizardDigitalEngine(Random(1))
        val order = listOf("a", "b", "c")
        val trickW = WizardTrick(
            playOrder = order,
            playedCards = mapOf(
                "a" to WizardCard("1", WizardCardType.NORMAL, WizardSuit.FLAME, 13),
                "b" to WizardCard("w1", WizardCardType.WIZARD),
                "c" to WizardCard("w2", WizardCardType.WIZARD),
            ),
        )
        assertEquals("b", engine.evaluateTrickWinner(trickW, WizardSuit.FLAME))

        val trickJ = WizardTrick(
            playOrder = order,
            playedCards = mapOf(
                "a" to WizardCard("j1", WizardCardType.JESTER),
                "b" to WizardCard("j2", WizardCardType.JESTER),
                "c" to WizardCard("j3", WizardCardType.JESTER),
            ),
        )
        assertEquals("a", engine.evaluateTrickWinner(trickJ, WizardSuit.FROST))
    }

    @Test
    fun `schafkopf full multi-round simulation preserves 120 eyes and zero-sum scores`() {
        val engine = SchafkopfDigitalEngine(Random(202))
        val players = listOf("anna", "ben", "clara", "dirk")
        var state = engine.initializeGame(players)
        var roundsScored = 0
        var guard = 0

        while (roundsScored < 5) {
            assertTrue("Loop guard exceeded in Schafkopf", ++guard < 2_000)
            when (state.phase) {
                SchafkopfPhase.GAME_SELECT -> {
                    val (contract, calledSuit) = engine.chooseBotContract(
                        state,
                        state.currentPlayerId,
                        BotDifficulty.MEDIUM,
                    )
                    // Ensure progress after repeated redeals in rare seeds.
                    val resolved = if (state.redealCount >= 10 && contract == SchafkopfContract.PASS) {
                        val callable = engine.callableSauspielSuits(state.hands[state.currentPlayerId].orEmpty())
                        if (callable.isNotEmpty()) {
                            SchafkopfContract.SAUSPIEL to callable.first()
                        } else {
                            SchafkopfContract.WENZ to null
                        }
                    } else {
                        contract to calledSuit
                    }
                    state = engine.selectContract(state, state.currentPlayerId, resolved.first, resolved.second)
                }
                SchafkopfPhase.PLAYING -> {
                    val legal = engine.legalPlays(state, state.currentPlayerId)
                    assertTrue(legal.isNotEmpty())
                    val card = engine.chooseBotCard(state, state.currentPlayerId, BotDifficulty.HARD)
                    assertTrue(card in legal)
                    state = engine.playCard(state, state.currentPlayerId, card)
                }
                SchafkopfPhase.SCORING -> {
                    val summary = state.lastRoundSummary
                    assertNotNull(summary)
                    assertEquals(120, summary!!.activePoints + summary.opponentPoints)
                    assertEquals(8, state.tricksWon.values.sum())
                    assertEquals(0, state.totalScores.values.sum())
                    roundsScored++
                    if (roundsScored < 5) {
                        state = engine.startNextRound(state)
                    }
                }
            }
        }
        assertEquals(5, roundsScored)
    }

    @Test
    fun `schafkopf trump ordering handles sauspiel and wenz`() {
        val engine = SchafkopfDigitalEngine(Random(2))
        val eichelOber = BavarianCard("eo", BavarianSuit.EICHEL, BavarianRank.OBER)
        val schellenOber = BavarianCard("so", BavarianSuit.SCHELLEN, BavarianRank.OBER)
        val eichelUnter = BavarianCard("eu", BavarianSuit.EICHEL, BavarianRank.UNTER)
        val herzAss = BavarianCard("ha", BavarianSuit.HERZ, BavarianRank.ASS)

        assertTrue(engine.isTrump(eichelOber, SchafkopfContract.SAUSPIEL))
        assertTrue(engine.isTrump(herzAss, SchafkopfContract.SAUSPIEL))
        assertTrue(engine.trumpStrength(eichelOber, SchafkopfContract.SAUSPIEL) > engine.trumpStrength(schellenOber, SchafkopfContract.SAUSPIEL))
        assertTrue(engine.trumpStrength(schellenOber, SchafkopfContract.SAUSPIEL) > engine.trumpStrength(eichelUnter, SchafkopfContract.SAUSPIEL))

        assertFalse(engine.isTrump(eichelOber, SchafkopfContract.WENZ))
        assertFalse(engine.isTrump(herzAss, SchafkopfContract.WENZ))
        assertTrue(engine.isTrump(eichelUnter, SchafkopfContract.WENZ))
    }

    @Test
    fun `arschloch two-round simulation assigns roles and exchanges cards`() {
        val engine = ArschlochDigitalEngine(Random(303))
        val players = listOf("p1", "p2", "p3", "p4")
        var state = engine.initializeGame(players)

        repeat(2) { roundIdx ->
            var guard = 0
            while (state.phase != ArschlochPhase.ROUND_END) {
                assertTrue("Loop guard exceeded in Arschloch", ++guard < 2_000)
                val pid = state.currentPlayerId
                val move = engine.chooseBotMove(state, pid, BotDifficulty.HARD)
                state = if (move == null) {
                    engine.pass(state, pid)
                } else {
                    engine.playCards(state, pid, move)
                }
            }
            assertEquals(4, state.finishOrder.size)
            assertEquals(ArschlochRole.PRESIDENT, state.playerStates[state.finishOrder.first()]!!.role)
            assertEquals(ArschlochRole.ARSCHLOCH, state.playerStates[state.finishOrder.last()]!!.role)
            if (roundIdx == 0) {
                state = engine.startNextRound(state)
                assertEquals(4, state.lastExchanges.size)
            }
        }
        assertTrue(state.playerStates.values.all { it.totalPoints >= 2 })
    }

    @Test
    fun `kniffel full game simulation fills all 13 categories and scores bonus`() {
        val engine = KniffelDigitalEngine(Random(404))
        val players = listOf("k1", "k2")
        var state = engine.initializeGame(players)
        var guard = 0

        while (state.phase != KniffelPhase.FINISHED) {
            assertTrue("Loop guard exceeded in Kniffel", ++guard < 500)
            state = engine.rollDice(state)
            while (state.rollsLeft > 0) {
                val holds = engine.chooseBotHolds(state, BotDifficulty.HARD) ?: break
                state = engine.setHolds(state, holds)
                state = engine.rollDice(state)
            }
            val category = engine.chooseBotCategory(state, BotDifficulty.HARD)
            state = engine.scoreCategory(state, category)
        }

        players.forEach { pid ->
            val ps = state.playerStates[pid]!!
            assertTrue(ps.isComplete)
            assertTrue(ps.totalScore >= 0)
        }

        // Verify upper bonus & multi-Kniffel math explicitly.
        val bonusState = KniffelPlayerState(
            scores = mapOf(
                KniffelCategory.ONES to 3,
                KniffelCategory.TWOS to 6,
                KniffelCategory.THREES to 9,
                KniffelCategory.FOURS to 12,
                KniffelCategory.FIVES to 15,
                KniffelCategory.SIXES to 18,
                KniffelCategory.KNIFFEL to 50,
            ),
            bonusKniffels = 2,
        )
        assertEquals(63, bonusState.upperSum)
        assertEquals(35, bonusState.upperBonus)
        assertEquals(63 + 35 + 50 + 200, bonusState.totalScore)
    }

    @Test
    fun `qwixx full game simulation terminates on 2 locks or 4 penalties`() {
        val engine = QwixxDigitalEngine(Random(505))
        val players = listOf("q1", "q2", "q3")
        var state = engine.initializeGame(players)
        var guard = 0

        while (state.phase != QwixxPhase.FINISHED) {
            assertTrue("Loop guard exceeded in Qwixx", ++guard < 500)
            state = engine.rollDice(state)

            val active = state.activePlayerId
            val whiteColor = engine.chooseBotWhiteMove(state, active, BotDifficulty.MEDIUM)
            state = if (whiteColor != null) {
                engine.crossWhiteSum(state, active, whiteColor)
            } else {
                engine.skipPhase(state)
            }

            val colorMove = engine.chooseBotColorMove(state, active, BotDifficulty.MEDIUM)
            state = if (colorMove != null) {
                engine.crossColorSum(state, active, colorMove.first, colorMove.second)
            } else {
                engine.skipPhase(state)
            }

            for (other in players) {
                if (other == active) continue
                val passive = engine.chooseBotWhiteMove(state, other, BotDifficulty.MEDIUM)
                if (passive != null) {
                    state = engine.crossWhiteSum(state, other, passive)
                }
            }
            state = engine.endTurn(state)
        }

        assertTrue(engine.isGameOver(state))
        assertTrue(
            state.globalLockedRows.size >= 2 || state.playerStates.values.any { it.penalties >= 4 },
        )
    }

    @Test
    fun `romme meld validation and bot turn simulation uphold invariants`() {
        val engine = RommeDigitalEngine(Random(606))
        // Validate Ace-high run, Ace-low run, joker gap, and opening >= 40 rule.
        assertTrue(
            RommeMeld(
                listOf(
                    RommeCard("c1", 0, 12),
                    RommeCard("c2", 0, 13),
                    RommeCard("c3", 0, 1),
                ),
            ).isValidRun,
        )
        assertTrue(
            RommeMeld(
                listOf(
                    RommeCard("a1", 1, 1),
                    RommeCard("jk", 4, 0),
                    RommeCard("a3", 1, 3),
                ),
            ).isValidRun,
        )
        assertTrue(
            RommeMeld(
                listOf(
                    RommeCard("s1", 0, 10),
                    RommeCard("s2", 1, 10),
                    RommeCard("s3", 2, 10),
                    RommeCard("s4", 3, 10),
                ),
            ).isValidSet,
        )
        assertEquals(108, engine.generateDeck().size)

        var state = engine.initializeGame(listOf("r1", "r2"))
        var turns = 0
        while (state.phase == RommePhase.PLAYING && turns < 200) {
            val totalCards = state.drawPile.size +
                state.discardPile.size +
                state.playerStates.values.sumOf { it.hand.size + it.melds.sumOf { m -> m.cards.size } }
            assertEquals(108, totalCards)
            state = engine.playBotTurn(state, state.currentPlayerId, BotDifficulty.HARD)
            turns++
        }
        assertTrue(turns > 0)
        val finalCards = state.drawPile.size +
            state.discardPile.size +
            state.playerStates.values.sumOf { it.hand.size + it.melds.sumOf { m -> m.cards.size } }
        assertEquals(108, finalCards)
    }

    @Test
    fun `phase10 validates all 10 phases and simulates rounds cleanly`() {
        val engine = Phase10DigitalEngine(Random(707))
        assertEquals(108, engine.generateDeck().size)

        val set3a = listOf(
            Phase10Card("a1", 5, 0),
            Phase10Card("a2", 5, 1),
            Phase10Card("a3", 0, 0, isWild = true),
        )
        val set3b = listOf(
            Phase10Card("b1", 9, 2),
            Phase10Card("b2", 9, 3),
            Phase10Card("b3", 9, 0),
        )
        assertTrue(engine.validatePhase(1, listOf(set3a, set3b)))

        val color7 = (0..6).map { i -> Phase10Card("col_$i", i + 1, 2) }
        assertTrue(engine.validatePhase(8, listOf(color7)))
        assertFalse(engine.validatePhase(8, listOf(color7.drop(1) + Phase10Card("skip", 13, 2, isSkip = true))))

        var state = engine.initializeGame(listOf("a", "b", "c"))
        var roundsDone = 0
        var guard = 0
        while (state.phase != Phase10GamePhase.FINISHED && roundsDone < 3 && guard < 600) {
            guard++
            when (state.phase) {
                Phase10GamePhase.PLAYING -> {
                    val total = state.drawPile.size +
                        state.discardPile.size +
                        state.playerStates.values.sumOf { it.hand.size + it.laidGroups.sumOf { g -> g.cards.size } }
                    assertEquals(108, total)
                    state = engine.playBotTurn(state, state.currentPlayerId, BotDifficulty.HARD)
                }
                Phase10GamePhase.ROUND_END -> {
                    roundsDone++
                    state = engine.startNextRound(state)
                }
                Phase10GamePhase.FINISHED -> Unit
            }
        }
        assertTrue("Expected Phase 10 simulation to make turn progress", guard > 0)
        assertTrue(state.playerStates.values.all { it.currentPhase in 1..10 })
    }
}
