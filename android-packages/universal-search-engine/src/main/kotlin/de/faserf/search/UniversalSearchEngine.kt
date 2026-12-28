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
        if (parsed.showCommandPalette || (parsed.cleanQuery.isEmpty() && !parsed.isExplicitCommand)) {
            emit(UniversalSearchState(parsed = parsed))
            return@flow
        }

        val matchingProviders = providers.filter { provider ->
            parsed.scope == SearchScope.ALL || provider.scope == parsed.scope
        }
        val localProviders = matchingProviders.filter { !it.isAsync }
        val eligibleAsyncProviders = matchingProviders.filter { it.isAsync && shouldRunExternal(parsed, it) }
        val hour = hourProvider()

        // Phase A: Instant local hits (no loading spinner when no external provider is eligible!)
        val localItems = collectFrom(localProviders, parsed)
        emit(
            buildRankedState(
                parsed = parsed,
                items = localItems,
                hour = hour,
                isLoadingLive = eligibleAsyncProviders.isNotEmpty(),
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
    ): UniversalSearchState {
        if (items.isEmpty()) {
            return UniversalSearchState(parsed = parsed, isLoadingLive = isLoadingLive, aiInlineAnswer = aiInlineAnswer)
        }
        val contextMode = contextModeProvider()
        val scored = items.map { item ->
            val boost = personalizer.boostFor(item, parsed.cleanQuery, hour, contextMode)
            item to (item.baseScore + boost)
        }.sortedByDescending { it.second }

        val best = scored.first()
        val isSynthetic = best.first.id.startsWith("music:spotify:") ||
            best.first.id.startsWith("music:ytm:") ||
            best.first.id.startsWith("store:play:")
        val promoteTopHit = !isSynthetic && (
            best.second >= TOP_HIT_THRESHOLD ||
                best.first.kind == SearchResultKind.CALCULATOR_CONVERTER ||
                (parsed.isExplicitCommand && best.second >= EXPLICIT_TOP_HIT_THRESHOLD)
            )

        val topHit = if (promoteTopHit) best.first else null
        val remaining = if (topHit != null) scored.drop(1) else scored

        val sections = remaining
            .groupBy { it.first.scope }
            .map { (scope, entries) ->
                val maxItemScore = entries.maxOf { it.second }
                val secScore = maxItemScore + personalizer.sectionAffinity(scope, hour, contextMode) + sectionBaseWeight(scope)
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
            SearchScope.SMART_HOME, SearchScope.MEDIA, SearchScope.MUSIC -> 8
            SearchScope.SCRUM, SearchScope.HERMES, SearchScope.INTEGRATIONS -> 6
            SearchScope.SETTINGS -> 6
            SearchScope.FINANCE, SearchScope.PAPERLESS, SearchScope.STORE -> 6
            else -> 5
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
        SearchScope.SYSTEM -> if (german) "System & Schnellaktionen" else "System & Quick Actions"
        SearchScope.PEOPLE -> if (german) "Kontakte & Shortcuts" else "People & Shortcuts"
        SearchScope.GOOGLE -> "Google"
        SearchScope.AI -> if (german) "KI-Antwort" else "AI Answer"
        SearchScope.ALL -> if (german) "Ergebnisse" else "Results"
    }

    companion object {
        const val TOP_HIT_THRESHOLD = 116.0
        const val EXPLICIT_TOP_HIT_THRESHOLD = 80.0
    }
}
