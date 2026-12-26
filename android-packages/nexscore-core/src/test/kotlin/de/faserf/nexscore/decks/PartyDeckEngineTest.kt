// SPDX-License-Identifier: MIT
package de.faserf.nexscore.decks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyDeckEngineTest {
    private val players = listOf(
        DeckPlayer("p1", "Alice"),
        DeckPlayer("p2", "Bob"),
        DeckPlayer("p3", "Carol"),
    )

    @Test
    fun allFourDecksLoadCleanlyWithAuthenticEnAndDeText() {
        val sipDeck = PartyDeckRepository.loadSipDeck()
        val buzzTap = PartyDeckRepository.loadBuzzTap()
        val wayQuest = PartyDeckRepository.loadWayQuest()
        val factQuest = PartyDeckRepository.loadFactQuest()

        assertEquals(146, sipDeck.size)
        assertEquals(119, buzzTap.size)
        assertEquals(50, wayQuest.size)
        assertEquals(360, factQuest.size)

        val deckResources = listOf(
            "/nexscore/decks/buzztap.json",
            "/nexscore/decks/factquest_part1.json",
            "/nexscore/decks/factquest_part2.json",
            "/nexscore/decks/factquest_part3.json",
            "/nexscore/decks/sipdeck_part1.json",
            "/nexscore/decks/sipdeck_part2.json",
            "/nexscore/decks/wayquest.json",
        )
        deckResources.forEach { path ->
            val raw = requireNotNull(PartyDeckRepository::class.java.getResourceAsStream(path)) {
                "Missing deck resource: $path"
            }.bufferedReader(Charsets.UTF_8).use { it.readText() }
            assertFalse("Literal u0027 found in $path", raw.contains("u0027"))
        }

        val fqById = factQuest.associateBy { it.id }
        val rf020 = requireNotNull(fqById["rf020"])
        assertTrue(rf020.en.contains("1.3 million Earths"))
        assertTrue(rf020.de.contains("1,3 Millionen Erden"))
        assertTrue(rf020.explanationDe.contains("Sonne"))

        val rf022 = requireNotNull(fqById["rf022"])
        assertTrue(rf022.en.contains("Colosseum"))
        assertTrue(rf022.de.contains("Kolosseum"))
        assertTrue(rf022.explanationDe.contains("Naumachien"))

        val rf024 = requireNotNull(fqById["rf024"])
        assertTrue(rf024.en.contains("Crows"))
        assertTrue(rf024.de.contains("Krähen"))
        assertTrue(rf024.explanationDe.contains("University of Washington"))

        sipDeck.forEach {
            assertTrue("SipDeck ${it.id} EN blank", it.en.isNotBlank())
            assertTrue("SipDeck ${it.id} DE blank", it.de.isNotBlank())
            assertTrue("SipDeck ${it.id} must be adultOnly", it.adultOnly)
        }
        buzzTap.forEach {
            assertTrue("BuzzTap ${it.id} EN blank", it.en.isNotBlank())
            assertTrue("BuzzTap ${it.id} DE blank", it.de.isNotBlank())
            assertTrue("BuzzTap ${it.id} must be adultOnly", it.adultOnly)
        }
        wayQuest.forEach {
            assertTrue("WayQuest ${it.id} EN blank", it.en.isNotBlank())
            assertTrue("WayQuest ${it.id} DE blank", it.de.isNotBlank())
            assertTrue("WayQuest ${it.id} must be ttsReady", it.ttsReady)
        }
        factQuest.forEach {
            assertTrue("FactQuest ${it.id} EN blank", it.en.isNotBlank())
            assertTrue("FactQuest ${it.id} DE blank", it.de.isNotBlank())
            assertTrue("FactQuest ${it.id} expl EN blank", it.explanationEn.isNotBlank())
            assertTrue("FactQuest ${it.id} expl DE blank", it.explanationDe.isNotBlank())
            assertTrue("FactQuest ${it.id} invalid URL: ${it.sourceUrl}", it.sourceUrl.startsWith("https://"))
        }
    }

    @Test
    fun sipDeckRespectsAdultGateCategoriesTagsAndTwoPlayerSafe() {
        assertFalse(SipDeckFilter().adultModeEnabled)
        assertFalse(BuzzTapState().adultModeEnabled)

        val engine = SipDeckEngine(seed = 123L, hydrationProbabilityOverride = 0.0)

        // 18+ gate disabled by default blocks draws
        assertTrue(engine.availableCards().isEmpty())
        assertNull(engine.drawNext(players))

        val btDefaultEngine = BuzzTapEngine(seed = 123L)
        assertTrue(btDefaultEngine.availableCards().isEmpty())
        assertNull(btDefaultEngine.drawNext(players))

        // Filter to FLIRTY + two-player-safe + disable MESSAGING tag
        engine.updateFilter(
            SipDeckFilter(
                categories = setOf(SipDeckCategory.FLIRTY),
                disabledTags = setOf(SipDeckTaskTag.MESSAGING),
                twoPlayerSafeOnly = true,
                adultModeEnabled = true,
                enableHydrationCards = false,
            ),
        )
        val filtered = engine.availableCards(playerCount = 2)
        assertTrue(filtered.isNotEmpty())
        filtered.forEach {
            assertEquals(SipDeckCategory.FLIRTY, it.category)
            assertTrue(it.twoPlayerSafe)
            assertFalse(SipDeckTaskTag.MESSAGING in it.tags)
        }
    }

    @Test
    fun sipDeckTracksVirusesHydrationAndSipCounters() {
        val virusCard = SipDeckCard(
            id = "v_test",
            category = SipDeckCategory.WILD_CARDS,
            emoji = "🦠",
            sips = 2,
            minPlayers = 2,
            twoPlayerSafe = true,
            isVirus = true,
            adultOnly = true,
            tags = setOf(SipDeckTaskTag.SOCIAL),
            en = "{0}, speak in rhyme!",
            de = "{0}, sprich in Reimen!",
        )
        val cureCard = virusCard.copy(id = SipDeckEngine.VIRUS_CURE_ID, isVirus = false, en = "Virus cured!", de = "Virus geheilt!")
        val hydration = PartyDeckRepository.loadHydrationConfig()

        // Step 1: virus is added, hydration disabled
        val engine = SipDeckEngine(listOf(virusCard), hydration, seed = 7L, hydrationProbabilityOverride = 0.0)
        engine.updateFilter(SipDeckFilter(adultModeEnabled = true))
        val drawn = engine.drawNext(players.take(2))
        assertNotNull(drawn)
        assertEquals(1, engine.state.activeViruses.size)
        assertFalse(drawn!!.en.contains("{0}"))
        engine.completeCard(skipped = false)
        assertEquals(2, engine.state.playerSips.values.sum())

        // Step 2: virus cure card clears activeViruses regardless of draw order
        val cureEngine = SipDeckEngine(listOf(virusCard, cureCard), hydration, seed = 1L, hydrationProbabilityOverride = 0.0)
        cureEngine.updateFilter(SipDeckFilter(adultModeEnabled = true))
        val firstDraw = cureEngine.drawNext(players.take(2))!!
        if (firstDraw.id == virusCard.id) {
            assertEquals(1, cureEngine.state.activeViruses.size)
            assertEquals(SipDeckEngine.VIRUS_CURE_ID, cureEngine.drawNext(players.take(2))!!.id)
        } else {
            assertEquals(virusCard.id, cureEngine.drawNext(players.take(2))!!.id)
            assertEquals(1, cureEngine.state.activeViruses.size)
            assertEquals(SipDeckEngine.VIRUS_CURE_ID, cureEngine.drawNext(players.take(2))!!.id)
        }
        assertTrue(cureEngine.state.activeViruses.isEmpty())

        // Step 3: hydration card inserts after non-hydration card and never back-to-back
        val hydroEngine = SipDeckEngine(listOf(virusCard), hydration, seed = 9L, hydrationProbabilityOverride = 1.0)
        hydroEngine.updateFilter(SipDeckFilter(adultModeEnabled = true))
        val first = hydroEngine.drawNext(players.take(2))!!
        val second = hydroEngine.drawNext(players.take(2))!!
        val third = hydroEngine.drawNext(players.take(2))!!
        assertFalse(first.isHydration)
        assertTrue(second.isHydration)
        assertFalse(third.isHydration)
    }

    @Test
    fun sipDeckIntensityScalesSipsCorrectly() {
        assertEquals(1, DrinkIntensity.CHILL.calculateSips(1))
        assertEquals(2, DrinkIntensity.CHILL.calculateSips(4))
        assertEquals(3, DrinkIntensity.NORMAL.calculateSips(3))
        assertEquals(6, DrinkIntensity.EXTREME.calculateSips(3))
        assertEquals(0, DrinkIntensity.EXTREME.calculateSips(0))
        assertEquals(6, DrinkIntensity.CUSTOM.calculateSips(4, customMultiplier = 1.5))
    }

    @Test
    fun deterministicDrawAndUndoWorkAcrossAllEngines() {
        val sipA = SipDeckEngine(seed = 999L, hydrationProbabilityOverride = 0.0).apply {
            updateFilter(SipDeckFilter(adultModeEnabled = true))
        }
        val sipB = SipDeckEngine(seed = 999L, hydrationProbabilityOverride = 0.0).apply {
            updateFilter(SipDeckFilter(adultModeEnabled = true))
        }
        val seqA = List(5) { sipA.drawNext(players)!!.id }
        val seqB = List(5) { sipB.drawNext(players)!!.id }
        assertEquals(seqA, seqB)
        assertTrue(sipA.state.canUndo)
        assertTrue(sipA.undo())
        assertEquals(4, sipA.state.playedCards.size)
        assertEquals(seqA[3], sipA.state.currentCard?.id)

        val btA = BuzzTapEngine(seed = 42L).apply { configure(adultModeEnabled = true) }
        val btB = BuzzTapEngine(seed = 42L).apply { configure(adultModeEnabled = true) }
        assertEquals(btA.drawNext(players)?.id, btB.drawNext(players)?.id)
        assertTrue(btA.undo())
        assertNull(btA.state.currentCard)

        val wq = WayQuestEngine(seed = 55L)
        wq.setCategories(setOf(WayQuestCategory.ROAD_CHALLENGES))
        val wqCard = wq.drawNext(players)
        assertNotNull(wqCard)
        assertEquals(WayQuestCategory.ROAD_CHALLENGES, wqCard!!.category)
        wq.recordWinner("p1", 2)
        assertEquals(2, wq.state.scores["p1"])
        assertTrue(wq.undo())
        assertEquals(0, wq.state.scores["p1"] ?: 0)

        val fq = FactQuestEngine(seed = 77L)
        fq.setCategories(setOf(FactQuestCategory.DUMB_WAYS_TO_DIE))
        val f1 = fq.drawNext()!!
        val f2 = fq.drawNext()!!
        assertEquals(FactQuestCategory.DUMB_WAYS_TO_DIE, f1.category)
        assertNotEquals(f1.id, f2.id)
        assertTrue(fq.undo())
        assertEquals(f1.id, fq.state.currentCard?.id)
    }
}
