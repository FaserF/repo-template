// SPDX-License-Identifier: MIT
package de.faserf.search

import java.util.Locale

data class SearchCommandHint(
    val command: String,
    val scope: SearchScope,
    val descriptionEn: String,
    val descriptionDe: String,
) {
    fun description(german: Boolean): String = if (german) descriptionDe else descriptionEn
}

/**
 * Parses leading slash sub-commands (`/ha wohnzimmer`, `/doc steuer`, `/fin`, `/play signal`),
 * question syntax (`?frage` / `wie ...?`), and optional user-selected scope filter chips.
 */
object SubCommandParser {
    private val aliasMap: Map<String, SearchScope> = buildMap {
        for (scope in SearchScope.entries) {
            for (alias in scope.commandAliases) {
                put(alias.lowercase(Locale.ROOT), scope)
            }
        }
    }

    private val questionStarts = setOf(
        "wie", "was", "warum", "wann", "wo", "wer", "welche", "welcher", "welches", "kann", "ist", "sind",
        "how", "what", "why", "when", "where", "who", "which", "can", "should", "explain", "erkläre", "erklare",
    )

    val commandHints: List<SearchCommandHint> = listOf(
        SearchCommandHint("/ha", SearchScope.SMART_HOME, "Control smart home devices & scenes", "Smart-Home-Geräte & Szenen steuern"),
        SearchCommandHint("/scrum", SearchScope.SCRUM, "Search Scrum board tasks & sprints", "Scrum-Board Aufgaben & Sprints"),
        SearchCommandHint("/hermes", SearchScope.HERMES, "Search Hermes chats, memory & wiki", "Hermes Chats, Gedächtnis & Wiki"),
        SearchCommandHint("/wiki", SearchScope.HERMES, "Search OpenWiki knowledge pages", "OpenWiki Wissensseiten durchsuchen"),
        SearchCommandHint("/int", SearchScope.INTEGRATIONS, "Configured integrations & hubs", "Eingerichtete Integrationen & Hubs"),
        SearchCommandHint("/set", SearchScope.SETTINGS, "Launcher settings & toggles", "Alle Launcher-Einstellungen"),
        SearchCommandHint("/fin", SearchScope.FINANCE, "Finance Hub, accounts & bills", "Finanzen, Konten & Rechnungen"),
        SearchCommandHint("/doc", SearchScope.PAPERLESS, "Search Paperless documents", "Paperless-Dokumente suchen"),
        SearchCommandHint("/m", SearchScope.MUSIC, "Music Hub tracks & playback", "Musik Hub Titel & Wiedergabe"),
        SearchCommandHint("/med", SearchScope.MEDIA, "Jellyfin & Seerr media", "Jellyfin & Seerr Medien"),
        SearchCommandHint("/play", SearchScope.STORE, "Play Store & Aurora apps", "Play Store & Aurora Apps"),
        SearchCommandHint("/sys", SearchScope.SYSTEM, "Flashlight, timer, Wi-Fi", "Taschenlampe, Timer, WLAN"),
        SearchCommandHint("/ai", SearchScope.AI, "Ask AI / Gemini", "KI / Gemini fragen"),
        SearchCommandHint("/g", SearchScope.GOOGLE, "Google Search & Maps", "Google-Suche & Maps"),
    )

    fun parse(raw: String, chipScope: SearchScope = SearchScope.ALL): ParsedSearchQuery {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return ParsedSearchQuery(raw, "", chipScope, false, chipScope == SearchScope.AI, false)
        }
        if (trimmed == "/") {
            return ParsedSearchQuery(raw, "", SearchScope.ALL, true, false, showCommandPalette = true)
        }
        if (trimmed.startsWith("?")) {
            val q = trimmed.removePrefix("?").trim()
            return ParsedSearchQuery(raw, q, SearchScope.AI, true, isAiQuestion = q.isNotEmpty(), showCommandPalette = false)
        }
        if (trimmed.startsWith("/")) {
            val spaceIdx = trimmed.indexOfFirst { it.isWhitespace() }
            val token = (if (spaceIdx >= 0) trimmed.substring(0, spaceIdx) else trimmed).lowercase(Locale.ROOT)
            val rest = if (spaceIdx >= 0) trimmed.substring(spaceIdx + 1).trim() else ""
            val matched = aliasMap[token]
            if (matched != null) {
                return ParsedSearchQuery(
                    raw = raw,
                    cleanQuery = rest,
                    scope = matched,
                    isExplicitCommand = true,
                    isAiQuestion = matched == SearchScope.AI && rest.isNotEmpty(),
                    showCommandPalette = false,
                )
            }
            // Partial command prefix like "/h" or "/fi" -> show matching command palette chips
            return ParsedSearchQuery(raw, trimmed, chipScope, true, false, showCommandPalette = true)
        }
        val isQuestion = detectAiQuestion(trimmed)
        return ParsedSearchQuery(
            raw = raw,
            cleanQuery = trimmed,
            scope = chipScope,
            isExplicitCommand = false,
            isAiQuestion = isQuestion || chipScope == SearchScope.AI,
            showCommandPalette = false,
        )
    }

    fun matchingHints(raw: String, extraHints: List<SearchCommandHint> = emptyList()): List<SearchCommandHint> {
        val all = if (extraHints.isEmpty()) commandHints else (commandHints + extraHints).distinctBy { it.command.lowercase(Locale.ROOT) }
        val t = raw.trim().lowercase(Locale.ROOT)
        if (!t.startsWith("/")) return all
        if (t == "/") return all
        return all.filter { hint ->
            hint.command.startsWith(t) || hint.scope.commandAliases.any { it.startsWith(t) }
        }
    }

    internal fun detectAiQuestion(text: String): Boolean {
        val t = text.trim()
        if (t.length < 6) return false
        if (t.endsWith("?")) return true
        val words = t.lowercase(Locale.ROOT).split(Regex("\\s+"))
        return words.size >= 4 && words.first() in questionStarts
    }
}
