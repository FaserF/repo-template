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
 * - Phase A (0ms): instant local providers (Apps, Settings, HA Devices, System, Calc, Contacts)
 * - Phase B (debounced): async network providers (Paperless, Finance, Media, Music, Store, Google, Plugins, AI)
 * Applies [UniversalSearchPersonalizer] boosts to promote a single Top Hit and dynamically
 * rank both items and section order.
 */
class UniversalSearchEngine(
    private val providers: List<UniversalSearchProvider>,
    private val personalizer: UniversalSearchPersonalizer,
    private val germanLabels: Boolean = true,
    private val asyncDebounceMs: Long = 140L,
    private val asyncTimeoutMs: Long = 2_400L,
    private val hourProvider: () -> Int = { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) },
) {
    fun searchStream(
        rawQuery: String,
        chipScope: SearchScope = SearchScope.ALL,
    ): Flow<UniversalSearchState> = flow {
        val parsed = SubCommandParser.parse(rawQuery, chipScope)
        if (parsed.showCommandPalette || (parsed.cleanQuery.isEmpty() && !parsed.isExplicitCommand)) {
            emit(UniversalSearchState(parsed = parsed))
            return@flow
        }

        val matchingProviders = providers.filter { provider ->
            parsed.scope == SearchScope.ALL || provider.scope == parsed.scope
        }
        val localProviders = matchingProviders.filter { !it.isAsync }
        val asyncProviders = matchingProviders.filter { it.isAsync }
        val hour = hourProvider()

        // Phase A: Instant local hits
        val localItems = collectFrom(localProviders, parsed)
        emit(
            buildRankedState(
                parsed = parsed,
                items = localItems,
                hour = hour,
                isLoadingLive = asyncProviders.isNotEmpty() && (parsed.cleanQuery.length >= 2 || parsed.isExplicitCommand),
            ),
        )

        if (asyncProviders.isEmpty() || (parsed.cleanQuery.length < 2 && !parsed.isExplicitCommand)) {
            return@flow
        }

        // Phase B: Debounced parallel async hits (keeps local results visible while loading!)
        delay(asyncDebounceMs)
        val asyncItems = collectFrom(asyncProviders, parsed, timeoutMs = asyncTimeoutMs)
        val merged = (localItems + asyncItems).distinctBy { it.id }
        val aiAnswer = merged.firstOrNull { it.kind == SearchResultKind.AI_ANSWER }?.subtitle
        emit(
            buildRankedState(
                parsed = parsed,
                items = merged.filter { it.kind != SearchResultKind.AI_ANSWER },
                hour = hour,
                isLoadingLive = false,
                aiInlineAnswer = aiAnswer,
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
                    de.faserf.ecosystem.logging.FaserfLogger.w("UniversalSearch", "Provider ${provider.id} failed: ${err.message}", err)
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
    ): UniversalSearchState {
        if (items.isEmpty()) {
            return UniversalSearchState(parsed = parsed, isLoadingLive = isLoadingLive, aiInlineAnswer = aiInlineAnswer)
        }
        val scored = items.map { item ->
            val boost = personalizer.boostFor(item, parsed.cleanQuery, hour)
            item to (item.baseScore + boost)
        }.sortedByDescending { it.second }

        val best = scored.first()
        val promoteTopHit = best.second >= TOP_HIT_THRESHOLD ||
            (parsed.isExplicitCommand && scored.size >= 1 && best.second >= 60.0) ||
            best.first.kind == SearchResultKind.CALCULATOR_CONVERTER

        val topHit = if (promoteTopHit) best.first else null
        val remaining = if (topHit != null) scored.drop(1) else scored

        val sections = remaining
            .groupBy { it.first.scope }
            .map { (scope, entries) ->
                val maxItemScore = entries.maxOf { it.second }
                val secScore = maxItemScore + personalizer.sectionAffinity(scope, hour) + sectionBaseWeight(scope)
                SearchSectionGroup(
                    scope = scope,
                    title = sectionTitle(scope, germanLabels),
                    items = entries.map { it.first }.take(limitForScope(scope, parsed.isExplicitCommand)),
                    sectionScore = secScore,
                )
            }
            .sortedByDescending { it.sectionScore }

        return UniversalSearchState(
            parsed = parsed,
            topHit = topHit,
            sections = sections,
            isLoadingLive = isLoadingLive,
            aiInlineAnswer = aiInlineAnswer,
        )
    }

    private fun limitForScope(scope: SearchScope, explicit: Boolean): Int =
        if (explicit) 20 else when (scope) {
            SearchScope.APPS -> 12
            SearchScope.SMART_HOME -> 8
            SearchScope.SETTINGS -> 6
            SearchScope.FINANCE, SearchScope.PAPERLESS, SearchScope.MUSIC, SearchScope.MEDIA, SearchScope.STORE -> 6
            else -> 5
        }

    private fun sectionBaseWeight(scope: SearchScope): Double = when (scope) {
        SearchScope.APPS -> 12.0
        SearchScope.SMART_HOME -> 11.0
        SearchScope.SYSTEM -> 9.0
        SearchScope.SETTINGS -> 8.0
        SearchScope.FINANCE, SearchScope.PAPERLESS -> 7.0
        SearchScope.MUSIC, SearchScope.MEDIA -> 6.0
        SearchScope.PEOPLE -> 5.0
        SearchScope.STORE -> 4.0
        SearchScope.GOOGLE -> 2.0
        else -> 1.0
    }

    private fun sectionTitle(scope: SearchScope, german: Boolean): String = when (scope) {
        SearchScope.APPS -> if (german) "Apps" else "Apps"
        SearchScope.SMART_HOME -> "Smart Home"
        SearchScope.SETTINGS -> if (german) "Launcher-Einstellungen" else "Launcher Settings"
        SearchScope.FINANCE -> if (german) "Finanzen & Rechnungen" else "Finance & Bills"
        SearchScope.PAPERLESS -> if (german) "Paperless-Dokumente" else "Paperless Docs"
        SearchScope.MUSIC -> if (german) "Musik Hub" else "Music Hub"
        SearchScope.MEDIA -> if (german) "Media Hub · Jellyfin & Seerr" else "Media Hub · Jellyfin & Seerr"
        SearchScope.STORE -> if (german) "Play Store & Aurora" else "Play Store & Aurora"
        SearchScope.SYSTEM -> if (german) "System & Schnellaktionen" else "System & Quick Actions"
        SearchScope.PEOPLE -> if (german) "Kontakte & Shortcuts" else "People & Shortcuts"
        SearchScope.GOOGLE -> "Google"
        SearchScope.AI -> if (german) "KI-Antwort" else "AI Answer"
        SearchScope.ALL -> if (german) "Ergebnisse" else "Results"
    }

    companion object {
        const val TOP_HIT_THRESHOLD = 112.0
    }
}
