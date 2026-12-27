// SPDX-License-Identifier: MIT
package de.faserf.search

import de.faserf.ecosystem.hermes.HermesDomainClient
import de.faserf.integration.IntegrationRegistry

/**
 * Pure-JVM search providers indexing all 13 [IntegrationRegistry] connectors and
 * [HermesDomainClient] sub-apps (Memory, OpenWiki, Routines, Unified Coding/AGY)
 * for both Android (Phone & TV) and Windows Desktop Universal Search.
 */
object EcosystemSearchProviders {
    fun buildConnectorItems(
        registry: IntegrationRegistry,
        query: String,
        onOpenDeepLink: (String) -> Unit = {},
    ): List<UniversalSearchItem> {
        val q = query.trim().lowercase()
        return registry.all()
            .filter { c ->
                q.isBlank() ||
                    c.displayName.lowercase().contains(q) ||
                    c.id.slug.lowercase().contains(q) ||
                    c.id.pluginSlug.lowercase().contains(q)
            }
            .map { c ->
                val uri = "faserf-app://integrations?connector=${c.id.slug}"
                UniversalSearchItem(
                    id = "connector:${c.id.slug}",
                    kind = SearchResultKind.PLUGIN_HIT,
                    scope = SearchScope.APPS,
                    title = c.displayName,
                    subtitle = c.connectionMode.name.replace('_', ' '),
                    badge = c.id.pluginSlug,
                    iconKey = c.id.slug,
                    baseScore = if (q.isNotBlank() && c.displayName.lowercase().startsWith(q)) 0.9 else 0.72,
                    payload = uri,
                    onPrimaryAction = { onOpenDeepLink(uri) },
                )
            }
    }

    suspend fun searchHermesMemory(
        client: HermesDomainClient,
        query: String,
        onOpenDeepLink: (String) -> Unit = {},
    ): List<UniversalSearchItem> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val snap = client.searchMemory(q).data
        return snap.entries.take(5).map { entry ->
            val uri = "faserf-app://knowledge_memory"
            UniversalSearchItem(
                id = "memory:${entry.id}",
                kind = SearchResultKind.AI_ANSWER,
                scope = SearchScope.AI,
                title = entry.title,
                subtitle = entry.content.take(90),
                iconKey = "memory",
                baseScore = entry.score.toDouble().coerceIn(0.4, 0.95),
                payload = uri,
                onPrimaryAction = { onOpenDeepLink(uri) },
            )
        }
    }
}
