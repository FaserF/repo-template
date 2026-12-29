// SPDX-License-Identifier: MIT
package de.faserf.search

import java.util.Locale

/**
 * Deduplicates search items across local, cached, and live providers so users never see
 * duplicate installed apps vs. Play Store listings or repeated scope/title rows.
 */
object SearchResultDeduplicator {
    fun deduplicate(items: List<UniversalSearchItem>): List<UniversalSearchItem> {
        if (items.size <= 1) return items
        val bestByKey = LinkedHashMap<String, UniversalSearchItem>(items.size)
        for (item in items) {
            val key = canonicalKey(item)
            val existing = bestByKey[key]
            if (existing == null || shouldReplace(existing, item)) {
                bestByKey[key] = item
            }
        }
        return bestByKey.values.toList()
    }

    private fun canonicalKey(item: UniversalSearchItem): String {
        val pkg = extractPackageHint(item)
        if (pkg != null && (item.kind == SearchResultKind.APP || item.kind == SearchResultKind.STORE_APP)) {
            return "pkg:$pkg"
        }
        val normTitle = item.title.trim().lowercase(Locale.ROOT).replace(WHITESPACE_RE, " ")
        return "${item.scope.id}:${item.kind.name}:$normTitle"
    }

    private fun extractPackageHint(item: UniversalSearchItem): String? {
        val id = item.id
        for (prefix in PKG_PREFIXES) {
            if (id.startsWith(prefix)) {
                val pkg = id.removePrefix(prefix).substringBefore(':').trim().lowercase(Locale.ROOT)
                if (pkg.contains('.') && pkg.length >= 5) return pkg
            }
        }
        return null
    }

    private fun shouldReplace(existing: UniversalSearchItem, candidate: UniversalSearchItem): Boolean {
        val existingPri = kindPriority(existing.kind)
        val candidatePri = kindPriority(candidate.kind)
        if (candidatePri != existingPri) return candidatePri > existingPri
        return candidate.baseScore > existing.baseScore
    }

    private fun kindPriority(kind: SearchResultKind): Int = when (kind) {
        SearchResultKind.APP -> 10
        SearchResultKind.INSTANT_ANSWER -> 9
        SearchResultKind.CALCULATOR_CONVERTER -> 9
        SearchResultKind.DIRECT_URL -> 9
        SearchResultKind.APP_SHORTCUT -> 6
        SearchResultKind.STORE_APP -> 4
        else -> 5
    }

    private val WHITESPACE_RE = Regex("\\s+")
    private val PKG_PREFIXES = listOf("app:", "store:play:", "store:fdroid:", "store:fleet:", "store:")
}
