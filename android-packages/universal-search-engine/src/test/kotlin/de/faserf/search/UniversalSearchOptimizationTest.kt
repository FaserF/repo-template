// SPDX-License-Identifier: MIT
package de.faserf.search

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalSearchOptimizationTest {

    private fun appItem(id: String, title: String, score: Double = 80.0) = UniversalSearchItem(
        id = id,
        kind = SearchResultKind.APP,
        scope = SearchScope.APPS,
        title = title,
        baseScore = score,
    )

    private fun fakeProvider(
        id: String,
        scope: SearchScope,
        items: List<UniversalSearchItem>,
        isAsync: Boolean = false,
    ) = object : UniversalSearchProvider {
        override val id: String = id
        override val scope: SearchScope = scope
        override val isAsync: Boolean = isAsync
        override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> = items
    }

    @Test
    fun shortQueryOneOrTwoCharsShowsAppsOnly() = runBlocking {
        val personalizer = UniversalSearchPersonalizer(clockMs = { 1_000_000L })
        val engine = UniversalSearchEngine(
            providers = listOf(
                fakeProvider("apps", SearchScope.APPS, listOf(appItem("app:yt", "YouTube", 95.0))),
                fakeProvider("ha", SearchScope.SMART_HOME, listOf(UniversalSearchItem("ha:light.y", SearchResultKind.HA_DEVICE, SearchScope.SMART_HOME, "Yard Light", baseScore = 90.0))),
                fakeProvider("async_media", SearchScope.MEDIA, listOf(UniversalSearchItem("m:1", SearchResultKind.MEDIA_ITEM, SearchScope.MEDIA, "Yellowstone", baseScore = 99.0)), isAsync = true),
            ),
            personalizer = personalizer,
            asyncDebounceMs = 0L,
        )

        val states = engine.searchStream("yt").toList()
        assertEquals(1, states.size)
        assertTrue(states.first().isAppOnlyMode)
        assertFalse(states.first().isLoadingLive)
        val allIds = (listOfNotNull(states.first().topHit) + states.first().sections.flatMap { it.items }).map { it.id }
        assertEquals(listOf("app:yt"), allIds)
    }

    @Test
    fun mathAndSlashBypassShortQueryAppOnly() = runBlocking {
        val personalizer = UniversalSearchPersonalizer(clockMs = { 1_000_000L })
        val calcItem = UniversalSearchItem("calc:2+2", SearchResultKind.CALCULATOR_CONVERTER, SearchScope.SYSTEM, "4", baseScore = 130.0)
        val haItem = UniversalSearchItem("ha:light.1", SearchResultKind.HA_DEVICE, SearchScope.SMART_HOME, "Desk Lamp", baseScore = 95.0)
        val engine = UniversalSearchEngine(
            providers = listOf(
                fakeProvider("apps", SearchScope.APPS, listOf(appItem("app:a", "Alpha"))),
                fakeProvider("sys", SearchScope.SYSTEM, listOf(calcItem)),
                fakeProvider("ha", SearchScope.SMART_HOME, listOf(haItem)),
            ),
            personalizer = personalizer,
            asyncDebounceMs = 0L,
        )

        assertTrue(SmartCalculatorAndConverter.looksLikeMathExpression("2+2"))
        val mathState = engine.searchStream("2+2").toList().last()
        assertEquals("calc:2+2", mathState.topHit?.id)

        val slashState = engine.searchStream("/ha d").toList().last()
        assertFalse(slashState.isAppOnlyMode)
        val ids = (listOfNotNull(slashState.topHit) + slashState.sections.flatMap { it.items }).map { it.id }
        assertTrue("ha:light.1" in ids)
    }

    @Test
    fun deduplicatorPrefersInstalledAppOverStoreDuplicate() {
        val items = listOf(
            UniversalSearchItem("store:play:com.spotify.music", SearchResultKind.STORE_APP, SearchScope.STORE, "Spotify", baseScore = 95.0),
            UniversalSearchItem("app:com.spotify.music", SearchResultKind.APP, SearchScope.APPS, "Spotify", baseScore = 80.0),
            UniversalSearchItem("ha:light.desk", SearchResultKind.HA_DEVICE, SearchScope.SMART_HOME, "Desk Lamp", baseScore = 60.0),
            UniversalSearchItem("ha:light.desk2", SearchResultKind.HA_DEVICE, SearchScope.SMART_HOME, "desk lamp", baseScore = 75.0),
        )
        val deduped = SearchResultDeduplicator.deduplicate(items)
        assertEquals(2, deduped.size)
        assertEquals("app:com.spotify.music", deduped[0].id)
        assertEquals("ha:light.desk2", deduped[1].id)
    }

    @Test
    fun pixelCleanCapsSectionsAndRecordsOverflowAndHiddenSections() = runBlocking {
        val personalizer = UniversalSearchPersonalizer(clockMs = { 1_000_000L })
        val engine = UniversalSearchEngine(
            providers = listOf(
                fakeProvider("apps", SearchScope.APPS, (1..12).map { appItem("app:$it", "App $it", 100.0 - it) }),
                fakeProvider("ha", SearchScope.SMART_HOME, (1..7).map { UniversalSearchItem("ha:$it", SearchResultKind.HA_DEVICE, SearchScope.SMART_HOME, "Light $it", baseScore = 92.0 - it) }),
                fakeProvider("set", SearchScope.SETTINGS, listOf(UniversalSearchItem("set:1", SearchResultKind.LAUNCHER_SETTING, SearchScope.SETTINGS, "Theme", baseScore = 88.0))),
                fakeProvider("scrum", SearchScope.SCRUM, listOf(UniversalSearchItem("sc:1", SearchResultKind.SCRUM_TASK, SearchScope.SCRUM, "Task 1", baseScore = 86.0))),
                fakeProvider("media", SearchScope.MEDIA, listOf(UniversalSearchItem("m:1", SearchResultKind.MEDIA_ITEM, SearchScope.MEDIA, "Movie 1", baseScore = 84.0))),
                fakeProvider("doc", SearchScope.PAPERLESS, listOf(UniversalSearchItem("d:1", SearchResultKind.PAPERLESS_DOC, SearchScope.PAPERLESS, "Invoice", baseScore = 82.0))),
                fakeProvider("noise", SearchScope.FINANCE, listOf(UniversalSearchItem("f:1", SearchResultKind.FINANCE_METRIC, SearchScope.FINANCE, "Noise", baseScore = 15.0))),
            ),
            personalizer = personalizer,
            asyncDebounceMs = 0L,
        )

        val state = engine.searchStream("test").toList().last()
        assertEquals(4, state.sections.size)
        assertTrue(state.hiddenSections.isNotEmpty())
        val haSec = state.sections.firstOrNull { it.scope == SearchScope.SMART_HOME }
        assertNotNull(haSec)
        assertEquals(4, haSec!!.items.size)
        assertEquals(3, haSec.overflowItems.size)
        assertEquals(7, haSec.totalAvailableCount)
        assertTrue((state.sections + state.hiddenSections).none { it.scope == SearchScope.FINANCE })
    }

    @Test
    fun exactShortcutAndSkipDemotionAndWeekendBoost() {
        var now = 1_000_000_000L
        var weekend = false
        val p = UniversalSearchPersonalizer(clockMs = { now }, isWeekendProvider = { weekend })
        val yt = appItem("app:yt", "YouTube", 80.0)
        val ym = appItem("app:ym", "YouTube Music", 80.0)

        p.recordSelection(yt, "yt", hourOfDay = 20)
        p.recordSelection(yt, "yt", hourOfDay = 20)
        val shortcutBoost = p.boostFor(yt, "yt", hourOfDay = 20)
        assertTrue("Expected strong shortcut boost, got $shortcutBoost", shortcutBoost >= 45.0)

        // Repeatedly skip yt for ym on query "music"
        p.recordImpressionSkip(yt.id, ym.id, "music", hourOfDay = 20)
        p.recordImpressionSkip(yt.id, ym.id, "music", hourOfDay = 20)
        p.recordImpressionSkip(yt.id, ym.id, "music", hourOfDay = 20)
        assertTrue(p.boostFor(yt, "music", hourOfDay = 20) < 0.0)

        // Weekday vs weekend affinity
        weekend = true
        p.recordSelection(ym, "chill", hourOfDay = 14)
        p.recordSelection(ym, "chill", hourOfDay = 14)
        val weekendScore = p.zeroQueryScore(ym.id, ym.scope, hourOfDay = 14, isWeekend = true)
        val weekdayScore = p.zeroQueryScore(ym.id, ym.scope, hourOfDay = 14, isWeekend = false)
        assertTrue(weekendScore > weekdayScore)

        // Round-trip JSON keeps new fields
        val copy = UniversalSearchPersonalizer(clockMs = { now }, isWeekendProvider = { weekend })
        copy.importJson(p.exportJson())
        assertTrue(copy.boostFor(yt, "yt", hourOfDay = 20) >= 45.0)
        assertTrue(copy.boostFor(yt, "music", hourOfDay = 20) < 0.0)
    }

    @Test
    fun zeroQueryReturnsPredictedAppsAndRecents() = runBlocking {
        val p = UniversalSearchPersonalizer(clockMs = { 1_000_000L })
        val yt = appItem("app:yt", "YouTube", 50.0)
        val maps = appItem("app:maps", "Maps", 50.0)
        p.recordSelection(maps, "maps", hourOfDay = 10)
        p.recordSelection(maps, "maps", hourOfDay = 10)

        val engine = UniversalSearchEngine(
            providers = emptyList(),
            personalizer = p,
            zeroQueryAppsProvider = { listOf(yt, maps) },
        )
        val state = engine.searchStream("").toList().last()
        assertEquals("app:maps", state.zeroQueryApps.firstOrNull()?.id)
        assertEquals(listOf("maps"), state.recentQueries)
    }

    @Test
    fun directUrlWorldClockAndOfflineInstantFallback() = runBlocking {
        assertEquals("https://github.com", SmartCalculatorAndConverter.parseDirectUrl("github.com"))
        assertEquals("http://localhost:8080/api", SmartCalculatorAndConverter.parseDirectUrl("localhost:8080/api"))
        assertNull(SmartCalculatorAndConverter.parseDirectUrl("hello world"))

        val provider = InstantAnswersProvider(german = false, httpGet = { null })
        assertNotNull(provider.tryLocalInstantAnswer("time in tokyo"))
        assertNotNull(provider.tryLocalInstantAnswer("github.com"))
        assertTrue(provider.search(SubCommandParser.parse("weather berlin")).isEmpty())
    }

    @Test
    fun inAppDeepSearchBuildsTargetUrls() = runBlocking {
        val provider = InAppDeepSearchProvider(
            german = false,
            installedPackagesProvider = { setOf("com.google.android.youtube", "com.spotify.music") },
            onLaunchDeepSearch = { _, _ -> },
        )
        val items = provider.search(SubCommandParser.parse("cats"))
        assertEquals(2, items.size)
        assertEquals(SearchResultKind.IN_APP_SEARCH, items[0].kind)
        assertTrue((items[0].payload as InAppDeepSearchTarget).buildUrl("cats").contains("youtube.com"))
    }

    @Test
    fun pluginRegistryDynamicallyAttachesAndTogglesExtensions() = runBlocking {
        val disabledChanges = mutableListOf<Set<String>>()
        val registry = SearchPluginRegistry(onDisabledChanged = { disabledChanges += it })
        val customTarget = InAppDeepSearchTarget("plex", "Plex", "Plex", "", "https://app.plex.tv/#!/search?query={query}", "media")
        registry.register(
            SearchPluginExtension(
                pluginSlug = "custom-notes",
                displayName = "Custom Notes",
                providers = listOf(fakeProvider("notes_p", SearchScope.PAPERLESS, listOf(UniversalSearchItem("note:1", SearchResultKind.PLUGIN_HIT, SearchScope.PAPERLESS, "Sprint Notes", baseScore = 95.0)))),
                customCommands = listOf(SearchCommandHint("/notes", SearchScope.PAPERLESS, "Search notes", "Notizen suchen")),
                deepSearchTargets = listOf(customTarget),
                synonyms = mapOf("notizblock" to listOf("notes", "memo")),
                priority = 75,
            ),
        )
        val engine = UniversalSearchEngine(
            providers = emptyList(),
            personalizer = UniversalSearchPersonalizer(clockMs = { 1_000_000L }),
            pluginRegistry = registry,
            asyncDebounceMs = 0L,
        )

        val enabledState = engine.searchStream("sprint").toList().last()
        val ids = (listOfNotNull(enabledState.topHit) + enabledState.sections.flatMap { it.items }).map { it.id }
        assertTrue("note:1" in ids)
        assertTrue(registry.activeDeepSearchTargets().any { it.id == "plex" })
        assertTrue("memo" in CusmSearchScorer.expandTokenSynonyms("notizblock"))
        assertTrue(SubCommandParser.matchingHints("/no", registry.activeCommands()).any { it.command == "/notes" })

        registry.setEnabled("custom-notes", false)
        assertTrue("custom-notes" in disabledChanges.last())
        val disabledState = engine.searchStream("sprint").toList().last()
        assertTrue(disabledState.isEmpty)
        assertTrue(registry.activeDeepSearchTargets().isEmpty())
    }
}
