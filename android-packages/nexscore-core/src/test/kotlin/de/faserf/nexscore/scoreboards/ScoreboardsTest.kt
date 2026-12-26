// SPDX-License-Identifier: MIT
package de.faserf.nexscore.scoreboards

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoreboardsTest {

    // -----------------------------------------------------------------------
    // 1. Wizard
    // -----------------------------------------------------------------------
    @Test
    fun `wizard scoring variants anniversary cards and undo redo`() {
        val engine = WizardScoreEngine()
        engine.initGame(
            playerIds = listOf("a", "b", "c"),
            scoringVariant = WizardScoringVariant.STANDARD,
            cannotEqualRoundIndex = true,
            anniversaryCards = true,
        )

        assertFalse(engine.recordBids(mapOf("a" to 1, "b" to 1, "c" to 0), roundIndex = 2))
        assertTrue(engine.recordBids(mapOf("a" to 1, "b" to 2, "c" to 0), roundIndex = 2))

        val r1 = WizardRound(
            roundIndex = 2,
            bids = mapOf("a" to 1, "b" to 2, "c" to 0),
            tricks = mapOf("a" to 1, "b" to 0, "c" to 0),
            blownTricks = 1,
            playedDragon = mapOf("a" to true),
            playedFairy = mapOf("c" to true),
        )
        assertTrue(engine.validateTricks(r1.tricks, r1.blownTricks, targetRoundIndex = 2))
        engine.addRound(r1)

        // a: exact(20+10)+dragon(10)=40, b: miss(-20), c: exact(20)+fairy(-10)=10
        assertEquals(40, engine.calculatePlayerScore("a"))
        assertEquals(-20, engine.calculatePlayerScore("b"))
        assertEquals(10, engine.calculatePlayerScore("c"))
        assertEquals(listOf("a"), engine.leaders())

        // Lenient & Extreme checks on a missed bid (bid=1, trick=3 -> diff=2)
        val missRound = WizardRound(1, bids = mapOf("a" to 1), tricks = mapOf("a" to 3))
        assertEquals(-20, WizardScoreEngine.calculateRoundScore("a", missRound, WizardScoringVariant.STANDARD))
        assertEquals(10, WizardScoreEngine.calculateRoundScore("a", missRound, WizardScoringVariant.LENIENT))
        assertEquals(-40, WizardScoreEngine.calculateRoundScore("a", missRound, WizardScoringVariant.EXTREME))

        // Undo & redo
        assertTrue(engine.undo())
        assertEquals(0, engine.calculatePlayerScore("a"))
        assertTrue(engine.redo())
        assertEquals(40, engine.calculatePlayerScore("a"))
    }

    // -----------------------------------------------------------------------
    // 2. Qwixx
    // -----------------------------------------------------------------------
    @Test
    fun `qwixx row locking misthrows and triangular scoring`() {
        val engine = QwixxScoreEngine()
        engine.initPlayers(listOf("p1", "p2"))

        // Cannot lock 12 before 5 crosses
        assertFalse(engine.crossNumber("p1", QwixxColor.RED, 12))

        // Cross 5 numbers ascending then lock with 12
        listOf(2, 4, 6, 8, 10).forEach { assertTrue(engine.crossNumber("p1", QwixxColor.RED, it)) }
        // Going backwards rejected
        assertFalse(engine.crossNumber("p1", QwixxColor.RED, 9))
        // Lock cell succeeds and locks row globally
        assertTrue(engine.crossNumber("p1", QwixxColor.RED, 12))
        assertTrue(QwixxColor.RED in engine.state.globallyLockedRows)
        // Other player can no longer cross in locked row
        assertFalse(engine.crossNumber("p2", QwixxColor.RED, 3))

        // 6 crosses + 1 lock bonus cross = 7 -> 7*8/2 = 28
        assertEquals(28, engine.state.sheets.getValue("p1").rowScore(QwixxColor.RED))

        // Misthrows: -5 each, capped at 4 -> triggers game over
        repeat(4) { assertTrue(engine.addMisthrow("p2")) }
        assertFalse(engine.addMisthrow("p2"))
        assertEquals(-20, engine.scores()["p2"])
        assertTrue(engine.state.isGameOver)
    }

    // -----------------------------------------------------------------------
    // 3. Schafkopf
    // -----------------------------------------------------------------------
    @Test
    fun `schafkopf sauspiel solo and ramsch payouts are zero sum`() {
        val players = listOf("p1", "p2", "p3", "p4")
        val engine = SchafkopfScoreEngine()
        engine.initPlayers(players)

        // Sauspiel: base=10 + schneider(10) + 3 runners(30) = 50c per player
        val sauspiel = SchafkopfRound(
            roundIndex = 1,
            gameType = SchafkopfGameType.SAUSPIEL,
            activePlayerId = "p1",
            partnerPlayerId = "p2",
            points = mapOf("p1" to 50, "p2" to 45, "p3" to 15, "p4" to 10),
            schneider = true,
            runners = 3,
        )
        engine.addRound(sauspiel)
        val afterSau = engine.balancesCents()
        assertEquals(50, afterSau["p1"])
        assertEquals(50, afterSau["p2"])
        assertEquals(-50, afterSau["p3"])
        assertEquals(-50, afterSau["p4"])
        assertEquals(0, afterSau.values.sum())

        // Solo with Bock round: base=10 * 2(solo) = 20 * 2(bock) = 40c -> active wins 120c
        engine.setBockRounds(1)
        val solo = SchafkopfRound(
            roundIndex = 2,
            gameType = SchafkopfGameType.SOLO,
            activePlayerId = "p3",
            points = mapOf("p3" to 70, "p1" to 20, "p2" to 20, "p4" to 10),
        )
        engine.addRound(solo)
        assertEquals(0, engine.state.bockRoundsRemaining)
        val afterSolo = engine.balancesCents()
        assertEquals(0, afterSolo.values.sum())
        assertEquals(70, afterSolo["p3"]) // -50 + 120

        // Ramsch with Jungfrau (p4 has 0 pts -> doubles value from 10c to 20c)
        val ramsch = SchafkopfRound(
            roundIndex = 3,
            gameType = SchafkopfGameType.RAMSCH,
            activePlayerId = "p1",
            points = mapOf("p1" to 80, "p2" to 25, "p3" to 15, "p4" to 0),
        )
        val ramschPayouts = ramsch.calculatePayoutsCents(players)
        assertEquals(-60, ramschPayouts["p1"])
        assertEquals(20, ramschPayouts["p2"])
        assertEquals(20, ramschPayouts["p3"])
        assertEquals(20, ramschPayouts["p4"])
        assertEquals(0, ramschPayouts.values.sum())
    }

    // -----------------------------------------------------------------------
    // 4. Kniffel
    // -----------------------------------------------------------------------
    @Test
    fun `kniffel upper bonus at 63 and multi kniffel bonus`() {
        val engine = KniffelScoreEngine()
        engine.initPlayers(listOf("p1"))

        // Bonus Kniffel rejected before scoring 50 in KNIFFEL
        assertFalse(engine.addBonusKniffel("p1"))

        // Upper sum = 3+6+9+12+15+18 = 63 -> +35 bonus
        engine.recordScore("p1", KniffelCategory.ONES, 3)
        engine.recordScore("p1", KniffelCategory.TWOS, 6)
        engine.recordScore("p1", KniffelCategory.THREES, 9)
        engine.recordScore("p1", KniffelCategory.FOURS, 12)
        engine.recordScore("p1", KniffelCategory.FIVES, 15)
        engine.recordScore("p1", KniffelCategory.SIXES, 18)
        assertEquals(63, engine.state.playerSheets.getValue("p1").upperSectionSum)
        assertEquals(35, engine.state.playerSheets.getValue("p1").upperSectionBonus)

        engine.recordScore("p1", KniffelCategory.KNIFFEL, 50)
        assertTrue(engine.addBonusKniffel("p1"))
        assertTrue(engine.addBonusKniffel("p1"))
        // Total: 63 + 35 + 50 + 100 = 248
        assertEquals(248, engine.scores()["p1"])

        // Dice evaluator checks
        assertEquals(25, KniffelScoreEngine.evaluateDice(listOf(2, 2, 5, 5, 5), KniffelCategory.FULL_HOUSE))
        assertEquals(30, KniffelScoreEngine.evaluateDice(listOf(1, 2, 3, 4, 6), KniffelCategory.SMALL_STRAIGHT))
        assertEquals(40, KniffelScoreEngine.evaluateDice(listOf(2, 3, 4, 5, 6), KniffelCategory.LARGE_STRAIGHT))
        assertEquals(50, KniffelScoreEngine.evaluateDice(listOf(6, 6, 6, 6, 6), KniffelCategory.KNIFFEL))
    }

    // -----------------------------------------------------------------------
    // 5. Arschloch
    // -----------------------------------------------------------------------
    @Test
    fun `arschloch ranks points and 5 player card exchange prompts`() {
        val players = listOf("p1", "p2", "p3", "p4", "p5")
        val names = players.associateWith { it.uppercase() }
        val engine = ArschlochScoreEngine()
        engine.initPlayers(players, usePoints = true, cardSwappingCount = 2)

        engine.recordRound(mapOf("p1" to 1, "p2" to 2, "p3" to 3, "p4" to 4, "p5" to 5))
        assertEquals(ArschlochRank.PRESIDENT, engine.state.playerStates.getValue("p1").lastRank)
        assertEquals(ArschlochRank.VICE_PRESIDENT, engine.state.playerStates.getValue("p2").lastRank)
        assertEquals(ArschlochRank.NEUTRAL, engine.state.playerStates.getValue("p3").lastRank)
        assertEquals(ArschlochRank.VICE_ARSCHLOCH, engine.state.playerStates.getValue("p4").lastRank)
        assertEquals(ArschlochRank.ARSCHLOCH, engine.state.playerStates.getValue("p5").lastRank)

        assertEquals(2, engine.state.playerStates.getValue("p1").points)
        assertEquals(-2, engine.state.playerStates.getValue("p5").points)
        assertEquals("p1", engine.leaders().first())

        val prompts = engine.cardExchangePrompts(names)
        assertEquals(4, prompts.size)
        assertEquals("p5", prompts[0].fromPlayerId)
        assertEquals("p1", prompts[0].toPlayerId)
        assertEquals(2, prompts[0].cardCount)
        assertEquals("p4", prompts[2].fromPlayerId)
        assertEquals("p2", prompts[2].toPlayerId)
        assertEquals(1, prompts[2].cardCount)
    }

    // -----------------------------------------------------------------------
    // 6–9. Extras (Darts, Phase 10, Romme, Generic)
    // -----------------------------------------------------------------------
    @Test
    fun `darts double out bust and checkout suggestions`() {
        val engine = DartsScoreEngine()
        engine.initPlayers(listOf("p1"), targetScore = 301, finishType = DartsFinishType.DOUBLE)

        // Score 261 -> 40 remaining (D20)
        engine.addRound("p1", DartRound(listOf(DartThrow(20, 3), DartThrow(20, 3), DartThrow(20, 3))))
        engine.addRound("p1", DartRound(listOf(DartThrow(20, 3), DartThrow(7, 3))))
        assertEquals(40, engine.remainingScores()["p1"])
        assertEquals(listOf("D20"), engine.checkoutSuggestionFor("p1"))

        // Bust: single 20 twice leaves 0 on single -> invalid double-out
        engine.addRound("p1", DartRound(listOf(DartThrow(20, 1), DartThrow(20, 1))))
        assertEquals(40, engine.remainingScores()["p1"])
        assertNull(engine.winner())

        // Valid double-out finish
        engine.addRound("p1", DartRound(listOf(DartThrow(20, 2))))
        assertEquals(0, engine.remainingScores()["p1"])
        assertEquals("p1", engine.winner())

        // Checkout & bogey checks
        assertEquals(listOf("T20", "T20", "D25"), DartsScoreEngine.checkoutSuggestion(170))
        assertNull(DartsScoreEngine.checkoutSuggestion(159))
        assertNull(DartsScoreEngine.checkoutSuggestion(169))
    }

    @Test
    fun `phase10 progression and leaderboard sorting`() {
        val engine = Phase10ScoreEngine()
        engine.initPlayers(listOf("p1", "p2"), variant = Phase10Variant.ORIGINAL)

        engine.recordPlayerRound("p1", penaltyPoints = 40, completedPhase = true)
        engine.recordPlayerRound("p2", penaltyPoints = 10, completedPhase = false)
        assertEquals(2, engine.state.playerStates.getValue("p1").currentPhase)
        assertEquals(1, engine.state.playerStates.getValue("p2").currentPhase)
        assertEquals(listOf("p1", "p2"), engine.leaders())
        assertEquals(10, engine.state.activePhases.size)
    }

    @Test
    fun `romme meld threshold hand romme doubling and lowest wins`() {
        val engine = RommeScoreEngine()
        engine.initPlayers(listOf("p1", "p2"), firstMeldPoints = 40, doubleOnHandRomme = true)

        assertFalse(engine.canOpenFirstMeld(39))
        assertTrue(engine.canOpenFirstMeld(40))

        engine.addRound(winnerId = "p1", rawPenaltyPoints = mapOf("p1" to 0, "p2" to 35), isHandRomme = true)
        assertEquals(0, engine.playerScore("p1"))
        assertEquals(70, engine.playerScore("p2"))
        assertEquals(listOf("p1", "p2"), engine.leaders())
    }

    @Test
    fun `generic scoreboard round entry quickAdd remove and undo`() {
        val engine = GenericScoreEngine()
        engine.initPlayers(listOf("p1", "p2"))

        engine.updateScore(roundIndex = 0, playerIndex = 0, score = 15)
        engine.quickAdd("p2", 25)
        assertEquals(mapOf("p1" to 15, "p2" to 25), engine.state.playerTotals)
        assertEquals(listOf("p2", "p1"), engine.leaders())

        assertTrue(engine.removeRound(1))
        assertEquals(mapOf("p1" to 15, "p2" to 0), engine.state.playerTotals)
        assertTrue(engine.undo())
        assertEquals(25, engine.state.playerTotals["p2"])
    }

    // -----------------------------------------------------------------------
    // 10. Volleyball (DVV, BVV, Beach)
    // -----------------------------------------------------------------------
    @Test
    fun `volleyball dvv bo5 deciding set mid-switch at 8 and match report`() {
        val engine = VolleyballScoreEngine()
        engine.setupMatch(VolleyballRuleSet.DVV, "Alpha", "Beta", initialSide = VolleyballSide.LEFT)

        // Win 2 sets A, 2 sets B -> reach deciding set 5
        repeat(2) {
            repeat(25) { engine.addPoint("A") }
            repeat(25) { engine.addPoint("B") }
        }
        assertEquals(4, engine.state.currentSetIndex)
        assertFalse(engine.state.matchFinished)

        // Mid-set side switch at 8 points in deciding set 5
        val sideBefore = engine.state.teamASide
        repeat(8) { engine.addPoint("A") }
        assertTrue(engine.state.currentSet.midSetSideSwitchDone)
        assertTrue(engine.state.pendingSideSwitch)
        assertEquals(sideBefore.flip(), engine.state.teamASide)
        engine.confirmSideSwitch()
        assertFalse(engine.state.pendingSideSwitch)

        // Finish deciding set 15:0
        repeat(7) { engine.addPoint("A") }
        assertTrue(engine.state.matchFinished)
        assertEquals(3 to 2, engine.state.setsWonA to engine.state.setsWonB)
        assertEquals(2 to 1, engine.state.leaguePoints)

        // Timeout & signals & report builder checks
        val sig = SignaturePath("referee", "Ref", listOf(SignaturePoint(0f, 0f, true), SignaturePoint(10f, 10f)))
        val report = VolleyballScoreEngine.buildMatchReportSummary(engine.state, listOf(sig))
        assertEquals("3:2", report.setsScore)
        assertTrue(report.summaryText.contains("Alpha vs Beta (DVV)"))
        assertTrue(report.summaryText.contains("referee:Ref"))
        assertEquals(14, VolleyballScoreEngine.HAND_SIGNALS.size)
    }

    @Test
    fun `volleyball bvv plays fixed 3x25 sets`() {
        val engine = VolleyballScoreEngine()
        engine.setupMatch(VolleyballRuleSet.BVV, "Home", "Guest")

        // Home wins first two sets, BVV continues into mandatory 3rd set to 25
        repeat(25) { engine.addPoint("A") }
        repeat(25) { engine.addPoint("A") }
        assertFalse(engine.state.matchFinished)
        assertEquals(2, engine.state.currentSetIndex)
        assertEquals(25, engine.state.rules.decidingSetPoints)

        // Guest takes 3rd set 25:0 -> match ends 2:1 -> league points 2:1
        repeat(25) { engine.addPoint("B") }
        assertTrue(engine.state.matchFinished)
        assertEquals(2 to 1, engine.state.setsWonA to engine.state.setsWonB)
        assertEquals(2 to 1, engine.state.leaguePoints)
    }

    @Test
    fun `volleyball beach bo3 auto side switch every 7 and 5 points and 1 timeout per set`() {
        val engine = VolleyballScoreEngine()
        engine.setupMatch(VolleyballRuleSet.BEACH, "Duo A", "Duo B", initialSide = VolleyballSide.LEFT)

        assertTrue(engine.takeTimeout("A"))
        assertFalse(engine.takeTimeout("A")) // max 1 timeout per set in Beach

        // Set 1: switch at total 7 points (4 + 3)
        repeat(4) { engine.addPoint("A") }
        repeat(3) { engine.addPoint("B") }
        assertEquals(1, engine.state.currentSet.sideSwitches)
        assertEquals(VolleyballSide.RIGHT, engine.state.teamASide)
        engine.confirmSideSwitch()

        // Finish Set 1 (A wins 21:3 -> switches at 7, 14, 21 total = 3 switches during play)
        repeat(17) { engine.addPoint("A") }
        // Set 2 starts, B wins 21:0
        assertEquals(1, engine.state.currentSetIndex)
        repeat(21) { engine.addPoint("B") }
        assertEquals(2, engine.state.currentSetIndex)

        // Deciding set 3 (15 pts): switch every 5 total points
        val startSideSet3 = engine.state.teamASide
        repeat(3) { engine.addPoint("A") }
        repeat(2) { engine.addPoint("B") }
        assertEquals(1, engine.state.currentSet.sideSwitches)
        assertEquals(startSideSet3.flip(), engine.state.teamASide)
        assertNotNull(engine.state.currentSet.pointHistory.lastOrNull())
    }
}
