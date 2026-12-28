// SPDX-License-Identifier: MIT
package de.faserf.search

import java.util.Locale

/** Target action buttons rendered contextually beneath the search bar. */
enum class SearchActionKind {
    HA_ASSIST,
    GOOGLE_AI,
    GOOGLE_WEB,
    GEMINI,
    HERMES_CHAT,
}

data class SearchActionRecommendation(
    val primary: SearchActionKind,
    val secondary: List<SearchActionKind> = emptyList(),
    val showBar: Boolean = false,
) {
    val allActions: List<SearchActionKind> get() = if (!showBar) emptyList() else listOf(primary) + secondary
}

/**
 * Smart contextual button router ensuring Gemini is NEVER surfaced for trivial 1-3 word
 * lookups or fresh real-time queries, while elevating Home Assistant Assist for home/device
 * commands and Gemini + Hermes Chat for genuinely complex/analytical queries.
 */
object QueryIntentRouter {
    private val FRESH_KEYWORDS = setOf(
        "wetter", "weather", "aktuell", "heute", "today", "morgen", "tomorrow",
        "news", "nachrichten", "preis", "price", "kurs", "aktie", "bitcoin", "btc",
        "score", "ergebnis", "tabelle", "stau", "verkehr", "bahn", "sbahn", "s-bahn",
        "abfahrt", "ankunft", "fahrplan", "öffnungszeiten", "offnungszeiten", "jetzt",
        "now", "live", "2025", "2026", "2027", "uhrzeit", "feiertag", "flug",
    )

    private val HOME_COMMAND_KEYWORDS = setOf(
        "schalte", "mach", "stelle", "dimme", "öffne", "offne", "schließe", "schliesse",
        "aktiviere", "deaktiviere", "starte", "stoppe", "licht", "lampe", "heizung",
        "thermostat", "klima", "rollo", "rollladen", "jalousie", "szene", "staubsauger",
        "turn", "switch", "dim", "set", "toggle", "lights", "lamp", "climate", "vacuum",
        "timer", "wecker", "alarm", "wohnzimmer", "schlafzimmer", "küche", "kuche", "bad",
    )

    private val COMPLEX_VERBS = setOf(
        "erkläre", "erklare", "vergleiche", "warum", "wieso", "weshalb", "schreibe",
        "analysiere", "plane", "entwirf", "zusammenfassung", "zusammenfassen", "debug",
        "refactor", "optimier", "optimieren", "unterschied", "konzept", "strategie",
        "compare", "explain", "design", "analyze", "analyse", "summarize", "summary",
        "write", "draft", "architect", "troubleshoot", "should", "difference",
    )

    private val TOKEN_SPLIT = Regex("[\\s,.;:!?]+")

    fun recommend(
        rawQuery: String,
        cleanQuery: String = rawQuery.trim(),
        scope: SearchScope = SearchScope.ALL,
        isExplicitCommand: Boolean = false,
        hasLocalResults: Boolean = true,
        isLoadingLive: Boolean = false,
        minQueryLengthForBar: Int = 4,
    ): SearchActionRecommendation {
        val raw = rawQuery.trim()
        val clean = cleanQuery.trim()
        val allowEmptyForExplicit = scope == SearchScope.AI || scope == SearchScope.GOOGLE || scope == SearchScope.SMART_HOME
        val showBar = when {
            raw.isEmpty() && !allowEmptyForExplicit -> false
            isExplicitCommand && allowEmptyForExplicit -> true
            scope == SearchScope.AI || scope == SearchScope.GOOGLE -> true
            clean.length >= minQueryLengthForBar -> true
            clean.isNotEmpty() && !hasLocalResults && !isLoadingLive -> true
            else -> false
        }
        if (!showBar) {
            return SearchActionRecommendation(primary = SearchActionKind.GOOGLE_AI, showBar = false)
        }

        if (scope == SearchScope.SMART_HOME) {
            return SearchActionRecommendation(
                primary = SearchActionKind.HA_ASSIST,
                secondary = listOf(SearchActionKind.HERMES_CHAT),
                showBar = true,
            )
        }
        if (scope == SearchScope.AI) {
            return SearchActionRecommendation(
                primary = SearchActionKind.GEMINI,
                secondary = listOf(SearchActionKind.HA_ASSIST, SearchActionKind.HERMES_CHAT),
                showBar = true,
            )
        }
        if (scope == SearchScope.GOOGLE) {
            return SearchActionRecommendation(
                primary = SearchActionKind.GOOGLE_WEB,
                secondary = listOf(SearchActionKind.GOOGLE_AI),
                showBar = true,
            )
        }

        val lower = clean.lowercase(Locale.ROOT)
        val tokens = TOKEN_SPLIT.split(lower).filter { it.isNotEmpty() }
        val wordCount = tokens.size

        // 1. Fresh/real-time/live data -> Google Web + Google AI (NO Gemini!)
        if (tokens.any { it in FRESH_KEYWORDS } || lower.contains("s-bahn")) {
            return SearchActionRecommendation(
                primary = SearchActionKind.GOOGLE_WEB,
                secondary = listOf(SearchActionKind.GOOGLE_AI),
                showBar = true,
            )
        }

        // 2. Home / device / automation command -> HA Assist primary!
        if (tokens.any { it in HOME_COMMAND_KEYWORDS }) {
            val isComplexHome = wordCount >= 6
            return SearchActionRecommendation(
                primary = SearchActionKind.HA_ASSIST,
                secondary = if (isComplexHome) listOf(SearchActionKind.HERMES_CHAT) else listOf(SearchActionKind.GOOGLE_AI),
                showBar = true,
            )
        }

        // 3. Complex / analytical / long query -> Gemini + HA Assist + Hermes Chat
        val isComplex = wordCount >= 5 || clean.length >= 35 || tokens.any { it in COMPLEX_VERBS }
        if (isComplex) {
            return SearchActionRecommendation(
                primary = SearchActionKind.GEMINI,
                secondary = listOf(SearchActionKind.HA_ASSIST, SearchActionKind.HERMES_CHAT),
                showBar = true,
            )
        }

        // 4. Short lookup (<= 3 words, non-fresh, non-command) -> Google AI + Web (NO Gemini!)
        return SearchActionRecommendation(
            primary = SearchActionKind.GOOGLE_AI,
            secondary = listOf(SearchActionKind.GOOGLE_WEB),
            showBar = true,
        )
    }

    /** Optional override hook allowing on-device Gemini Nano (Tensor G5) to refine ambiguous cases. */
    fun refineWithModelHint(
        base: SearchActionRecommendation,
        modelLabel: String?,
    ): SearchActionRecommendation {
        if (!base.showBar || modelLabel.isNullOrBlank()) return base
        return when (modelLabel.trim().uppercase(Locale.ROOT)) {
            "HA_ASSIST", "ASSIST", "HOME" -> SearchActionRecommendation(
                primary = SearchActionKind.HA_ASSIST,
                secondary = listOf(SearchActionKind.HERMES_CHAT),
                showBar = true,
            )
            "GOOGLE_WEB", "WEB", "FRESH" -> SearchActionRecommendation(
                primary = SearchActionKind.GOOGLE_WEB,
                secondary = listOf(SearchActionKind.GOOGLE_AI),
                showBar = true,
            )
            "GOOGLE_AI", "SHORT" -> SearchActionRecommendation(
                primary = SearchActionKind.GOOGLE_AI,
                secondary = listOf(SearchActionKind.GOOGLE_WEB),
                showBar = true,
            )
            "GEMINI", "COMPLEX" -> SearchActionRecommendation(
                primary = SearchActionKind.GEMINI,
                secondary = listOf(SearchActionKind.HA_ASSIST, SearchActionKind.HERMES_CHAT),
                showBar = true,
            )
            else -> base
        }
    }
}
