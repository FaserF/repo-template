// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.json.JSONArray
import org.json.JSONObject

/**
 * Adapter wrapping a sandboxed JS plugin source file as a full v2 [LauncherPlugin].
 * Any facet declared via `manifest.facets` (or corresponding [PluginCapability]) is exposed
 * automatically and dispatched through [SandboxedPluginRuntime] with full domain/quota isolation.
 */
class SandboxedLauncherPlugin(
    override val manifest: PluginManifest,
    private val source: String,
    private val runtime: SandboxedPluginRuntime = SandboxedPluginRuntime(),
) : LauncherPlugin {

    private fun declaresFacet(facetName: String, capability: PluginCapability): Boolean =
        manifest.facets.any { it.equals(facetName, ignoreCase = true) } || capability in manifest.capabilities

    override suspend fun checkHealth(): PluginHealthReport {
        val started = System.currentTimeMillis()
        val result = runtime.executeHook(manifest, source, PluginHook.ON_SETTINGS_CHANGED)
        val latency = (System.currentTimeMillis() - started).coerceAtLeast(0L)
        return result.fold(
            onSuccess = {
                PluginHealthReport(
                    slug = manifest.slug,
                    status = PluginHealthStatus.HEALTHY,
                    message = it.optCleanString("message") ?: "ok",
                    latencyMs = latency,
                )
            },
            onFailure = { err ->
                PluginHealthReport(
                    slug = manifest.slug,
                    status = PluginHealthStatus.UNAVAILABLE,
                    message = err.message ?: err::class.simpleName.orEmpty(),
                    latencyMs = latency,
                )
            },
        )
    }

    override suspend fun homeShelves(): List<PluginShelf> {
        val json = runtime.executeHook(manifest, source, PluginHook.ON_HOME_SHELVES).getOrNull() ?: return emptyList()
        val arr = json.optJSONArray("shelves") ?: json.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val items = obj.optJSONArray("items").toShelfItems()
                add(
                    PluginShelf(
                        id = obj.optCleanString("id") ?: "${manifest.slug}_shelf_$i",
                        title = obj.optCleanString("title") ?: manifest.name,
                        items = items,
                        layout = obj.optCleanString("layout") ?: "row",
                    ),
                )
            }
        }
    }

    override suspend fun search(query: String): List<PluginSearchHit> {
        val ctx = JSONObject().put("query", query)
        val json = runtime.executeHook(manifest, source, PluginHook.ON_SEARCH, ctx).getOrNull() ?: return emptyList()
        return json.optJSONArray("items").toSearchHits(manifest.slug)
    }

    override suspend fun executeAction(actionId: String, params: Map<String, Any?>): PluginActionResult {
        val ctx = JSONObject()
            .put("actionId", actionId)
            .put("params", JSONObject().apply { params.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } })
        val result = runtime.executeHook(manifest, source, PluginHook.ON_ACTION, ctx)
        return result.fold(
            onSuccess = {
                PluginActionResult(
                    success = it.optBoolean("success", true),
                    message = it.optCleanString("message").orEmpty(),
                    deepLink = it.optCleanString("deep_link") ?: it.optCleanString("deepLink"),
                )
            },
            onFailure = { err ->
                PluginActionResult(success = false, message = err.message ?: "Action failed")
            },
        )
    }

    override fun virtualAppFacet(): VirtualAppContribution? {
        if (!declaresFacet(PluginFacetNames.VIRTUAL_APP, PluginCapability.VIRTUAL_APP)) return null
        val appId = manifest.virtualAppId ?: manifest.slug.replace('-', '_')
        return object : VirtualAppContribution {
            override val appId: String = appId
            override val virtualPackage: String = "de.faserf.virtual.plugin.${appId.replace('_', '.')}"
            override val title: String = manifest.name
            override val iconKey: String = appId
            override val category: String = manifest.category
            override val supportsTv: Boolean = manifest.supportsPlatform(PluginPlatform.ANDROID_TV)
            override val supportsPhone: Boolean = manifest.supportsPlatform(PluginPlatform.ANDROID_PHONE)
            override val supportsDesktop: Boolean = manifest.supportsPlatform(PluginPlatform.WINDOWS)
            override val supportsWeb: Boolean = manifest.supportsPlatform(PluginPlatform.WEB)
            override val deepLink: String = "faserf-app://$appId"

            override suspend fun renderPage(route: String, params: Map<String, String>): PluginUiPage? {
                val ctx = JSONObject()
                    .put("route", route)
                    .put("params", JSONObject(params))
                val json = runtime.executeHook(manifest, source, PluginHook.ON_VIRTUAL_APP_PAGE, ctx)
                    .getOrNull() ?: return null
                if (json.length() == 0) return null
                val doc = json.optJSONObject("document")?.let { PluginUiDslCodec.parse(it.toString()) }
                return PluginUiPage(
                    route = json.optCleanString("route") ?: route,
                    title = json.optCleanString("title") ?: manifest.name,
                    subtitle = json.optCleanString("subtitle"),
                    document = doc,
                    metadata = json.optJSONObject("metadata").toStringMap(),
                )
            }
        }
    }

    override fun mediaCatalogFacet(): MediaCatalogProvider? {
        if (!declaresFacet(PluginFacetNames.MEDIA_CATALOG, PluginCapability.CINEMA_SOURCE)) return null
        return object : MediaCatalogProvider {
            override suspend fun browse(libraryId: String, page: Int): List<PluginMediaItem> {
                val ctx = JSONObject().put("libraryId", libraryId).put("page", page)
                val json = runtime.executeHook(manifest, source, PluginHook.ON_MEDIA_BROWSE, ctx)
                    .getOrNull() ?: return emptyList()
                return json.optJSONArray("items").toMediaItems(libraryId)
            }

            override suspend fun resolveStream(itemId: String): PluginMediaStream? {
                val ctx = JSONObject().put("itemId", itemId)
                val json = runtime.executeHook(manifest, source, PluginHook.ON_MEDIA_RESOLVE_STREAM, ctx)
                    .getOrNull() ?: return null
                val url = json.optCleanString("url") ?: return null
                return PluginMediaStream(
                    itemId = json.optCleanString("item_id") ?: itemId,
                    url = url,
                    mimeType = json.optCleanString("mime_type") ?: "application/vnd.apple.mpegurl",
                    headers = json.optJSONObject("headers").toStringMap(),
                    isLive = json.optBoolean("is_live", false),
                    subtitleUrls = json.optJSONObject("subtitle_urls").toStringMap(),
                )
            }
        }
    }

    override fun audioSourceFacet(): AudioSourceProvider? {
        if (!declaresFacet(PluginFacetNames.AUDIO_SOURCE, PluginCapability.AUDIO_SOURCE)) return null
        return object : AudioSourceProvider {
            override suspend fun searchTracks(query: String): List<PluginAudioTrack> {
                val ctx = JSONObject().put("query", query)
                val json = runtime.executeHook(manifest, source, PluginHook.ON_AUDIO_SEARCH, ctx)
                    .getOrNull() ?: return emptyList()
                return json.optJSONArray("items").toAudioTracks(manifest.slug)
            }

            override suspend fun resolveAudioStream(trackId: String): PluginAudioStream? {
                val ctx = JSONObject().put("trackId", trackId)
                val json = runtime.executeHook(manifest, source, PluginHook.ON_AUDIO_RESOLVE_STREAM, ctx)
                    .getOrNull() ?: return null
                val url = json.optCleanString("url") ?: return null
                return PluginAudioStream(
                    trackId = json.optCleanString("track_id") ?: trackId,
                    url = url,
                    mimeType = json.optCleanString("mime_type") ?: "audio/mpeg",
                    bitrateKbps = if (json.has("bitrate_kbps") && !json.isNull("bitrate_kbps")) {
                        json.optInt("bitrate_kbps")
                    } else null,
                    headers = json.optJSONObject("headers").toStringMap(),
                )
            }
        }
    }

    override fun smartHomeFacet(): SmartHomeInterfaceProvider? {
        if (!declaresFacet(PluginFacetNames.SMART_HOME, PluginCapability.SMART_HOME_INTERFACE)) return null
        return object : SmartHomeInterfaceProvider {
            override suspend fun listEntities(domainFilter: String?): List<PluginSmartHomeEntity> {
                val ctx = JSONObject().put("domainFilter", domainFilter.orEmpty())
                val json = runtime.executeHook(manifest, source, PluginHook.ON_SMARTHOME_ENTITIES, ctx)
                    .getOrNull() ?: return emptyList()
                val arr = json.optJSONArray("entities") ?: json.optJSONArray("items") ?: return emptyList()
                return buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val entityId = obj.optCleanString("entity_id") ?: obj.optCleanString("id") ?: continue
                        val domain = obj.optCleanString("domain") ?: entityId.substringBefore('.')
                        add(
                            PluginSmartHomeEntity(
                                entityId = entityId,
                                domain = domain,
                                name = obj.optCleanString("name") ?: entityId,
                                state = obj.optString("state", "unknown"),
                                area = obj.optCleanString("area"),
                            ),
                        )
                    }
                }
            }

            override suspend fun callService(
                domain: String,
                service: String,
                entityId: String?,
                data: Map<String, Any?>,
            ): PluginActionResult {
                val ctx = JSONObject()
                    .put("domain", domain)
                    .put("service", service)
                    .put("entityId", entityId.orEmpty())
                    .put("data", JSONObject().apply { data.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } })
                return runtime.executeHook(manifest, source, PluginHook.ON_SMARTHOME_CALL, ctx).fold(
                    onSuccess = {
                        PluginActionResult(
                            success = it.optBoolean("success", true),
                            message = it.optCleanString("message").orEmpty(),
                        )
                    },
                    onFailure = { err ->
                        PluginActionResult(success = false, message = err.message ?: "Service call failed")
                    },
                )
            }
        }
    }

    override fun connectorFacet(): ConnectorInterfaceProvider? {
        if (!declaresFacet(PluginFacetNames.CONNECTOR, PluginCapability.CONNECTOR_INTERFACE)) return null
        return object : ConnectorInterfaceProvider {
            override suspend fun summaryCards(): List<PluginConnectorCard> {
                val json = runtime.executeHook(manifest, source, PluginHook.ON_CONNECTOR_CARDS)
                    .getOrNull() ?: return emptyList()
                val arr = json.optJSONArray("cards") ?: json.optJSONArray("items") ?: return emptyList()
                return buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optCleanString("id") ?: continue
                        add(
                            PluginConnectorCard(
                                id = id,
                                title = obj.optCleanString("title") ?: id,
                                subtitle = obj.optCleanString("subtitle"),
                                value = obj.optCleanString("value"),
                                badge = obj.optCleanString("badge"),
                                deepLink = obj.optCleanString("deep_link") ?: obj.optCleanString("deepLink"),
                                accentHex = obj.optCleanString("accent_hex"),
                            ),
                        )
                    }
                }
            }
        }
    }

    override fun automationFacet(): AutomationProvider? {
        if (!declaresFacet(PluginFacetNames.AUTOMATION, PluginCapability.AUTOMATION_ACTIONS)) return null
        return object : AutomationProvider {
            override suspend fun executeAutomationAction(
                actionId: String,
                params: Map<String, Any?>,
            ): PluginActionResult = executeAction(actionId, params)
        }
    }

    override fun settingsFacet(): PluginSettingsProvider? {
        val rawPlacement = manifest.settingsPlacement ?: if (manifest.settingsUi.isNotEmpty()) {
            PluginSettingsPlacement()
        } else {
            return null
        }
        val enforcedPlacement = PluginSettingsTrustPolicy.enforcePlacement(manifest, rawPlacement)
        return object : PluginSettingsProvider {
            override fun placement(): PluginSettingsPlacement = enforcedPlacement

            override fun buildSettingsContributions(host: LauncherPluginHost): List<PluginSettingsContribution> {
                val contribution = PluginSettingsContribution(
                    id = "main",
                    pluginSlug = manifest.slug,
                    placement = enforcedPlacement,
                    title = enforcedPlacement.title ?: manifest.name,
                    subtitle = enforcedPlacement.subtitle ?: manifest.description.ifBlank { null },
                    iconKey = enforcedPlacement.iconKey ?: "extension",
                    keywords = enforcedPlacement.keywords,
                    isCommunityPlugin = PluginSettingsTrustPolicy.isCommunity(manifest),
                    uiNodes = manifest.settingsUi,
                )
                return listOf(PluginSettingsTrustPolicy.enforceContribution(manifest, contribution))
            }

            override suspend fun onAction(actionId: String, params: Map<String, Any?>): PluginActionResult =
                executeAction(actionId, params)
        }
    }

    override fun inlinePreviewFacet(): InlinePreviewProvider? {
        if (!declaresFacet(PluginFacetNames.INLINE_PREVIEW, PluginCapability.INLINE_PREVIEW)) return null
        return object : InlinePreviewProvider {
            override val providerSlug: String = manifest.slug

            override fun canHandle(request: InlinePreviewRequest): Boolean =
                request.sourcePlugin.isBlank() || request.sourcePlugin.equals(manifest.slug, ignoreCase = true)

            override suspend fun resolvePreview(request: InlinePreviewRequest): InlinePreviewSpec? {
                val json = runtime.executeHook(manifest, source, PluginHook.ON_INLINE_PREVIEW_RESOLVE, request.toJson())
                    .getOrNull() ?: return null
                return InlinePreviewSpec.fromJson(json, defaultProviderSlug = manifest.slug)
            }
        }
    }

    override fun updateSourceFacet(): UpdateSourceProvider? {
        if (!declaresFacet(PluginFacetNames.UPDATE_SOURCE, PluginCapability.UPDATE_SOURCE)) return null
        return object : UpdateSourceProvider {
            override val providerId: String = manifest.slug
            override val displayName: String = manifest.name
            override val defaultCategoryId: String = manifest.category.ifBlank { "custom" }
            override val defaultCategoryLabel: String = manifest.name

            override fun capabilities(): PluginUpdateSourceCapabilities = PluginUpdateSourceCapabilities(
                canInstall = true,
                canSkip = true,
                canCancel = true,
                supportsReleaseNotes = true,
            )

            override suspend fun checkUpdates(contextJson: String): List<String> {
                val ctx = runCatching { JSONObject(contextJson) }.getOrDefault(JSONObject())
                val json = runtime.executeHook(manifest, source, PluginHook.ON_UPDATE_CHECK, ctx)
                    .getOrNull() ?: return emptyList()
                val arr = json.optJSONArray("items") ?: return emptyList()
                return buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { add(it.toString()) }
                    }
                }
            }

            override suspend fun installUpdate(itemId: String, optionsJson: String): PluginUpdateActionResult =
                invokeUpdateHook(PluginHook.ON_UPDATE_INSTALL, itemId, optionsJson)

            override suspend fun skipUpdate(itemId: String): PluginUpdateActionResult =
                invokeUpdateHook(PluginHook.ON_UPDATE_SKIP, itemId, "{}")

            override suspend fun clearSkip(itemId: String): PluginUpdateActionResult =
                invokeUpdateHook(PluginHook.ON_UPDATE_CLEAR_SKIP, itemId, "{}")

            override suspend fun cancelUpdate(itemId: String): PluginUpdateActionResult =
                invokeUpdateHook(PluginHook.ON_UPDATE_CANCEL, itemId, "{}")

            override suspend fun fetchReleaseNotes(itemId: String): String? {
                val ctx = JSONObject().put("item_id", itemId)
                val json = runtime.executeHook(manifest, source, PluginHook.ON_UPDATE_RELEASE_NOTES, ctx)
                    .getOrNull() ?: return null
                return json.optCleanString("markdown") ?: json.optCleanString("release_notes")
            }

            private suspend fun invokeUpdateHook(
                hook: PluginHook,
                itemId: String,
                optionsJson: String,
            ): PluginUpdateActionResult {
                val opts = runCatching { JSONObject(optionsJson) }.getOrDefault(JSONObject())
                val ctx = JSONObject().put("item_id", itemId).put("options", opts)
                return runtime.executeHook(manifest, source, hook, ctx).fold(
                    onSuccess = {
                        PluginUpdateActionResult(
                            ok = it.optBoolean("ok", true),
                            message = it.optCleanString("message").orEmpty(),
                            error = it.optCleanString("error").orEmpty(),
                            dataJson = it.optJSONObject("data")?.toString() ?: "{}",
                        )
                    },
                    onFailure = { err ->
                        PluginUpdateActionResult(ok = false, error = err.message ?: "Hook execution failed")
                    },
                )
            }
        }
    }

    private fun JSONArray?.toShelfItems(): List<PluginShelfItem> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) {
                val o = optJSONObject(i) ?: continue
                val id = o.optCleanString("id") ?: continue
                add(
                    PluginShelfItem(
                        id = id,
                        title = o.optCleanString("title") ?: id,
                        subtitle = o.optCleanString("subtitle"),
                        imageUrl = o.optCleanString("image_url") ?: o.optCleanString("imageUrl"),
                        deepLink = o.optCleanString("deep_link") ?: o.optCleanString("deepLink"),
                        badge = o.optCleanString("badge"),
                    ),
                )
            }
        }
    }

    private fun JSONArray?.toSearchHits(slug: String): List<PluginSearchHit> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) {
                val o = optJSONObject(i) ?: continue
                val id = o.optCleanString("id") ?: continue
                add(
                    PluginSearchHit(
                        id = id,
                        pluginSlug = slug,
                        title = o.optCleanString("title") ?: id,
                        subtitle = o.optCleanString("subtitle"),
                        imageUrl = o.optCleanString("image_url") ?: o.optCleanString("imageUrl"),
                        deepLink = o.optCleanString("deep_link") ?: o.optCleanString("deepLink"),
                        kind = o.optCleanString("kind") ?: "item",
                        score = o.optDouble("score", 0.0),
                    ),
                )
            }
        }
    }

    private fun JSONArray?.toMediaItems(defaultLibraryId: String): List<PluginMediaItem> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) {
                val o = optJSONObject(i) ?: continue
                val id = o.optCleanString("id") ?: continue
                add(
                    PluginMediaItem(
                        id = id,
                        libraryId = o.optCleanString("library_id") ?: defaultLibraryId,
                        title = o.optCleanString("title") ?: id,
                        subtitle = o.optCleanString("subtitle"),
                        kind = o.optCleanString("kind") ?: "movie",
                        imageUrl = o.optCleanString("image_url") ?: o.optCleanString("imageUrl"),
                        deepLink = o.optCleanString("deep_link") ?: o.optCleanString("deepLink"),
                        previewRequest = o.optJSONObject("preview_request")?.let(InlinePreviewRequest::fromJson),
                    ),
                )
            }
        }
    }

    private fun JSONArray?.toAudioTracks(slug: String): List<PluginAudioTrack> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) {
                val o = optJSONObject(i) ?: continue
                val id = o.optCleanString("id") ?: continue
                add(
                    PluginAudioTrack(
                        id = id,
                        title = o.optCleanString("title") ?: id,
                        artist = o.optCleanString("artist").orEmpty(),
                        album = o.optCleanString("album"),
                        durationMs = o.optLong("duration_ms", 0L),
                        artworkUrl = o.optCleanString("artwork_url") ?: o.optCleanString("artworkUrl"),
                        sourcePlugin = slug,
                    ),
                )
            }
        }
    }
}
