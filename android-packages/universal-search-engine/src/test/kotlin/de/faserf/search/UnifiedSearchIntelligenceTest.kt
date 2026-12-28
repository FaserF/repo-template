// SPDX-License-Identifier: MIT
package de.faserf.search

import de.faserf.ecosystem.ha.HaLiveEntity
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedSearchIntelligenceTest {
    @Test
    fun externalProvidersGatedBelowFourCharsAndAllowedOnExplicitSlash() = runTest {
        var asyncCalls = 0
        val local = object : UniversalSearchProvider {
            override val id = "local"
            override val scope = SearchScope.APPS
            override val isAsync = false
            override suspend fun search(query: ParsedSearchQuery) = listOf(
                UniversalSearchItem("app:home", SearchResultKind.APP, SearchScope.APPS, "Home Assistant", baseScore = 110.0),
            )
        }
        val remote = object : UniversalSearchProvider {
            override val id = "remote"
            override val scope = SearchScope.MEDIA
            override val isAsync = true
            override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
                asyncCalls++
                return listOf(UniversalSearchItem("media:1", SearchResultKind.MEDIA_ITEM, SearchScope.MEDIA, "Home Alone", baseScore = 88.0))
            }
        }
        val engine = UniversalSearchEngine(
            providers = listOf(local, remote),
            personalizer = UniversalSearchPersonalizer(),
            config = UniversalSearchEngineConfig(
                externalMinQueryLength = 4,
                externalDebounceMs = 1L,
                explicitExternalMinQueryLength = 2,
                explicitExternalDebounceMs = 1L,
            ),
        )

        val shortStates = engine.searchStream("hom").toList()
        assertEquals(1, shortStates.size)
        assertFalse(shortStates[0].isLoadingLive)
        assertEquals(0, asyncCalls)

        val fourStates = engine.searchStream("home").toList()
        assertEquals(2, fourStates.size)
        assertTrue(fourStates[0].isLoadingLive)
        assertFalse(fourStates[1].isLoadingLive)
        assertEquals(1, asyncCalls)

        val explicitStates = engine.searchStream("/med ho").toList()
        assertEquals(2, explicitStates.size)
        assertEquals(2, asyncCalls)
    }

    @Test
    fun haNoiseFilterStrictlyBlocksHiddenDisabledConfigDiagnosticAndInfisical() {
        val entities = listOf(
            HaLiveEntity("light.living_room", "light", "Wohnzimmer Decke", "on", "80%", areaName = "Wohnzimmer"),
            HaLiveEntity("switch.infisical_prod_homeassistant", "switch", "Infisical (prod:/homeassistant)", "on", "ON"),
            HaLiveEntity("light.hidden_led", "light", "Hidden LED", "on", "ON", hiddenBy = "user"),
            HaLiveEntity("switch.diag_wifi", "switch", "Diagnostic WiFi", "on", "ON", entityCategory = "diagnostic"),
            HaLiveEntity("switch.cfg_mode", "switch", "Config Mode", "on", "ON", entityCategory = "config"),
            HaLiveEntity("scene.movie_night", "scene", "Kinoabend", "scening", "READY"),
        )
        val filtered = HaEntityNoiseFilter.filterSearchable(entities)
        val ids = filtered.map { it.entityId }.toSet()
        assertTrue("light.living_room" in ids)
        assertTrue("scene.movie_night" in ids)
        assertFalse("switch.infisical_prod_homeassistant" in ids)
        assertFalse("light.hidden_led" in ids)
        assertFalse("switch.diag_wifi" in ids)
        assertFalse("switch.cfg_mode" in ids)
    }

    @Test
    fun mediaIntelligenceRanksMoviesAboveEpisodesAndBuildsCleanAuthenticatedPosters() {
        val movieScore = MediaSearchIntelligence.rankMediaHitScore("home", "Home", mediaType = "Movie")
        val episodeScore = MediaSearchIntelligence.rankMediaHitScore("home", "Home", mediaType = "Episode", seriesName = "Echoes")
        assertTrue("Expected movie ($movieScore) > episode ($episodeScore)", movieScore > episodeScore)

        val cleanSub = MediaSearchIntelligence.formatCleanMediaSubtitle(
            providerLabel = "Cinema",
            badge = "EPISODE",
            seriesName = "Echoes",
            mediaType = "Episode",
            year = 2022,
            rawSubtitle = "Cinema · Echoes · Episode · 2022",
        )
        assertFalse(cleanSub.contains("Cinema", ignoreCase = true))
        assertTrue(cleanSub.contains("Echoes"))
        assertTrue(cleanSub.contains("2022"))

        val url = MediaSearchIntelligence.resolveAuthenticatedImageUrl(
            primaryUrl = "https://example.test/ep.jpg",
            seriesPrimaryUrl = "https://example.test/series.jpg",
            mediaType = "Episode",
            apiKey = "tok123",
        )
        assertNotNull(url)
        assertTrue(url!!.contains("series.jpg"))
        assertTrue(url.contains("api_key=tok123"))
    }

    @Test
    fun queryIntentRouterSeparatesShortFreshHomeAndComplexQueries() {
        val hidden = QueryIntentRouter.recommend("hom", "hom")
        assertFalse(hidden.showBar)

        val shortLookup = QueryIntentRouter.recommend("spotify", "spotify")
        assertTrue(shortLookup.showBar)
        assertFalse(SearchActionKind.GEMINI in shortLookup.allActions)
        assertTrue(SearchActionKind.GOOGLE_AI in shortLookup.allActions)

        val fresh = QueryIntentRouter.recommend("wetter münchen heute", "wetter münchen heute")
        assertEquals(SearchActionKind.GOOGLE_WEB, fresh.primary)
        assertFalse(SearchActionKind.GEMINI in fresh.allActions)

        val homeCmd = QueryIntentRouter.recommend("schalte licht im wohnzimmer an", "schalte licht im wohnzimmer an")
        assertEquals(SearchActionKind.HA_ASSIST, homeCmd.primary)

        val complex = QueryIntentRouter.recommend(
            "vergleiche die vor und nachteile von kotlin multiplatform und flutter",
            "vergleiche die vor und nachteile von kotlin multiplatform und flutter",
        )
        assertEquals(SearchActionKind.GEMINI, complex.primary)
        assertTrue(SearchActionKind.HERMES_CHAT in complex.allActions)
    }

    @Test
    fun contextClassifierAndPersonalizerMergeCrdtProfile() {
        assertEquals(UserContextMode.VACATION, UserContextClassifier.classify(UserContextSignals(isRoaming = true)))
        assertEquals(UserContextMode.CAR, UserContextClassifier.classify(UserContextSignals(connectedBtNames = setOf("VW Android Auto"))))
        assertEquals(UserContextMode.HOME, UserContextClassifier.classify(UserContextSignals(wifiSsid = "HomeWifi", homeWifiSsids = setOf("HomeWifi"))))
        assertEquals(UserContextMode.TRANSIT, UserContextClassifier.classify(UserContextSignals(isHeadphonesConnected = true)))

        val p1 = UniversalSearchPersonalizer(clockMs = { 1_700_000_000_000L })
        val item = UniversalSearchItem("app:transit", SearchResultKind.APP, SearchScope.APPS, "DB Navigator", baseScore = 80.0)
        p1.recordSelection(item, "db nav", hourOfDay = 8, contextMode = UserContextMode.TRANSIT)
        val p2 = UniversalSearchPersonalizer(clockMs = { 1_700_000_000_000L })
        assertTrue(p2.mergeRemoteProfileJson(p1.exportJson()))
        assertTrue(p2.boostFor(item, "db nav", 8, UserContextMode.TRANSIT) > p2.boostFor(item, "db nav", 8, UserContextMode.HOME))
        assertNull(QueryIntentRouter.refineWithModelHint(hidden, "GEMINI").takeIf { it.showBar })
    }

    private val hidden = QueryIntentRouter.recommend("ab", "ab")
}
