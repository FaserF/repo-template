// SPDX-License-Identifier: MIT
package de.faserf.settingsui

/**
 * Ranked match produced by [SettingsSearchEngine].
 */
data class SettingsSearchResult(
    val entry: SettingsEntry,
    val sectionId: String,
    val sectionTitle: String,
    val breadcrumb: List<String>,
    val parentGroups: List<SettingsCardGroup>,
    val score: Int,
)

/**
 * Live cross-section fuzzy search across titles, summaries, keywords,
 * section titles, and nested sub-page hierarchies.
 */
object SettingsSearchEngine {
    fun search(
        schema: SettingsSchema,
        query: String,
        formFactor: SettingsFormFactor,
        maxResults: Int = 40,
    ): List<SettingsSearchResult> {
        val normalized = query.trim().lowercase()
        if (normalized.isEmpty()) return emptyList()
        val results = mutableListOf<SettingsSearchResult>()
        val orderedSections = when (formFactor) {
            SettingsFormFactor.TV -> schema.orderedForTv()
            SettingsFormFactor.PHONE -> schema.orderedForPhone()
        }
        for (section in orderedSections) {
            val sectionBreadcrumb = listOf(section.title)
            val baseSectionKeywords = if (section.isCommunityPlugin) {
                section.keywords + listOfNotNull("plugin", section.pluginSlug)
            } else {
                section.keywords
            }
            for (group in section.groups) {
                val groupKeywords = if (group.isCommunityPlugin || !group.pluginSlug.isNullOrBlank()) {
                    baseSectionKeywords + listOfNotNull("plugin", group.pluginSlug, group.title)
                } else {
                    baseSectionKeywords
                }
                collectMatches(
                    entries = group.entries,
                    query = normalized,
                    formFactor = formFactor,
                    sectionId = section.id,
                    sectionTitle = section.title,
                    sectionKeywords = groupKeywords,
                    breadcrumb = sectionBreadcrumb,
                    parentGroups = section.groups,
                    sink = results,
                )
            }
            if (formFactor == SettingsFormFactor.TV) {
                collectMatches(
                    entries = section.osQuickChips,
                    query = normalized,
                    formFactor = formFactor,
                    sectionId = section.id,
                    sectionTitle = section.title,
                    sectionKeywords = section.keywords,
                    breadcrumb = sectionBreadcrumb,
                    parentGroups = section.groups,
                    sink = results,
                )
            }
        }
        return results
            .distinctBy { "${it.sectionId}:${it.entry.id}" }
            .sortedWith(compareByDescending<SettingsSearchResult> { it.score }.thenBy { it.entry.title.lowercase() })
            .take(maxResults.coerceAtLeast(1))
    }

    /** Returns every visible entry across all sections and nested sub-pages for external indexing. */
    fun flattenAll(
        schema: SettingsSchema,
        formFactor: SettingsFormFactor,
    ): List<SettingsSearchResult> {
        val orderedSections = when (formFactor) {
            SettingsFormFactor.TV -> schema.orderedForTv()
            SettingsFormFactor.PHONE -> schema.orderedForPhone()
        }
        val results = mutableListOf<SettingsSearchResult>()
        for (section in orderedSections) {
            val rootBreadcrumb = listOf(section.title)
            for (group in section.groups) {
                flattenEntries(group.entries, formFactor, section.id, section.title, rootBreadcrumb, group.entries, section.groups, results)
            }
        }
        return results.distinctBy { "${it.sectionId}:${it.entry.id}" }
    }

    /** Resolves the exact navigation stack leading to [entryId] inside [section] (including nested SubPages). */
    fun resolveNavigationStackForEntry(
        section: SettingsSection,
        entryId: String,
    ): SettingsNavigationStack? {
        val root = SettingsNavigationStack().pushSection(section)
        fun walk(groups: List<SettingsCardGroup>, stack: SettingsNavigationStack): SettingsNavigationStack? {
            for (group in groups) {
                for (entry in group.entries) {
                    if (entry.id == entryId) return stack
                    if (entry is SettingsEntry.SubPage) {
                        val found = walk(entry.groups, stack.pushSubPage(entry))
                        if (found != null) return found
                    }
                }
            }
            return null
        }
        return walk(section.groups, root)
    }

    /**
     * Resolves an initial [SettingsNavigationStack] for [initialSectionId] and/or [initialEntryId],
     * including nested [SettingsEntry.SubPage] section IDs (e.g. `section_servers_cast`).
     */
    fun resolveInitialNavigationStack(
        schema: SettingsSchema,
        initialSectionId: String? = null,
        initialEntryId: String? = null,
    ): SettingsNavigationStack {
        fun findSubPageStack(section: SettingsSection, targetId: String): SettingsNavigationStack? {
            val root = SettingsNavigationStack().pushSection(section)
            fun walk(groups: List<SettingsCardGroup>, stack: SettingsNavigationStack): SettingsNavigationStack? {
                for (group in groups) {
                    for (entry in group.entries) {
                        if (entry is SettingsEntry.SubPage) {
                            val next = stack.pushSubPage(entry)
                            if (entry.id == targetId) return next
                            walk(entry.groups, next)?.let { return it }
                        }
                    }
                }
                return null
            }
            return walk(section.groups, root)
        }
        return when {
            !initialSectionId.isNullOrBlank() -> {
                val section = schema.sections.firstOrNull { it.id == initialSectionId }
                when {
                    section != null && !initialEntryId.isNullOrBlank() ->
                        resolveNavigationStackForEntry(section, initialEntryId)
                            ?: SettingsNavigationStack().pushSection(section)
                    section != null -> SettingsNavigationStack().pushSection(section)
                    else -> {
                        val sub = schema.sections.firstNotNullOfOrNull { findSubPageStack(it, initialSectionId) }
                        if (sub != null) sub
                        else schema.sections.firstNotNullOfOrNull { resolveNavigationStackForEntry(it, initialSectionId) }
                            ?: SettingsNavigationStack()
                    }
                }
            }
            !initialEntryId.isNullOrBlank() ->
                schema.sections.firstNotNullOfOrNull { resolveNavigationStackForEntry(it, initialEntryId) }
                    ?: SettingsNavigationStack()
            else -> SettingsNavigationStack()
        }
    }

    private fun flattenEntries(
        entries: List<SettingsEntry>,
        formFactor: SettingsFormFactor,
        sectionId: String,
        sectionTitle: String,
        breadcrumb: List<String>,
        siblingEntries: List<SettingsEntry>,
        parentGroups: List<SettingsCardGroup>,
        sink: MutableList<SettingsSearchResult>,
    ) {
        for (entry in entries) {
            if (!entry.isVisibleOn(formFactor)) continue
            sink += SettingsSearchResult(
                entry = entry,
                sectionId = sectionId,
                sectionTitle = sectionTitle,
                breadcrumb = breadcrumb,
                parentGroups = parentGroups,
                score = 100,
            )
            if (entry is SettingsEntry.SubPage) {
                val nextBreadcrumb = breadcrumb + entry.title
                for (childGroup in entry.groups) {
                    flattenEntries(childGroup.entries, formFactor, sectionId, sectionTitle, nextBreadcrumb, childGroup.entries, entry.groups, sink)
                }
            }
        }
    }

    private fun collectMatches(
        entries: List<SettingsEntry>,
        query: String,
        formFactor: SettingsFormFactor,
        sectionId: String,
        sectionTitle: String,
        sectionKeywords: List<String>,
        breadcrumb: List<String>,
        parentGroups: List<SettingsCardGroup>,
        sink: MutableList<SettingsSearchResult>,
    ) {
        for (entry in entries) {
            if (!entry.isVisibleOn(formFactor)) continue
            val score = scoreEntry(entry, query, sectionTitle, sectionKeywords, breadcrumb)
            if (score > 0) {
                sink += SettingsSearchResult(
                    entry = entry,
                    sectionId = sectionId,
                    sectionTitle = sectionTitle,
                    breadcrumb = breadcrumb,
                    parentGroups = parentGroups,
                    score = score,
                )
            }
            if (entry is SettingsEntry.SubPage) {
                val nextBreadcrumb = breadcrumb + entry.title
                for (childGroup in entry.groups) {
                    collectMatches(
                        entries = childGroup.entries,
                        query = query,
                        formFactor = formFactor,
                        sectionId = sectionId,
                        sectionTitle = sectionTitle,
                        sectionKeywords = sectionKeywords,
                        breadcrumb = nextBreadcrumb,
                        parentGroups = entry.groups,
                        sink = sink,
                    )
                }
            }
        }
    }

    private fun scoreEntry(
        entry: SettingsEntry,
        query: String,
        sectionTitle: String,
        sectionKeywords: List<String>,
        breadcrumb: List<String>,
    ): Int {
        val title = entry.title.lowercase()
        val summary = entry.summary.orEmpty().lowercase()
        val id = entry.id.lowercase()
        val keywords = buildList {
            entry.keywords.forEach { add(it.lowercase()) }
            when (entry) {
                is SettingsEntry.TextInput -> if (entry.placeholder.isNotBlank()) add(entry.placeholder.lowercase())
                is SettingsEntry.SecretInput -> add("secret")
                is SettingsEntry.ListInput -> {
                    entry.values.forEach { add(it.lowercase()) }
                    entry.suggestions.forEach { add(it.lowercase()) }
                }
                is SettingsEntry.CustomSlot -> add(entry.slotKey.lowercase())
                else -> Unit
            }
        }
        val context = (breadcrumb + sectionTitle + sectionKeywords).joinToString(" ").lowercase()

        var best = 0
        best = maxOf(best, fieldScore(title, query, base = 100))
        best = maxOf(best, fieldScore(id, query, base = 75))
        best = maxOf(best, keywords.maxOfOrNull { fieldScore(it, query, base = 70) } ?: 0)
        best = maxOf(best, fieldScore(summary, query, base = 50))
        best = maxOf(best, fieldScore(context, query, base = 30))
        return best
    }

    private fun fieldScore(field: String, query: String, base: Int): Int {
        if (field.isEmpty()) return 0
        if (field == query) return base + 60
        if (field.startsWith(query)) return base + 40
        val tokens = field.split(' ', '-', '_', '/', '&', ',')
        if (tokens.any { it.startsWith(query) }) return base + 25
        if (field.contains(query)) return base + 12
        return if (isSubsequence(query, field)) base / 2 else 0
    }

    internal fun isSubsequence(needle: String, haystack: String): Boolean {
        if (needle.length < 3) return false
        var ni = 0
        var hi = 0
        while (ni < needle.length && hi < haystack.length) {
            if (needle[ni] == haystack[hi]) ni++
            hi++
        }
        return ni == needle.length
    }
}
