// SPDX-License-Identifier: MIT
package de.faserf.search

import java.util.Locale

/** Searchable fallback UI text entry mirroring FaserF/CUSM `uiTextIndex.js`. */
data class UiTextIndexEntry(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val keywords: String = "",
    val aliases: List<String> = emptyList(),
    val targetUri: String = "",
    val scope: SearchScope = SearchScope.SETTINGS,
)

/** In-memory Cusm-style UI text index for screens, tabs, settings, and actions. */
class UiTextSearchIndex(
    private val entries: List<UiTextIndexEntry> = emptyList(),
) {
    fun search(query: String, limit: Int = 8, onOpen: (UiTextIndexEntry) -> Unit = {}): List<UniversalSearchItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return entries.mapNotNull { entry ->
            val score = CusmSearchScorer.scoreNormalized(
                query = q,
                label = entry.title,
                keywords = entry.keywords,
                description = entry.subtitle,
                aliases = entry.aliases,
            )
            if (score <= 0.0) null else entry to score
        }
            .sortedByDescending { it.second }
            .take(limit)
            .map { (entry, score) ->
                UniversalSearchItem(
                    id = "ui:${entry.id}",
                    kind = SearchResultKind.LAUNCHER_SETTING,
                    scope = entry.scope,
                    title = entry.title,
                    subtitle = entry.subtitle,
                    iconKey = entry.scope.iconKey,
                    baseScore = score,
                    payload = entry,
                    onPrimaryAction = { onOpen(entry) },
                )
            }
    }
}

/**
 * Port of FaserF/CUSM CommandPalette / searchConfig.js scoring algorithm:
 * - Exact / prefix / word-prefix / substring / subsequence fuzzy ranking
 * - Bilingual DE/EN synonym & abbreviation expansion
 * - Typo-tolerant bounded Levenshtein matching
 * - Normalized `0.0..130.0` score helper for [UniversalSearchEngine]
 * - Adaptive learning threshold before switching from static defaults to dynamic habits
 */
object CusmSearchScorer {
    const val LEARNING_THRESHOLD = 20
    private val TOKEN_SPLIT = Regex("[\\s\\-_/\\\\,.:;()]+")

    fun scoreMatch(
        query: String,
        label: String,
        keywords: String = "",
        description: String = "",
        aliases: List<String> = emptyList(),
        isCommandMode: Boolean = false,
        itemIsCommand: Boolean = false,
    ): Int {
        val original = query.trim().lowercase(Locale.ROOT)
        if (original.isEmpty() && !isCommandMode) return 0
        if (isCommandMode && !itemIsCommand) return 0

        val normLabel = label.lowercase(Locale.ROOT)
        val normDesc = description.lowercase(Locale.ROOT)
        val normKeywords = (keywords + " " + aliases.joinToString(" ")).lowercase(Locale.ROOT)
        var score = if (isCommandMode && itemIsCommand) 500 else 0

        if (original.isEmpty()) return score

        score += when {
            normLabel == original -> 5000
            normLabel.startsWith(original) -> 2500
            normLabel.contains(original) -> 800
            original.contains(normLabel) && normLabel.length >= 2 -> 400
            else -> 0
        }

        if (original.length > 2) {
            var i = 0
            var j = 0
            while (i < original.length && j < normLabel.length) {
                if (original[i] == normLabel[j]) i++
                j++
            }
            if (i == original.length) score += 150
        }

        if (normDesc.contains(original)) score += 200

        val words = original.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val labelTokens = TOKEN_SPLIT.split(normLabel).filter { it.isNotEmpty() }
        val keywordTokens = TOKEN_SPLIT.split(normKeywords).filter { it.isNotEmpty() }
        for (word in words) {
            val variants = expandTokenSynonyms(word)
            for (v in variants) {
                val boost = if (v == word) 1.0 else 0.7
                score += (when {
                    normLabel == v -> 100
                    normLabel.startsWith(v) -> 50
                    labelTokens.any { it.startsWith(v) } -> 42
                    normLabel.contains(v) -> 30
                    else -> 0
                } * boost).toInt()
                var matchedKw = false
                for (token in keywordTokens) {
                    val delta = when {
                        token == v -> { matchedKw = true; 40 }
                        token.startsWith(v) -> { matchedKw = true; 25 }
                        v.startsWith(token) -> { matchedKw = true; 20 }
                        token.contains(v) -> { matchedKw = true; 15 }
                        v.contains(token) -> { matchedKw = true; 10 }
                        else -> 0
                    }
                    score += (delta * boost).toInt()
                }
                if (!matchedKw && normKeywords.contains(v)) score += (10 * boost).toInt()
            }
            if (word.length >= 4 && score == 0) {
                val maxDist = if (word.length >= 7) 2 else 1
                if (labelTokens.any { it.length >= 3 && boundedEditDistance(word, it, maxDist) <= maxDist }) {
                    score += 120
                } else if (keywordTokens.any { it.length >= 4 && boundedEditDistance(word, it, 1) <= 1 }) {
                    score += 35
                }
            }
        }
        return score
    }

    /** Maps raw Cusm scores cleanly onto UniversalSearchEngine's `0.0..130.0` scale. */
    fun scoreNormalized(
        query: String,
        label: String,
        keywords: String = "",
        description: String = "",
        aliases: List<String> = emptyList(),
        isCommandMode: Boolean = false,
        itemIsCommand: Boolean = false,
    ): Double {
        val original = query.trim().lowercase(Locale.ROOT)
        if (original.isEmpty()) return if (isCommandMode && itemIsCommand) 70.0 else 0.0
        val raw = scoreMatch(query, label, keywords, description, aliases, isCommandMode, itemIsCommand)
        if (raw <= 0) return 0.0
        val normLabel = label.lowercase(Locale.ROOT)
        val labelTokens = TOKEN_SPLIT.split(normLabel).filter { it.isNotEmpty() }
        return when {
            normLabel == original -> 128.0
            normLabel.startsWith(original) -> 114.0
            labelTokens.any { it.startsWith(original) } -> 104.0
            normLabel.contains(original) -> 92.0
            raw >= 400 -> 88.0
            raw >= 200 -> 78.0
            raw >= 120 -> 72.0
            raw >= 40 -> 66.0
            else -> 58.0
        }
    }

    private val SYNONYMS: Map<String, List<String>> = mapOf(
        "licht" to listOf("light", "lamp", "lampe", "stehlampe", "beleuchtung", "led"),
        "light" to listOf("licht", "lamp", "lampe", "led"),
        "lights" to listOf("licht", "lamp", "lampe", "beleuchtung"),
        "lampe" to listOf("light", "licht", "lamp"),
        "rollo" to listOf("cover", "rollladen", "jalousie", "blinds", "vorhang"),
        "cover" to listOf("rollo", "rollladen", "jalousie", "blinds"),
        "heizung" to listOf("climate", "thermostat", "heating", "klima", "temperatur"),
        "klima" to listOf("climate", "thermostat", "heizung", "temperatur"),
        "fernseher" to listOf("tv", "television", "remote", "media_player"),
        "tv" to listOf("fernseher", "television", "remote", "live"),
        "einstellungen" to listOf("settings", "config", "preferences", "optionen"),
        "settings" to listOf("einstellungen", "config", "optionen", "preferences"),
        "cfg" to listOf("settings", "config", "einstellungen"),
        "set" to listOf("settings", "config", "einstellungen"),
        "pw" to listOf("password", "passwort", "passkey", "auth"),
        "ha" to listOf("home assistant", "smart home", "smarthome"),
        "jf" to listOf("jellyfin", "cinema", "filme", "movies", "media"),
        "filme" to listOf("movies", "film", "cinema", "jellyfin"),
        "movies" to listOf("filme", "film", "cinema", "jellyfin"),
        "serie" to listOf("series", "show", "tv", "jellyfin"),
        "serien" to listOf("series", "shows", "tv", "jellyfin"),
        "musik" to listOf("music", "song", "lied", "album", "spotify", "audio"),
        "music" to listOf("musik", "song", "lied", "album", "audio"),
        "mus" to listOf("music", "musik", "song", "album"),
        "song" to listOf("music", "musik", "lied", "track"),
        "lied" to listOf("music", "musik", "song", "track"),
        "album" to listOf("music", "musik", "song"),
        "docs" to listOf("documentation", "paperless", "wiki", "dokumente", "pdf"),
        "doc" to listOf("paperless", "dokumente", "pdf", "wiki"),
        "dokumente" to listOf("docs", "paperless", "pdf"),
        "scrum" to listOf("kanban", "sprint", "task", "tasks", "aufgabe", "ticket", "board"),
        "kanban" to listOf("scrum", "sprint", "task", "board", "ticket"),
        "sprint" to listOf("scrum", "kanban", "task", "board"),
        "aufgabe" to listOf("task", "scrum", "kanban", "ticket", "todo"),
        "ticket" to listOf("task", "scrum", "kanban", "aufgabe"),
        "wiki" to listOf("openwiki", "notiz", "memory", "wissen", "docs", "note"),
        "notiz" to listOf("wiki", "openwiki", "memory", "note", "wissen"),
        "memory" to listOf("wiki", "openwiki", "notiz", "wissen", "hermes"),
        "wissen" to listOf("wiki", "openwiki", "memory", "notiz"),
        "fin" to listOf("finance", "finanzen", "geld", "rechnung", "konto"),
        "geld" to listOf("finance", "finanzen", "rechnung", "konto", "money"),
        "rechnung" to listOf("invoice", "bill", "finance", "finanzen", "paperless"),
        "konto" to listOf("account", "finance", "finanzen", "bank"),
        "wetter" to listOf("weather", "forecast"),
        "weather" to listOf("wetter", "forecast"),
    )

    private val extraSynonyms = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    /** Register runtime synonyms contributed by SearchPluginRegistry extensions. */
    fun registerSynonyms(map: Map<String, List<String>>) {
        map.forEach { (k, vals) ->
            val key = k.trim().lowercase(Locale.ROOT)
            if (key.isEmpty()) return@forEach
            val cleaned = vals.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
            if (cleaned.isEmpty()) return@forEach
            extraSynonyms.merge(key, cleaned) { old, added -> (old + added).distinct() }
        }
    }

    fun isSmartModeActive(totalInteractions: Int): Boolean =
        totalInteractions >= LEARNING_THRESHOLD

    fun expandTokenSynonyms(token: String): List<String> {
        val norm = token.trim().lowercase(Locale.ROOT)
        if (norm.isEmpty()) return emptyList()
        return buildList {
            add(norm)
            SYNONYMS[norm]?.let(::addAll)
            extraSynonyms[norm]?.let(::addAll)
        }.distinct()
    }

    fun boundedEditDistance(a: String, b: String, maxDist: Int = 2): Int {
        if (a == b) return 0
        if (kotlin.math.abs(a.length - b.length) > maxDist) return maxDist + 1
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            var rowMin = curr[0]
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
                if (curr[j] < rowMin) rowMin = curr[j]
            }
            if (rowMin > maxDist) return maxDist + 1
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[b.length]
    }
}
