// SPDX-License-Identifier: MIT
package de.faserf.search

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Two-phase streaming Universal Search orchestrator:
 * - Phase A (0ms): instant local providers (Apps, Settings, HA Devices/Scenes/Areas, Integrations, System, Calc, Contacts)
 * - Phase B (debounced): async network providers (Scrum, Hermes, Wiki, Paperless, Finance, Media, Music, Store, Google, AI)
 * Enforces strict 4+ char / 280ms debounce for general external search (2+ chars / 200ms on explicit slash commands).
 */
class UniversalSearchEngine(
    private val providers: List<UniversalSearchProvider>,
    private val personalizer: UniversalSearchPersonalizer,
    private val germanLabels: Boolean = true,
    private val asyncDebounceMs: Long = 280L,
    private val asyncTimeoutMs: Long = 2_400L,
    private val hourProvider: () -> Int = { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) },
    private val contextModeProvider: () -> UserContextMode = { UserContextMode.HOME },
    val config: UniversalSearchEngineConfig = UniversalSearchEngineConfig(
        externalDebounceMs = asyncDebounceMs,
        asyncTimeoutMs = asyncTimeoutMs,
    ),
    private val zeroQueryAppsProvider: (suspend () -> List<UniversalSearchItem>)? = null,
    private val isWeekendProvider: () -> Boolean = {
        val dow = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK)
        dow == java.util.Calendar.SATURDAY || dow == java.util.Calendar.SUNDAY
    },
    val pluginRegistry: SearchPluginRegistry? = null,
) {
    fun shouldRunExternal(parsed: ParsedSearchQuery, provider: UniversalSearchProvider? = null): Boolean {
        val len = parsed.cleanQuery.trim().length
        if (parsed.isExplicitCommand) {
            if (len == 0 && provider?.supportsEmptyExplicitCommand == true) return true
            return len >= config.explicitExternalMinQueryLength
        }
        return len >= config.externalMinQueryLength
    }

    fun searchStream(
        rawQuery: String,
        chipScope: SearchScope = SearchScope.ALL,
    ): Flow<UniversalSearchState> = flow {
        val parsed = SubCommandParser.parse(rawQuery, chipScope)
        val hour = hourProvider()
        val isWeekend = isWeekendProvider()
        val contextMode = pluginRegistry?.resolvePluginContext() ?: contextModeProvider()

        if (parsed.showCommandPalette || (parsed.cleanQuery.isEmpty() && !parsed.isExplicitCommand)) {
            val recents = personalizer.recentQueries().take(config.zeroQueryMaxRecents)
            val predictedApps = if (chipScope == SearchScope.ALL && !parsed.showCommandPalette && zeroQueryAppsProvider != null) {
                runCatching { zeroQueryAppsProvider.invoke() }
                    .getOrDefault(emptyList())
                    .sortedByDescending { item ->
                        personalizer.zeroQueryScore(item.id, item.scope, hour, isWeekend, contextMode) + (item.baseScore * 0.1)
                    }
                    .take(config.zeroQueryMaxApps)
            } else {
                emptyList()
            }
            emit(
                UniversalSearchState(
                    parsed = parsed,
                    zeroQueryApps = predictedApps,
                    recentQueries = recents,
                ),
            )
            return@flow
        }

        val cleanLen = parsed.cleanQuery.trim().length
        val isShortAppOnly = !parsed.isExplicitCommand &&
            parsed.scope == SearchScope.ALL &&
            cleanLen in 1..config.appOnlyMaxQueryLength
        val allowMathBypass = SmartCalculatorAndConverter.looksLikeMathExpression(parsed.cleanQuery)

        val allProviders = if (pluginRegistry == null) {
            providers
        } else {
            (providers + pluginRegistry.activeProviders()).distinctBy { it.id }
        }
        val matchingProviders = allProviders.filter { provider ->
            if (isShortAppOnly) {
                provider.scope == SearchScope.APPS || (allowMathBypass && provider.scope == SearchScope.SYSTEM)
            } else {
                parsed.scope == SearchScope.ALL || provider.scope == parsed.scope
            }
        }
        val localProviders = matchingProviders.filter { !it.isAsync }
        val eligibleAsyncProviders = if (isShortAppOnly) {
            emptyList()
        } else {
            matchingProviders.filter { it.isAsync && shouldRunExternal(parsed, it) }
        }

        // Phase A: Instant local hits (no loading spinner when no external provider is eligible!)
        val localItems = collectFrom(localProviders, parsed)
        emit(
            buildRankedState(
                parsed = parsed,
                items = localItems,
                hour = hour,
                isLoadingLive = eligibleAsyncProviders.isNotEmpty(),
                isAppOnlyMode = isShortAppOnly,
            ),
        )

        if (eligibleAsyncProviders.isEmpty()) {
            return@flow
        }

        // Phase B: Debounced parallel async hits (keeps local results visible while loading!)
        val debounceMs = if (parsed.isExplicitCommand) {
            config.explicitExternalDebounceMs
        } else {
            config.externalDebounceMs
        }
        if (debounceMs > 0L) delay(debounceMs)
        val asyncItems = collectFrom(eligibleAsyncProviders, parsed, timeoutMs = config.asyncTimeoutMs)
        val merged = (localItems + asyncItems).distinctBy { it.id }
        val aiAnswer = merged.firstOrNull { it.kind == SearchResultKind.AI_ANSWER }?.subtitle
        emit(
            buildRankedState(
                parsed = parsed,
                items = merged.filter { it.kind != SearchResultKind.AI_ANSWER },
                hour = hour,
                isLoadingLive = false,
                aiInlineAnswer = aiAnswer,
                isAppOnlyMode = isShortAppOnly,
            ),
        )
    }

    private suspend fun collectFrom(
        list: List<UniversalSearchProvider>,
        parsed: ParsedSearchQuery,
        timeoutMs: Long? = null,
    ): List<UniversalSearchItem> = coroutineScope {
        if (list.isEmpty()) return@coroutineScope emptyList()
        val deferred = list.map { provider ->
            async {
                try {
                    val run: suspend () -> List<UniversalSearchItem> = { provider.search(parsed) }
                    if (timeoutMs != null) withTimeoutOrNull(timeoutMs) { run() }.orEmpty() else run()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (err: Exception) {
                    System.err.println("UniversalSearch: Provider ${provider.id} failed: ${err.message}")
                    emptyList()
                }
            }
        }
        deferred.flatMap { it.await() }
    }

    internal fun buildRankedState(
        parsed: ParsedSearchQuery,
        items: List<UniversalSearchItem>,
        hour: Int,
        isLoadingLive: Boolean,
        aiInlineAnswer: String? = null,
        isAppOnlyMode: Boolean = false,
    ): UniversalSearchState {
        if (items.isEmpty()) {
            return UniversalSearchState(
                parsed = parsed,
                isLoadingLive = isLoadingLive,
                aiInlineAnswer = aiInlineAnswer,
                isAppOnlyMode = isAppOnlyMode,
            )
        }
        val contextMode = pluginRegistry?.resolvePluginContext() ?: contextModeProvider()
        val deduped = SearchResultDeduplicator.deduplicate(items)
        val scoredAll = deduped.map { item ->
            val boost = personalizer.boostFor(item, parsed.cleanQuery, hour, contextMode)
            item to (item.baseScore + boost)
        }.sortedByDescending { it.second }

        val allowMathBypass = SmartCalculatorAndConverter.looksLikeMathExpression(parsed.cleanQuery)
        val scored = scoredAll.filter { (item, score) ->
            when {
                isAppOnlyMode && allowMathBypass ->
                    item.scope == SearchScope.APPS || item.kind == SearchResultKind.CALCULATOR_CONVERTER
                isAppOnlyMode -> item.scope == SearchScope.APPS
                parsed.isExplicitCommand -> true
                item.kind in ALWAYS_VISIBLE_KINDS -> true
                else -> score >= config.minAbsoluteScoreFloor
            }
        }
        if (scored.isEmpty()) {
            return UniversalSearchState(
                parsed = parsed,
                isLoadingLive = isLoadingLive,
                aiInlineAnswer = aiInlineAnswer,
                isAppOnlyMode = isAppOnlyMode,
            )
        }

        val best = scored.first()
        val isSynthetic = best.first.id.startsWith("music:spotify:") ||
            best.first.id.startsWith("music:ytm:") ||
            best.first.id.startsWith("store:play:") ||
            best.first.kind == SearchResultKind.IN_APP_SEARCH
        val promoteTopHit = !isSynthetic && (
            best.second >= config.topHitThreshold ||
                best.first.kind in HERO_KINDS ||
                (parsed.isExplicitCommand && best.second >= config.explicitTopHitThreshold)
            )

        val topHit = if (promoteTopHit) best.first else null
        val rawRemaining = if (topHit != null) scored.drop(1) else scored

        val filteredRemaining = if (!parsed.isExplicitCommand && best.second >= config.relativeScoreCutoffAnchor) {
            val cutoff = best.second * config.relativeScoreCutoffRatio
            rawRemaining.filter { (item, score) ->
                item.kind in ALWAYS_VISIBLE_KINDS ||
                    item.kind == SearchResultKind.APP ||
                    item.kind == SearchResultKind.IN_APP_SEARCH ||
                    item.kind == SearchResultKind.GOOGLE_SUGGESTION ||
                    score >= cutoff
            }
        } else {
            rawRemaining
        }

        val allSections = filteredRemaining
            .groupBy { it.first.scope }
            .map { (scope, entries) ->
                val maxItemScore = entries.maxOf { it.second }
                val secScore = maxItemScore + personalizer.sectionAffinity(scope, hour, contextMode) + sectionBaseWeight(scope)
                val cap = limitForScope(scope, parsed.isExplicitCommand)
                val allItems = entries.map { it.first }
                SearchSectionGroup(
                    scope = scope,
                    title = sectionTitle(scope, germanLabels),
                    items = allItems.take(cap),
                    sectionScore = secScore,
                    totalAvailableCount = allItems.size,
                    overflowItems = allItems.drop(cap),
                )
            }
            .sortedByDescending { it.sectionScore }

        val visibleSections = if (parsed.isExplicitCommand || parsed.scope != SearchScope.ALL) {
            allSections
        } else {
            allSections.take(config.maxVisibleSections)
        }
        val hiddenSections = if (parsed.isExplicitCommand || parsed.scope != SearchScope.ALL) {
            emptyList()
        } else {
            allSections.drop(config.maxVisibleSections)
        }

        return UniversalSearchState(
            parsed = parsed,
            topHit = topHit,
            sections = visibleSections,
            hiddenSections = hiddenSections,
            isAppOnlyMode = isAppOnlyMode,
            isLoadingLive = isLoadingLive,
            aiInlineAnswer = aiInlineAnswer,
        )
    }

    private fun limitForScope(scope: SearchScope, explicit: Boolean): Int =
        if (explicit) config.explicitSectionCap else when (scope) {
            SearchScope.APPS -> config.appsSectionCap
            else -> config.defaultSectionCap
        }

    private fun sectionBaseWeight(scope: SearchScope): Double = when (scope) {
        SearchScope.APPS -> 14.0
        SearchScope.SMART_HOME -> 11.0
        SearchScope.SCRUM -> 9.5
        SearchScope.HERMES -> 9.0
        SearchScope.SYSTEM -> 9.0
        SearchScope.INTEGRATIONS -> 8.5
        SearchScope.SETTINGS -> 8.0
        SearchScope.MEDIA -> 7.5
        SearchScope.MUSIC -> 7.0
        SearchScope.FINANCE, SearchScope.PAPERLESS -> 7.0
        SearchScope.FILES -> 6.5
        SearchScope.PEOPLE -> 5.0
        SearchScope.STORE -> 4.0
        SearchScope.GOOGLE -> 2.0
        else -> 1.0
    }

    private fun sectionTitle(scope: SearchScope, german: Boolean): String = when (scope) {
        SearchScope.APPS -> "Apps"
        SearchScope.SMART_HOME -> "Smart Home"
        SearchScope.SCRUM -> if (german) "Scrum Board" else "Scrum Board"
        SearchScope.HERMES -> if (german) "Hermes & Wiki" else "Hermes & Wiki"
        SearchScope.INTEGRATIONS -> if (german) "Integrationen" else "Integrations"
        SearchScope.SETTINGS -> if (german) "Launcher-Einstellungen" else "Launcher Settings"
        SearchScope.FINANCE -> if (german) "Finanzen & Rechnungen" else "Finance & Bills"
        SearchScope.PAPERLESS -> if (german) "Paperless-Dokumente" else "Paperless Docs"
        SearchScope.MUSIC -> if (german) "Musik Hub" else "Music Hub"
        SearchScope.MEDIA -> if (german) "Medien & Jellyfin" else "Media & Jellyfin"
        SearchScope.STORE -> if (german) "Play Store & Aurora" else "Play Store & Aurora"
        SearchScope.FILES -> if (german) "Dateien & Downloads" else "Files & Downloads"
        SearchScope.SYSTEM -> if (german) "System & Schnellaktionen" else "System & Quick Actions"
        SearchScope.PEOPLE -> if (german) "Kontakte & Shortcuts" else "People & Shortcuts"
        SearchScope.GOOGLE -> "Google"
        SearchScope.AI -> if (german) "KI-Antwort" else "AI Answer"
        SearchScope.ALL -> if (german) "Ergebnisse" else "Results"
    }

    companion object {
        const val TOP_HIT_THRESHOLD = 116.0
        const val EXPLICIT_TOP_HIT_THRESHOLD = 80.0
        private val HERO_KINDS = setOf(
            SearchResultKind.CALCULATOR_CONVERTER,
            SearchResultKind.INSTANT_ANSWER,
            SearchResultKind.DIRECT_URL,
        )
        private val ALWAYS_VISIBLE_KINDS = setOf(
            SearchResultKind.CALCULATOR_CONVERTER,
            SearchResultKind.INSTANT_ANSWER,
            SearchResultKind.DIRECT_URL,
        )
    }
}
