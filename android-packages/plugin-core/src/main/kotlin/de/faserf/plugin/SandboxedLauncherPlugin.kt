// SPDX-License-Identifier: MIT
package de.faserf.plugin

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
    private val contextProvider: () -> JSONObject = { JSONObject() },
    private val isEnabledProvider: () -> Boolean = { true },
) : LauncherPlugin {

    private fun declaresFacet(facetName: String, capability: PluginCapability, vararg aliases: String): Boolean {
        val names = buildList {
            add(facetName)
            addAll(aliases)
        }
        return manifest.facets.any { declared -> names.any { declared.equals(it, ignoreCase = true) } } ||
            capability in manifest.capabilities
    }

    private fun mergeContext(extra: JSONObject = JSONObject()): JSONObject {
        val base = runCatching { contextProvider() }.getOrDefault(JSONObject())
        val merged = JSONObject(base.toString())
        if (!merged.has("slug")) merged.put("slug", manifest.slug)
        if (!merged.has("version")) merged.put("version", manifest.version)
        if (!merged.has("enabled")) merged.put("enabled", isEnabledProvider())
        for (key in extra.keys()) {
            merged.put(key, extra.opt(key))
        }
        return merged
    }

    override suspend fun checkHealth(): PluginHealthReport {
        if (!isEnabledProvider()) {
            return PluginHealthReport(manifest.slug, PluginHealthStatus.DISABLED, "Disabled by user")
        }
        if (source.isBlank()) {
            return PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY, "Declarative plugin ready")
        }
        val started = System.currentTimeMillis()
        val result = runtime.executeHook(manifest, source, PluginHook.ON_SETTINGS_CHANGED, mergeContext())
        val latency = (System.currentTimeMillis() - started).coerceAtLeast(0L)
        return result.fold(
            onSuccess = { json ->
                val status = when (json.optCleanString("status")?.lowercase()) {
                    "degraded" -> PluginHealthStatus.DEGRADED
                    "unavailable", "error" -> PluginHealthStatus.UNAVAILABLE
                    "disabled" -> PluginHealthStatus.DISABLED
                    else -> PluginHealthStatus.HEALTHY
                }
                PluginHealthReport(
                    slug = manifest.slug,
                    status = status,
                    message = json.optCleanString("message") ?: "ok",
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
        if (!isEnabledProvider() || source.isBlank()) return emptyList()
        val json = runtime.executeHook(manifest, source, PluginHook.ON_HOME_SHELVES, mergeContext())
            .getOrNull() ?: return emptyList()
        val arr = json.optJSONArray("shelves") ?: json.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val items = obj.optJSONArray("items").toPluginShelfItems()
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
        if (!isEnabledProvider() || source.isBlank() || query.isBlank()) return emptyList()
        val ctx = mergeContext(JSONObject().put("query", query))
        val json = runtime.executeHook(manifest, source, PluginHook.ON_SEARCH, ctx).getOrNull() ?: return emptyList()
        val arr = json.optJSONArray("items")
            ?: json.optJSONArray("results")
            ?: json.optJSONArray("hits")
            ?: json.optJSONArray("value")
        return arr.toPluginSearchHits(manifest.slug)
    }

    override suspend fun executeAction(actionId: String, params: Map<String, Any?>): PluginActionResult {
        if (!isEnabledProvider()) {
            return PluginActionResult(success = false, message = "Plugin '${manifest.name}' is disabled.")
        }
        if (source.isBlank()) {
            return PluginActionResult(success = false, message = "Plugin '${manifest.name}' defines no script.")
        }
        val paramsJson = JSONObject().apply { params.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }
        val ctx = mergeContext(JSONObject().put("actionId", actionId).put("params", paramsJson))
        val initial = runtime.executeHook(manifest, source, PluginHook.ON_ACTION, ctx)
        val result = if (
            initial.isSuccess &&
            actionId.contains('.') &&
            initial.getOrNull()?.optCleanString("error")?.startsWith("Unsupported action") == true
        ) {
            val shortId = actionId.substringAfterLast('.')
            runtime.executeHook(manifest, source, PluginHook.ON_ACTION, mergeContext(JSONObject().put("actionId", shortId).put("params", paramsJson)))
        } else {
            initial
        }
        return result.fold(
            onSuccess = { json ->
                val ok = when {
                    json.has("success") -> json.optBoolean("success", true)
                    json.has("ok") -> json.optBoolean("ok", true)
                    else -> true
                }
                val data = json.optJSONObject("data")?.toPluginAnyMap() ?: json.toPluginAnyMap()
                PluginActionResult(
                    success = ok,
                    message = json.optCleanString("message")
                        ?: json.optCleanString("error")
                        ?: json.optCleanString("status").orEmpty(),
                    data = data,
                    deepLink = json.optCleanString("deep_link") ?: json.optCleanString("deepLink"),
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
                val ctx = mergeContext(JSONObject().put("route", route).put("params", JSONObject(params)))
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
                val ctx = mergeContext(JSONObject().put("libraryId", libraryId).put("page", page))
                val json = runtime.executeHook(manifest, source, PluginHook.ON_MEDIA_BROWSE, ctx)
                    .getOrNull() ?: return emptyList()
                return json.optJSONArray("items").toPluginMediaItems(libraryId)
            }

            override suspend fun resolveStream(itemId: String): PluginMediaStream? {
                val ctx = mergeContext(JSONObject().put("itemId", itemId))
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
                val ctx = mergeContext(JSONObject().put("query", query))
                val json = runtime.executeHook(manifest, source, PluginHook.ON_AUDIO_SEARCH, ctx)
                    .getOrNull() ?: return emptyList()
                return json.optJSONArray("items").toPluginAudioTracks(manifest.slug)
            }

            override suspend fun resolveAudioStream(trackId: String): PluginAudioStream? {
                val ctx = mergeContext(JSONObject().put("trackId", trackId))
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
                val ctx = mergeContext(JSONObject().put("domainFilter", domainFilter.orEmpty()))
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
                val extra = JSONObject()
                    .put("domain", domain)
                    .put("service", service)
                    .put("entityId", entityId.orEmpty())
                    .put("data", JSONObject().apply { data.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } })
                return runtime.executeHook(manifest, source, PluginHook.ON_SMARTHOME_CALL, mergeContext(extra)).fold(
                    onSuccess = {
                        PluginActionResult(
                            success = if (it.has("success")) it.optBoolean("success", true) else it.optBoolean("ok", true),
                            message = it.optCleanString("message") ?: it.optCleanString("error").orEmpty(),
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
        if (!declaresFacet(PluginFacetNames.CONNECTOR, PluginCapability.CONNECTOR_INTERFACE, "connector_interface")) {
            return null
        }
        return object : ConnectorInterfaceProvider {
            override suspend fun summaryCards(): List<PluginConnectorCard> {
                val json = runtime.executeHook(manifest, source, PluginHook.ON_CONNECTOR_CARDS, mergeContext())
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
                                subtitle = obj.optCleanString("subtitle") ?: obj.optCleanString("summary"),
                                value = obj.optCleanString("value") ?: obj.optCleanString("status"),
                                badge = obj.optCleanString("badge") ?: obj.optCleanString("status"),
                                deepLink = obj.optCleanString("deep_link") ?: obj.optCleanString("deepLink"),
                                accentHex = obj.optCleanString("accent_hex"),
                            ),
                        )
                    }
                }
            }

            override suspend fun connectorSearch(query: String): List<PluginSearchHit> =
                if (PluginCapability.SEARCH_PROVIDER in manifest.capabilities ||
                    manifest.facets.any { it.equals("search_provider", ignoreCase = true) }
                ) {
                    search(query)
                } else {
                    emptyList()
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

    override fun notificationAssistantFacet(): NotificationAssistantProvider? {
        if (!declaresFacet(PluginFacetNames.NOTIFICATION_ASSISTANT, PluginCapability.NOTIFICATION_ASSISTANT)) return null
        return buildSandboxedNotificationAssistantFacet(manifest, source, runtime, ::mergeContext)
    }

    override fun notificationSourceFacet(): NotificationSourceProvider? {
        if (!declaresFacet(PluginFacetNames.NOTIFICATION_SOURCE, PluginCapability.NOTIFICATION_SOURCE)) return null
        return buildSandboxedNotificationSourceFacet(manifest, source, runtime, ::mergeContext)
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
                val json = runtime.executeHook(
                    manifest,
                    source,
                    PluginHook.ON_INLINE_PREVIEW_RESOLVE,
                    mergeContext(request.toJson()),
                ).getOrNull() ?: return null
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
                val ctx = mergeContext(runCatching { JSONObject(contextJson) }.getOrDefault(JSONObject()))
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
                val ctx = mergeContext(JSONObject().put("item_id", itemId))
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
                val ctx = mergeContext(JSONObject().put("item_id", itemId).put("options", opts))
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
}
