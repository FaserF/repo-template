package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartMusicRecommendationEngineSalvageTest {

    @Test
    fun `salvages complete track objects from truncated OmniRoute JSON`() {
        val truncated = """
            <think>Thinking about upbeat tracks</think>
            {"shelves":[{"id":"for_you","title":"For You","items":[
              {"id":"1","title":"Midnight City","artist":"M83","album":"Hurry Up","reason":"Synth energy","mood":"Evening"},
              {"id":"2","title":"Nightcall","artist":"Kavinsky","album":"OutRun","reason":"Iconic drive","mood":"Night"},
              {"id":"3","title":"Resonance","artist":"HOME","album":"Odyssey","reason":"Chill wave","mood":"Focus"},
              {"id":"4","title":"Broken Half","artist":"Trunc
        """.trimIndent()

        val discovery = SmartMusicRecommendationEngine.parseOmniRouteJson(truncated, "Evening Chill", 20)
        assertNotNull("Expected truncated JSON salvage to produce shelves", discovery)
        val total = discovery!!.shelves.sumOf { it.items.size }
        assertTrue("Expected at least 3 salvaged items, got $total", total >= 3)
        assertEquals("Midnight City", discovery.hero?.title)
        assertEquals("omniroute", discovery.source)
    }

    @Test
    fun `salvages playlist items from truncated playlist response`() {
        val truncated = """
            {"title":"Late Night","items":[
              {"title":"Sunset","artist":"The Midnight"},
              {"title":"Vampires","artist":"The Midnight"},
              {"title":"Incomplete","art
        """.trimIndent()

        val shelf = SmartMusicRecommendationEngine.parseOmniRoutePlaylistJson(truncated, "Night", 10)
        assertNotNull(shelf)
        assertEquals(2, shelf!!.items.size)
        assertEquals("Sunset", shelf.items[0].title)
    }
}
