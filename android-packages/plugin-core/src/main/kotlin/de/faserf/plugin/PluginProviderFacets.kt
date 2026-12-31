// SPDX-License-Identifier: MIT
package de.faserf.plugin

import kotlinx.coroutines.CancellationException

/**
 * Canonical facet identifiers declared in v2 plugin manifests (`facets: [...]`).
 */
object PluginFacetNames {
    const val VIRTUAL_APP = "virtual_app"
    const val MEDIA_CATALOG = "media_catalog"
    const val AUDIO_SOURCE = "audio_source"
    const val SMART_HOME = "smart_home"
    const val CONNECTOR = "connector"
    const val AUTOMATION = "automation"
    const val NOTIFICATION_ASSISTANT = "notification_assistant"
    const val NOTIFICATION_SOURCE = "notification_source"
    const val HERO_CAROUSEL = "hero_carousel"
    const val UPDATE_SOURCE = "update_source"
    const val SETTINGS = "settings"
    const val INLINE_PREVIEW = "inline_preview"
}

/**
 * Server-driven or native page returned by [VirtualAppContribution.renderPage].
 */
data class PluginUiPage(
    val route: String,
    val title: String,
    val subtitle: String? = null,
    val document: PluginUiDocument? = null,
    val metadata: Map<String, String> = emptyMap(),
)

/**
 * Library entry returned by [MediaCatalogProvider.libraries].
 */
data class PluginMediaLibrary(
    val id: String,
    val name: String,
    val type: String = "mixed",
    val itemCount: Int? = null,
    val iconKey: String? = null,
)

/**
 * Media catalog item returned by [MediaCatalogProvider].
 */
data class PluginMediaItem(
    val id: String,
    val libraryId: String? = null,
    val title: String,
    val subtitle: String? = null,
    val kind: String = "movie",
    val imageUrl: String? = null,
    val durationMs: Long? = null,
    val resumePositionMs: Long = 0L,
    val deepLink: String? = null,
    val metadata: Map<String, String> = emptyMap(),
    val previewRequest: InlinePreviewRequest? = null,
)

/**
 * Resolved playable video/live stream descriptor.
 */
data class PluginMediaStream(
    val itemId: String,
    val url: String,
    val mimeType: String = "application/vnd.apple.mpegurl",
    val headers: Map<String, String> = emptyMap(),
    val isLive: Boolean = false,
    val subtitleUrls: Map<String, String> = emptyMap(),
)

/**
 * Live TV channel descriptor contributed by a [MediaCatalogProvider].
 */
data class PluginLiveChannel(
    val id: String,
    val name: String,
    val group: String? = null,
    val logoUrl: String? = null,
    val streamUrl: String? = null,
    val nowPlaying: String? = null,
)

/**
 * Audio track descriptor contributed by an [AudioSourceProvider].
 */
data class PluginAudioTrack(
    val id: String,
    val title: String,
    val artist: String = "",
    val album: String? = null,
    val durationMs: Long = 0L,
    val artworkUrl: String? = null,
    val sourcePlugin: String = "",
    val metadata: Map<String, String> = emptyMap(),
)

/**
 * Resolved playable audio stream descriptor.
 */
data class PluginAudioStream(
    val trackId: String,
    val url: String,
    val mimeType: String = "audio/mpeg",
    val bitrateKbps: Int? = null,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Plain and/or synced LRC lyrics returned by [AudioSourceProvider.lyrics].
 */
data class PluginAudioLyrics(
    val trackId: String,
    val plainText: String? = null,
    val syncedLrc: String? = null,
    val source: String? = null,
)

/**
 * Skippable sponsor/intro segment descriptor for media/audio tracks.
 */
data class PluginSponsorSegment(
    val startMs: Long,
    val endMs: Long,
    val category: String = "sponsor",
)

/**
 * Smart-home entity summary returned by [SmartHomeInterfaceProvider].
 */
data class PluginSmartHomeEntity(
    val entityId: String,
    val domain: String,
    val name: String,
    val state: String,
    val area: String? = null,
    val attributes: Map<String, Any?> = emptyMap(),
)

/**
 * Summary card contributed by a [ConnectorInterfaceProvider].
 */
data class PluginConnectorCard(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val value: String? = null,
    val badge: String? = null,
    val deepLink: String? = null,
    val accentHex: String? = null,
)

/**
 * Widget payload returned by [ConnectorInterfaceProvider.widgetData].
 */
data class PluginWidgetData(
    val widgetId: String,
    val title: String,
    val body: String = "",
    val items: List<PluginConnectorCard> = emptyList(),
    val updatedAtEpochMs: Long = 0L,
)

/**
 * Quick action shortcut contributed by a [ConnectorInterfaceProvider].
 */
data class PluginQuickAction(
    val id: String,
    val label: String,
    val iconKey: String? = null,
    val deepLink: String? = null,
    val params: Map<String, String> = emptyMap(),
)

/**
 * Automation trigger specification contributed by an [AutomationProvider].
 */
data class PluginAutomationTriggerSpec(
    val id: String,
    val name: String,
    val description: String = "",
    val params: Map<String, String> = emptyMap(),
)

/**
 * Automation action specification contributed by an [AutomationProvider].
 */
data class PluginAutomationActionSpec(
    val id: String,
    val name: String,
    val description: String = "",
    val params: Map<String, String> = emptyMap(),
)

/**
 * Facet 1: Contributes a virtual app tile, deep link, and optional page renderer.
 */
interface VirtualAppContribution {
    val appId: String
    val virtualPackage: String
    val title: String
    val iconKey: String
    val category: String
    val supportsTv: Boolean
    val supportsPhone: Boolean
    val supportsDesktop: Boolean
    val supportsWeb: Boolean
    val deepLink: String

    suspend fun renderPage(route: String, params: Map<String, String> = emptyMap()): PluginUiPage? = null
}

/**
 * Facet 2: Contributes movie, series, video, and live TV catalogs plus stream resolution.
 */
interface MediaCatalogProvider {
    suspend fun libraries(): List<PluginMediaLibrary> = emptyList()
    suspend fun browse(libraryId: String, page: Int = 0): List<PluginMediaItem> = emptyList()
    suspend fun search(query: String): List<PluginMediaItem> = emptyList()
    suspend fun itemDetails(itemId: String): PluginMediaItem? = null
    suspend fun resolveStream(itemId: String): PluginMediaStream? = null
    suspend fun watchNext(): List<PluginMediaItem> = emptyList()
    suspend fun liveTvChannels(): List<PluginLiveChannel> = emptyList()
}

/**
 * Facet 3: Contributes audio track search, stream resolution, lyrics, artwork, and scrobbling.
 */
interface AudioSourceProvider {
    suspend fun searchTracks(query: String): List<PluginAudioTrack> = emptyList()
    suspend fun resolveAudioStream(trackId: String): PluginAudioStream? = null
    suspend fun lyrics(trackId: String): PluginAudioLyrics? = null
    suspend fun artwork(trackId: String): String? = null
    suspend fun sponsorSegments(trackId: String): List<PluginSponsorSegment> = emptyList()
    suspend fun scrobble(trackId: String, positionMs: Long): Boolean = false
}

/**
 * Facet 4: Contributes smart-home entity inspection, service invocation, and dashboard routes.
 */
interface SmartHomeInterfaceProvider {
    suspend fun listEntities(domainFilter: String? = null): List<PluginSmartHomeEntity> = emptyList()
    suspend fun callService(
        domain: String,
        service: String,
        entityId: String? = null,
        data: Map<String, Any?> = emptyMap(),
    ): PluginActionResult

    suspend fun dashboardPaths(): List<String> = emptyList()
}

/**
 * Facet 5: Contributes connector summary cards, widgets, quick actions, and connector search.
 */
interface ConnectorInterfaceProvider {
    suspend fun summaryCards(): List<PluginConnectorCard> = emptyList()
    suspend fun widgetData(widgetId: String): PluginWidgetData? = null
    suspend fun quickActions(): List<PluginQuickAction> = emptyList()
    suspend fun connectorSearch(query: String): List<PluginSearchHit> = emptyList()
}

/**
 * Facet 6: Contributes automation triggers, actions, and action execution.
 */
interface AutomationProvider {
    suspend fun triggerSpecs(): List<PluginAutomationTriggerSpec> = emptyList()
    suspend fun actionSpecs(): List<PluginAutomationActionSpec> = emptyList()
    suspend fun executeAutomationAction(
        actionId: String,
        params: Map<String, Any?> = emptyMap(),
    ): PluginActionResult
}

/**
 * Aggregates composable v2 provider facets across active plugins in [registry].
 */
class OsCapabilityRegistry(
    private val registry: PluginRegistry,
    private val configStore: PluginConfigStore,
) {
    fun virtualApps(platform: PluginPlatform? = null): List<Pair<String, VirtualAppContribution>> =
        collectFacet(platform) { it.virtualAppFacet() ?: (it as? VirtualAppContribution) }

    fun mediaCatalogs(platform: PluginPlatform? = null): List<Pair<String, MediaCatalogProvider>> =
        collectFacet(platform) { it.mediaCatalogFacet() ?: (it as? MediaCatalogProvider) }

    fun audioSources(platform: PluginPlatform? = null): List<Pair<String, AudioSourceProvider>> =
        collectFacet(platform) { it.audioSourceFacet() ?: (it as? AudioSourceProvider) }

    fun smartHomeInterfaces(platform: PluginPlatform? = null): List<Pair<String, SmartHomeInterfaceProvider>> =
        collectFacet(platform) { it.smartHomeFacet() ?: (it as? SmartHomeInterfaceProvider) }

    fun connectorInterfaces(platform: PluginPlatform? = null): List<Pair<String, ConnectorInterfaceProvider>> =
        collectFacet(platform) { it.connectorFacet() ?: (it as? ConnectorInterfaceProvider) }

    fun automationProviders(platform: PluginPlatform? = null): List<Pair<String, AutomationProvider>> =
        collectFacet(platform) { it.automationFacet() ?: (it as? AutomationProvider) }

    fun notificationAssistants(platform: PluginPlatform? = null): List<Pair<String, NotificationAssistantProvider>> =
        collectFacet(platform) { it.notificationAssistantFacet() ?: (it as? NotificationAssistantProvider) }

    fun notificationSources(platform: PluginPlatform? = null): List<Pair<String, NotificationSourceProvider>> =
        collectFacet(platform) { it.notificationSourceFacet() ?: (it as? NotificationSourceProvider) }

    fun updateSources(platform: PluginPlatform? = null): List<Pair<String, UpdateSourceProvider>> =
        collectFacet(platform) { it.updateSourceFacet() ?: (it as? UpdateSourceProvider) }

    fun settingsProviders(platform: PluginPlatform? = null): List<Pair<String, PluginSettingsProvider>> =
        collectFacet(platform) { it.settingsFacet() ?: (it as? PluginSettingsProvider) }

    fun inlinePreviewProviders(platform: PluginPlatform? = null): List<Pair<String, InlinePreviewProvider>> =
        collectFacet(platform) { it.inlinePreviewFacet() ?: (it as? InlinePreviewProvider) }

    suspend fun allWatchNext(platform: PluginPlatform? = null): List<PluginMediaItem> =
        aggregateIsolated(mediaCatalogs(platform)) { _, provider -> provider.watchNext() }

    suspend fun allLiveTvChannels(platform: PluginPlatform? = null): List<PluginLiveChannel> =
        aggregateIsolated(mediaCatalogs(platform)) { _, provider -> provider.liveTvChannels() }

    suspend fun searchMedia(query: String, platform: PluginPlatform? = null): List<PluginMediaItem> {
        val term = query.trim()
        if (term.isEmpty()) return emptyList()
        return aggregateIsolated(mediaCatalogs(platform)) { _, provider -> provider.search(term) }
    }

    suspend fun searchAudioTracks(query: String, platform: PluginPlatform? = null): List<PluginAudioTrack> {
        val term = query.trim()
        if (term.isEmpty()) return emptyList()
        return aggregateIsolated(audioSources(platform)) { _, provider -> provider.searchTracks(term) }
    }

    suspend fun listAllSmartHomeEntities(
        domainFilter: String? = null,
        platform: PluginPlatform? = null,
    ): List<PluginSmartHomeEntity> =
        aggregateIsolated(smartHomeInterfaces(platform)) { _, provider -> provider.listEntities(domainFilter) }

    suspend fun allConnectorCards(platform: PluginPlatform? = null): List<PluginConnectorCard> =
        aggregateIsolated(connectorInterfaces(platform)) { _, provider -> provider.summaryCards() }

    suspend fun allQuickActions(platform: PluginPlatform? = null): List<PluginQuickAction> =
        aggregateIsolated(connectorInterfaces(platform)) { _, provider -> provider.quickActions() }

    suspend fun allTriggerSpecs(platform: PluginPlatform? = null): List<PluginAutomationTriggerSpec> =
        aggregateIsolated(automationProviders(platform)) { _, provider -> provider.triggerSpecs() }

    suspend fun allActionSpecs(platform: PluginPlatform? = null): List<PluginAutomationActionSpec> =
        aggregateIsolated(automationProviders(platform)) { _, provider -> provider.actionSpecs() }

    private fun <T> collectFacet(
        platform: PluginPlatform?,
        extractor: (LauncherPlugin) -> T?,
    ): List<Pair<String, T>> = buildList {
        for (plugin in registry.activePlugins(configStore, platform)) {
            val facet = extractor(plugin)
            if (facet != null) add(plugin.manifest.slug to facet)
        }
    }

    private suspend fun <F, R> aggregateIsolated(
        providers: List<Pair<String, F>>,
        block: suspend (String, F) -> List<R>,
    ): List<R> = buildList {
        for ((slug, provider) in providers) {
            try {
                addAll(block(slug, provider))
            } catch (ex: CancellationException) {
                throw ex
            } catch (_: Exception) {
                // Isolate failing facet providers so healthy plugins continue serving results.
            }
        }
    }
}
