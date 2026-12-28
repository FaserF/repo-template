// SPDX-License-Identifier: MIT
package de.faserf.search

import de.faserf.integration.IntegrationRegistry
import java.util.Locale

/**
 * Pure-JVM search provider indexing strictly **configured/active** [IntegrationRegistry]
 * connectors for Android Phone, Android TV, and Desktop Universal Search.
 */
class ConfiguredIntegrationsSearchProvider(
    private val registryProvider: () -> IntegrationRegistry?,
    private val isActivePredicate: (String) -> Boolean = { true },
    private val onOpenDeepLink: (String) -> Unit = {},
) : UniversalSearchProvider {
    override val id: String = "configured_integrations"
    override val scope: SearchScope = SearchScope.INTEGRATIONS
    override val isAsync: Boolean = false
    override val supportsEmptyExplicitCommand: Boolean = true

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
        val registry = registryProvider() ?: return emptyList()
        val q = query.cleanQuery.trim()
        if (q.isEmpty() && !query.isExplicitCommand) return emptyList()

        val configured = registry.all().filter { c ->
            runCatching { c.isConfigured() }.getOrDefault(false) && isActivePredicate(c.id.slug)
        }
        if (configured.isEmpty()) return emptyList()

        return configured.mapNotNull { c ->
            val aliases = integrationAliases(c.id.slug)
            val score = if (q.isEmpty()) {
                72.0
            } else {
                CusmSearchScorer.scoreNormalized(
                    query = q,
                    label = c.displayName,
                    keywords = "${c.id.slug} ${c.id.pluginSlug} ${c.connectionMode.name}",
                    aliases = aliases,
                )
            }
            if (score <= 0.0) return@mapNotNull null
            val uri = "faserf-app://integrations?connector=${c.id.slug}"
            UniversalSearchItem(
                id = "integration:${c.id.slug}",
                kind = SearchResultKind.INTEGRATED_APP,
                scope = SearchScope.INTEGRATIONS,
                title = c.displayName,
                subtitle = c.connectionMode.name.replace('_', ' ').lowercase(Locale.ROOT)
                    .replaceFirstChar { it.titlecase(Locale.ROOT) },
                badge = "AKTIV",
                iconKey = c.id.slug,
                baseScore = score.coerceAtMost(112.0),
                payload = uri,
                onPrimaryAction = { onOpenDeepLink(uri) },
            )
        }
            .sortedByDescending { it.baseScore }
            .take(if (query.isExplicitCommand) 15 else 6)
    }

    private fun integrationAliases(slug: String): List<String> = when (slug.lowercase(Locale.ROOT)) {
        "finance_hub" -> listOf("finance", "finanzen", "geld", "konto", "rechnung", "portfolio")
        "paperless_ngx" -> listOf("paperless", "docs", "dokumente", "pdf", "ocr", "steuer")
        "mail_hub" -> listOf("mail", "email", "inbox", "postfach")
        "openwrt" -> listOf("router", "wifi", "wlan", "openwrt", "netzwerk", "wol")
        "tailscale" -> listOf("vpn", "mesh", "tailscale", "tailnet")
        "shield_dns" -> listOf("dns", "adblock", "filter", "shielddns")
        "aegis_bot" -> listOf("security", "sicherheit", "aegis", "firewall")
        "dbf" -> listOf("train", "bahn", "transit", "pendeln", "zug", "dbf")
        "virtual_android" -> listOf("android", "emulator", "testbed", "adb")
        "immich" -> listOf("photos", "fotos", "bilder", "immich", "gallery")
        "nextcloud" -> listOf("cloud", "files", "dateien", "nextcloud")
        else -> emptyList()
    }
}

/** Backwards-compatible static helper facade kept for existing callers. */
object EcosystemSearchProviders {
    fun buildConnectorItems(
        registry: IntegrationRegistry,
        query: String,
        onlyConfigured: Boolean = true,
        onOpenDeepLink: (String) -> Unit = {},
    ): List<UniversalSearchItem> {
        val q = query.trim()
        return registry.all()
            .filter { c -> !onlyConfigured || runCatching { c.isConfigured() }.getOrDefault(false) }
            .mapNotNull { c ->
                val score = if (q.isEmpty()) 70.0 else CusmSearchScorer.scoreNormalized(
                    query = q,
                    label = c.displayName,
                    keywords = "${c.id.slug} ${c.id.pluginSlug}",
                )
                if (score <= 0.0) return@mapNotNull null
                val uri = "faserf-app://integrations?connector=${c.id.slug}"
                UniversalSearchItem(
                    id = "connector:${c.id.slug}",
                    kind = SearchResultKind.INTEGRATED_APP,
                    scope = SearchScope.INTEGRATIONS,
                    title = c.displayName,
                    subtitle = c.connectionMode.name.replace('_', ' '),
                    badge = c.id.pluginSlug,
                    iconKey = c.id.slug,
                    baseScore = score,
                    payload = uri,
                    onPrimaryAction = { onOpenDeepLink(uri) },
                )
            }
            .sortedByDescending { it.baseScore }
    }
}
