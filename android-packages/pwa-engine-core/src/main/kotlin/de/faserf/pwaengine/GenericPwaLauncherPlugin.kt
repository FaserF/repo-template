// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.PluginActionResult
import de.faserf.plugin.PluginCapability
import de.faserf.plugin.PluginFacetNames
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginKind
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginPlatform
import de.faserf.plugin.PluginSearchHit
import de.faserf.plugin.PluginShelf
import de.faserf.plugin.PluginShelfItem
import de.faserf.plugin.PluginUiAction
import de.faserf.plugin.PluginUiCard
import de.faserf.plugin.PluginUiDocument
import de.faserf.plugin.PluginUiNode
import de.faserf.plugin.PluginUiPage
import de.faserf.plugin.VirtualAppContribution
import org.json.JSONArray
import org.json.JSONObject

/**
 * Starter template for self-hosted web apps where the user supplies their own server URL.
 */
data class PwaStarterTemplate(
    val id: String,
    val name: String,
    val description: String,
    val category: String,
    val iconKey: String,
    val themeColorHex: String? = null,
    val supportsTv: Boolean = true,
    val defaultDisplayMode: String = "standalone",
)

/**
 * Official Plugin Standard v2 system-feature plugin exposing the generic PWA host engine,
 * starter templates (user-supplied URLs), and LWW fleet sync JSON codec.
 */
class GenericPwaLauncherPlugin(
    private val pwaProvider: () -> List<InstalledPwa> = { PwaRegistryStore.apps.value },
) : LauncherPlugin {

    override val manifest: PluginManifest = DEFAULT_MANIFEST

    override suspend fun checkHealth(): PluginHealthReport {
        val count = pwaProvider().size
        return PluginHealthReport(
            slug = manifest.slug,
            status = PluginHealthStatus.HEALTHY,
            message = "$count web app(s) registered",
            details = mapOf("pwa_count" to count.toString()),
        )
    }

    override suspend fun homeShelves(): List<PluginShelf> {
        val apps = pwaProvider()
        if (apps.isEmpty()) return emptyList()
        val items = apps.map { pwa ->
            PluginShelfItem(
                id = pwa.id,
                title = pwa.shortName.ifBlank { pwa.name },
                subtitle = pwa.startUrl,
                deepLink = "faserf-app://pwa_host?id=${pwa.id}",
                badge = "PWA",
            )
        }
        return listOf(PluginShelf(id = "pwa_apps", title = "Web Apps", items = items))
    }

    override suspend fun search(query: String): List<PluginSearchHit> {
        val term = query.trim().lowercase()
        if (term.isEmpty()) return emptyList()
        return pwaProvider()
            .filter { pwa ->
                pwa.name.lowercase().contains(term) ||
                    pwa.shortName.lowercase().contains(term) ||
                    pwa.startUrl.lowercase().contains(term)
            }
            .map { pwa ->
                PluginSearchHit(
                    id = pwa.id,
                    pluginSlug = manifest.slug,
                    title = pwa.name,
                    subtitle = pwa.startUrl,
                    deepLink = "faserf-app://pwa_host?id=${pwa.id}",
                    kind = "pwa",
                    score = if (pwa.name.equals(term, ignoreCase = true)) 100.0 else 70.0,
                )
            }
    }

    override suspend fun executeAction(actionId: String, params: Map<String, Any?>): PluginActionResult =
        when (actionId) {
            ACTION_LIST_TEMPLATES -> PluginActionResult(
                success = true,
                message = "${STARTER_TEMPLATES.size} starter templates available",
                data = mapOf("templates" to STARTER_TEMPLATES.map { it.id }),
            )
            else -> PluginActionResult(
                success = false,
                message = "Action '$actionId' is not supported by '${manifest.slug}'",
            )
        }

    override fun virtualAppFacet(): VirtualAppContribution = object : VirtualAppContribution {
        override val appId: String = "pwa_host"
        override val virtualPackage: String = "de.faserf.virtual.hermes.pwa"
        override val title: String = "Web Apps"
        override val iconKey: String = "pwa_host"
        override val category: String = "web"
        override val supportsTv: Boolean = true
        override val supportsPhone: Boolean = true
        override val supportsDesktop: Boolean = true
        override val supportsWeb: Boolean = true
        override val deepLink: String = "faserf-app://pwa_host"

        override suspend fun renderPage(route: String, params: Map<String, String>): PluginUiPage {
            val installedCards = pwaProvider().map { pwa ->
                PluginUiCard(
                    id = pwa.id,
                    title = pwa.name,
                    subtitle = pwa.startUrl,
                    badge = "Installed",
                    deepLink = "faserf-app://pwa_host?id=${pwa.id}",
                )
            }
            val templateCards = STARTER_TEMPLATES.map { tpl ->
                PluginUiCard(
                    id = tpl.id,
                    title = tpl.name,
                    subtitle = tpl.description,
                    badge = "Template",
                    actionId = "install_template:${tpl.id}",
                )
            }
            val nodes = buildList {
                if (installedCards.isNotEmpty()) {
                    add(PluginUiNode.CardGrid(title = "Installed Web Apps", columns = 3, items = installedCards))
                }
                add(PluginUiNode.CardGrid(title = "Starter Templates", columns = 2, items = templateCards))
                add(
                    PluginUiNode.ActionRow(
                        listOf(PluginUiAction(id = ACTION_LIST_TEMPLATES, label = "Add Custom URL", primary = true)),
                    ),
                )
            }
            val doc = PluginUiDocument(
                schemaVersion = "2.0",
                pluginSlug = manifest.slug,
                title = "Web Apps",
                subtitle = "Self-hosted web panels & pinned shortcuts",
                nodes = nodes,
            )
            return PluginUiPage(
                route = route,
                title = "Web Apps",
                subtitle = "${installedCards.size} installed",
                document = doc,
            )
        }
    }

    companion object {
        const val PLUGIN_SLUG = "pwa-apps"
        const val ACTION_LIST_TEMPLATES = "list_templates"
        const val SYNC_SCHEMA_VERSION = 1

        val DEFAULT_MANIFEST: PluginManifest = PluginManifest(
            slug = PLUGIN_SLUG,
            name = "Web Apps (PWA)",
            version = "2.0.0",
            schemaVersion = "2.0",
            author = "FaserF",
            description = "Generic Progressive Web App host engine with starter templates and fleet sync",
            builtin = true,
            removable = true,
            coreProtected = false,
            defaultEnabled = true,
            engine = "native:pwa-engine",
            kind = PluginKind.SYSTEM_FEATURE,
            platforms = PluginPlatform.entries,
            capabilities = listOf(
                PluginCapability.VIRTUAL_APP,
                PluginCapability.SYSTEM_FEATURE,
                PluginCapability.PWA_HOST,
                PluginCapability.HOME_SHELVES,
                PluginCapability.SEARCH_PROVIDER,
            ),
            facets = listOf(PluginFacetNames.VIRTUAL_APP),
            virtualAppId = "pwa_host",
            category = "web",
        )

        val STARTER_TEMPLATES: List<PwaStarterTemplate> = listOf(
            PwaStarterTemplate(
                id = "home-assistant",
                name = "Home Assistant",
                description = "Smart-home dashboard & control panel (enter your own instance URL)",
                category = "smart_home",
                iconKey = "home_assistant",
                themeColorHex = "#18BCF2",
                supportsTv = true,
            ),
            PwaStarterTemplate(
                id = "nextcloud",
                name = "Nextcloud",
                description = "Self-hosted files, calendars & notes (enter your own instance URL)",
                category = "productivity",
                iconKey = "nextcloud",
                themeColorHex = "#0082C9",
                supportsTv = false,
            ),
            PwaStarterTemplate(
                id = "jellyfin-web",
                name = "Jellyfin Web",
                description = "Browser-based media library portal (enter your own server URL)",
                category = "media",
                iconKey = "jellyfin",
                themeColorHex = "#00A4DC",
                supportsTv = true,
            ),
            PwaStarterTemplate(
                id = "vaultwarden",
                name = "Vaultwarden",
                description = "Self-hosted password vault web UI (enter your own instance URL)",
                category = "security",
                iconKey = "vaultwarden",
                themeColorHex = "#175DDC",
                supportsTv = false,
            ),
        )

        fun instantiateTemplate(
            template: PwaStarterTemplate,
            url: String,
            id: String? = null,
            nowMs: Long = System.currentTimeMillis(),
        ): InstalledPwa {
            val cleanUrl = url.trim()
            require(cleanUrl.startsWith("https://") || cleanUrl.startsWith("http://")) {
                "PWA URL must start with http:// or https://"
            }
            val resolvedId = id?.trim()?.ifEmpty { null } ?: PwaManifestFetcher.pwaIdFromUrl(cleanUrl)
            return InstalledPwa(
                id = resolvedId,
                name = template.name,
                shortName = template.name,
                startUrl = cleanUrl,
                scopeUrl = cleanUrl,
                themeColorHex = template.themeColorHex,
                displayMode = template.defaultDisplayMode,
                installedAtMs = nowMs,
                lastUpdatedMs = nowMs,
            )
        }

        /**
         * Exports installed PWAs into a deterministic UTF-8 JSON fleet sync envelope.
         */
        fun exportPwasJson(apps: List<InstalledPwa>, indent: Int = 2): String {
            val arr = JSONArray()
            apps.sortedBy { it.id }.forEach { arr.put(it.toJson()) }
            val envelope = JSONObject().apply {
                put("schema_version", SYNC_SCHEMA_VERSION)
                put("plugin_slug", PLUGIN_SLUG)
                put("apps", arr)
            }
            return envelope.toString(indent)
        }

        /**
         * Imports PWAs from either an envelope object (`{"apps": [...]}`) or a bare JSON array.
         */
        fun importPwasJson(rawJson: String): List<InstalledPwa> {
            val trimmed = rawJson.trim()
            val arr = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                JSONObject(trimmed).optJSONArray("apps") ?: JSONArray()
            }
            return buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(InstalledPwa.fromJson(obj))
                }
            }.sortedBy { it.id }
        }

        /**
         * Merges local and remote PWA lists using Last-Write-Wins on [InstalledPwa.lastUpdatedMs].
         */
        fun mergePwas(local: List<InstalledPwa>, remote: List<InstalledPwa>): List<InstalledPwa> {
            val merged = LinkedHashMap<String, InstalledPwa>()
            for (app in local) merged[app.id] = app
            for (app in remote) {
                val existing = merged[app.id]
                if (existing == null || app.lastUpdatedMs >= existing.lastUpdatedMs) {
                    merged[app.id] = app
                }
            }
            return merged.values.sortedBy { it.id }
        }
    }
}
