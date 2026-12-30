// SPDX-License-Identifier: MIT
package de.faserf.updater

import de.faserf.plugin.PluginUpdateActionResult
import de.faserf.plugin.PluginUpdateSourceCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/** Configured Jellyfin server endpoint monitored by [JellyfinUpdateProvider]. */
data class JellyfinServerEndpoint(
    val serverId: String,
    val name: String,
    val baseUrl: String,
    val apiKey: String,
)

/** Configuration snapshot for [JellyfinUpdateProvider]. */
data class JellyfinUpdateProviderConfig(
    val servers: List<JellyfinServerEndpoint> = emptyList(),
    val checkServerUpdate: Boolean = true,
    val autoRestartAfterUpdate: Boolean = false,
    val includeUpToDate: Boolean = false,
    val pluginExcludeGlobs: List<String> = emptyList(),
)

/**
 * Centralized native update provider for Jellyfin plugins (`GET /Plugins` vs `GET /Packages`)
 * and optional Jellyfin Server release checks (`GET /System/Info` vs GitHub latest release).
 *
 * Uses `origin = "jellyfin"` (non-HA) so items can be exported loop-safely as HA `update.*` entities.
 */
class JellyfinUpdateProvider(
    private val http: OkHttpClient,
    private val githubReleaseUrl: String = GITHUB_LATEST_URL,
    private val configProvider: () -> JellyfinUpdateProviderConfig,
) : NativeUpdateProvider {

    override val providerId: String = PROVIDER_ID
    override val displayName: String = "Jellyfin"
    override val origin: String = ORIGIN
    override val categories: List<UpdateCategoryMeta> = listOf(
        UpdateCategoryMeta(
            id = UpdateCategoryIds.JELLYFIN,
            label = "Jellyfin",
            iconKey = "jellyfin",
            sortOrder = 85,
        ),
    )

    private val skippedVersions = ConcurrentHashMap<String, String>()
    private val _liveItems = MutableSharedFlow<List<ManagedUpdateItem>>(extraBufferCapacity = 16)

    override fun capabilities(): PluginUpdateSourceCapabilities = PluginUpdateSourceCapabilities(
        canInstall = true,
        canSkip = true,
        canCancel = false,
        canRefreshItem = true,
        supportsBackup = false,
        supportsReleaseNotes = true,
        supportsSpecificVersion = true,
        supportsLiveStream = false,
    )

    override fun liveUpdates(): Flow<List<ManagedUpdateItem>> = _liveItems.asSharedFlow()

    override suspend fun checkUpdates(context: UpdateCheckContext): List<ManagedUpdateItem> = withContext(Dispatchers.IO) {
        val cfg = configProvider()
        val servers = deduplicateServers(cfg.servers)
        if (servers.isEmpty()) return@withContext emptyList()
        val latestServerRel = if (cfg.checkServerUpdate) fetchLatestServerRelease() else null
        val seenRemoteIds = mutableSetOf<String>()
        buildList {
            for (srv in servers) {
                val base = normUrl(srv.baseUrl)
                val infoRaw = fetchString("$base/System/Info", srv.apiKey)
                val remoteId = infoRaw?.let { runCatching { JSONObject(it).optString("Id").trim() }.getOrNull() }.orEmpty()
                if (remoteId.isNotEmpty() && !seenRemoteIds.add(remoteId.lowercase())) continue
                addAll(checkSingleServer(srv, cfg, latestServerRel, infoRaw))
            }
        }
    }

    override suspend fun installUpdate(
        item: ManagedUpdateItem,
        backup: Boolean?,
        version: String?,
    ): PluginUpdateActionResult = withContext(Dispatchers.IO) {
        if (item.kind == UpdateTargetKind.JELLYFIN_SERVER) {
            return@withContext PluginUpdateActionResult(ok = false, error = "Jellyfin server updates must be applied on the host/container")
        }
        val cfg = configProvider()
        val server = findServer(cfg.servers, item.metadata["server_id"].orEmpty(), item.metadata["server_url"].orEmpty())
            ?: return@withContext PluginUpdateActionResult(ok = false, error = "Jellyfin server configuration not found")

        val pluginName = item.metadata["plugin_name"].orEmpty().ifBlank { item.packageName.ifBlank { item.title } }
        val pluginGuid = item.metadata["plugin_guid"].orEmpty()
        val targetVer = version?.takeIf { it.isNotBlank() } ?: item.latestVersion
        val repoUrl = item.metadata["repository_url"].orEmpty().ifBlank { item.sourceRef }
        val query = buildList {
            if (pluginGuid.isNotBlank()) add("assemblyGuid=${urlEncode(pluginGuid)}")
            if (targetVer.isNotBlank()) add("version=${urlEncode(targetVer)}")
            if (repoUrl.isNotBlank()) add("repositoryUrl=${urlEncode(repoUrl)}")
        }.joinToString("&")
        val suffix = if (query.isNotEmpty()) "?$query" else ""
        val url = "${normUrl(server.baseUrl)}/Packages/Installed/${urlEncodePathSegment(pluginName)}$suffix"

        val req = Request.Builder().url(url).applyAuth(server.apiKey).post(ByteArray(0).toRequestBody(null)).build()
        val failureDetail = runCatching {
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) null
                else {
                    val errBody = runCatching { resp.body?.string().orEmpty().trim().take(240) }.getOrDefault("")
                    if (errBody.isNotEmpty()) "HTTP ${resp.code}: $errBody" else "HTTP ${resp.code}"
                }
            }
        }.getOrElse { err -> err.message ?: err::class.java.simpleName }
        if (failureDetail != null) {
            val errMsg = "Jellyfin install failed for $pluginName ($failureDetail)"
            _liveItems.tryEmit(listOf(item.copy(phase = InstallPhase.FAILED, error = errMsg, updatedAtMs = System.currentTimeMillis())))
            return@withContext PluginUpdateActionResult(ok = false, error = errMsg)
        }

        val updated = item.copy(phase = InstallPhase.RESTART_REQUIRED, hasUpdate = false, installedVersion = targetVer.ifBlank { item.installedVersion }, updatedAtMs = System.currentTimeMillis())
        _liveItems.tryEmit(listOf(updated))

        val restarted = if (cfg.autoRestartAfterUpdate) restartServer(server).ok else false
        PluginUpdateActionResult(
            ok = true,
            message = "Installed $pluginName $targetVer. Restart required.",
            dataJson = JSONObject().put("restart_required", true).put("restarted", restarted).toString(),
        )
    }

    override suspend fun skipUpdate(item: ManagedUpdateItem): PluginUpdateActionResult {
        if (item.latestVersion.isNotBlank()) {
            skippedVersions[item.id] = item.latestVersion
            _liveItems.tryEmit(
                listOf(
                    item.copy(
                        skippedVersion = item.latestVersion,
                        hasUpdate = false,
                        phase = if (item.phase == InstallPhase.AVAILABLE) InstallPhase.IDLE else item.phase,
                    ),
                ),
            )
        }
        return PluginUpdateActionResult(ok = true, message = "Skipped ${item.title} ${item.latestVersion}")
    }

    override suspend fun clearSkip(item: ManagedUpdateItem): PluginUpdateActionResult {
        skippedVersions.remove(item.id)
        val hasUpdate = compareJellyfinVersions(item.latestVersion, item.installedVersion) > 0
        _liveItems.tryEmit(
            listOf(
                item.copy(
                    skippedVersion = "",
                    hasUpdate = hasUpdate,
                    phase = if (hasUpdate && item.phase == InstallPhase.IDLE) InstallPhase.AVAILABLE else item.phase,
                ),
            ),
        )
        return PluginUpdateActionResult(ok = true, message = "Cleared skip for ${item.title}")
    }

    override suspend fun refreshItem(item: ManagedUpdateItem): ManagedUpdateItem? = withContext(Dispatchers.IO) {
        val cfg = configProvider()
        val server = findServer(
            cfg.servers,
            serverId = item.metadata["server_id"].orEmpty(),
            serverUrl = item.metadata["server_url"].orEmpty(),
        ) ?: return@withContext null
        val latestRel = if (cfg.checkServerUpdate) fetchLatestServerRelease() else null
        checkSingleServer(server, cfg, latestRel).firstOrNull { it.id == item.id }
    }

    override suspend fun fetchReleaseNotes(item: ManagedUpdateItem): String? =
        item.changelogMarkdown.takeIf { it.isNotBlank() }

    override suspend fun executeProviderAction(
        actionId: String,
        params: Map<String, Any?>,
    ): PluginUpdateActionResult = withContext(Dispatchers.IO) {
        if (actionId != ACTION_RESTART_SERVER) {
            return@withContext PluginUpdateActionResult(ok = false, error = "Unsupported action: $actionId")
        }
        val server = findServer(
            configProvider().servers,
            serverId = params["server_id"]?.toString().orEmpty(),
            serverUrl = params["server_url"]?.toString().orEmpty(),
        ) ?: return@withContext PluginUpdateActionResult(ok = false, error = "Jellyfin server not found")
        restartServer(server)
    }

    private fun checkSingleServer(
        server: JellyfinServerEndpoint,
        cfg: JellyfinUpdateProviderConfig,
        latestServerRel: ServerRelease?,
        prefetchedInfoRaw: String? = null,
    ): List<ManagedUpdateItem> {
        val base = normUrl(server.baseUrl)
        val pluginsRaw = fetchString("$base/Plugins", server.apiKey)
        val packagesRaw = fetchString("$base/Packages", server.apiKey)
        val items = parsePluginsAndPackages(
            server = server,
            pluginsJson = pluginsRaw,
            packagesJson = packagesRaw,
            includeUpToDate = cfg.includeUpToDate,
            excludeGlobs = cfg.pluginExcludeGlobs,
            skippedVersions = skippedVersions,
        ).toMutableList()

        if (cfg.checkServerUpdate && latestServerRel != null) {
            val infoRaw = prefetchedInfoRaw ?: fetchString("$base/System/Info", server.apiKey)
            if (infoRaw != null) {
                runCatching { JSONObject(infoRaw) }.getOrNull()?.let { info ->
                    val installed = VersionPrecedence.normalize(info.optString("Version"))
                    val srvName = info.optString("ServerName").ifBlank { server.name }
                    val itemId = "jellyfin:${server.serverId}:server"
                    val skipped = skippedVersions[itemId].orEmpty()
                    val hasUpdate = installed.isNotBlank() &&
                        compareJellyfinVersions(latestServerRel.version, installed) > 0 &&
                        latestServerRel.version != skipped
                    if (cfg.includeUpToDate || hasUpdate) {
                        items.add(
                            ManagedUpdateItem(
                                id = itemId,
                                providerId = PROVIDER_ID,
                                deviceId = "jellyfin_${server.serverId}",
                                deviceName = srvName,
                                devicePlatform = "jellyfin",
                                title = "$srvName Server",
                                subtitle = "$srvName · Jellyfin Server",
                                packageName = "jellyfin-server",
                                kind = UpdateTargetKind.JELLYFIN_SERVER,
                                categoryId = UpdateCategoryIds.JELLYFIN,
                                categoryLabel = "Jellyfin",
                                sourceLabel = "GitHub",
                                sourceRef = "jellyfin/jellyfin",
                                detectionState = DetectionState.DETECTED,
                                installedVersion = installed,
                                latestVersion = latestServerRel.version,
                                skippedVersion = skipped,
                                hasUpdate = hasUpdate,
                                phase = if (hasUpdate) InstallPhase.AVAILABLE else InstallPhase.IDLE,
                                changelogMarkdown = latestServerRel.changelog,
                                releaseUrl = latestServerRel.releaseUrl,
                                supportsRemoteTrigger = false,
                                supportsBackup = false,
                                supportsSkip = true,
                                supportsReleaseNotes = latestServerRel.changelog.isNotBlank(),
                                supportsSpecificVersion = false,
                                origin = ORIGIN,
                                fleetGroup = "Jellyfin Server",
                                updatedAtMs = System.currentTimeMillis(),
                                metadata = mapOf("server_id" to server.serverId, "server_url" to base),
                            ),
                        )
                    }
                }
            }
        }
        return items
    }

    private fun fetchString(url: String, apiKey: String?): String? {
        val req = Request.Builder()
            .url(url)
            .header("Accept", if (apiKey == null) "application/vnd.github+json" else "application/json")
            .apply { if (apiKey != null) applyAuth(apiKey) }
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        }.getOrNull()
    }

    private fun fetchLatestServerRelease(): ServerRelease? {
        val raw = fetchString(githubReleaseUrl, apiKey = null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            val tag = obj.optString("tag_name").trim()
            if (tag.isEmpty()) return@runCatching null
            ServerRelease(
                version = VersionPrecedence.normalize(tag),
                releaseUrl = obj.optString("html_url"),
                changelog = obj.optString("body"),
            )
        }.getOrNull()
    }

    private fun restartServer(server: JellyfinServerEndpoint): PluginUpdateActionResult {
        val req = Request.Builder()
            .url("${normUrl(server.baseUrl)}/System/Restart")
            .applyAuth(server.apiKey)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    PluginUpdateActionResult(
                        ok = true,
                        message = "Restart requested for ${server.name}",
                        dataJson = JSONObject().put("restarted", true).toString(),
                    )
                } else {
                    PluginUpdateActionResult(ok = false, error = "Jellyfin restart failed (HTTP ${resp.code})")
                }
            }
        }.getOrElse { err ->
            PluginUpdateActionResult(ok = false, error = err.message ?: "Restart request failed")
        }
    }

    private fun Request.Builder.applyAuth(apiKey: String): Request.Builder {
        val token = apiKey.trim()
        return header("X-Emby-Token", token)
            .header("Authorization", "MediaBrowser Client=\"Cevlon\", Device=\"Cevlon\", DeviceId=\"cevlon-updater\", Version=\"1.0\", Token=\"$token\"")
            .header("Accept", "application/json")
    }

    private data class ServerRelease(val version: String, val releaseUrl: String, val changelog: String)

    companion object {
        const val PROVIDER_ID = "update-source-jellyfin"
        const val ORIGIN = "jellyfin"
        const val ACTION_RESTART_SERVER = "restart_server"
        const val GITHUB_LATEST_URL = "https://api.github.com/repos/jellyfin/jellyfin/releases/latest"

        fun compareJellyfinVersions(candidate: String?, installed: String?): Int {
            if (candidate.isNullOrBlank() || installed.isNullOrBlank()) return 0
            return VersionPrecedence.compare(candidate, installed) ?: 0
        }

        fun deduplicateServers(servers: List<JellyfinServerEndpoint>): List<JellyfinServerEndpoint> {
            val seen = mutableSetOf<String>()
            return servers.mapNotNull { srv ->
                val url = normUrl(srv.baseUrl)
                val key = srv.apiKey.trim()
                if (url.isBlank() || key.isBlank() || !seen.add(url.lowercase())) return@mapNotNull null
                srv.copy(serverId = srv.serverId.trim().ifBlank { "primary" }, name = srv.name.trim().ifBlank { "Jellyfin" }, baseUrl = url, apiKey = key)
            }
        }

        fun parsePluginsAndPackages(
            server: JellyfinServerEndpoint,
            pluginsJson: String?,
            packagesJson: String?,
            includeUpToDate: Boolean = false,
            excludeGlobs: List<String> = emptyList(),
            skippedVersions: Map<String, String> = emptyMap(),
        ): List<ManagedUpdateItem> {
            val plugins = runCatching { JSONArray(pluginsJson.orEmpty()) }.getOrNull() ?: return emptyList()
            val packages = runCatching { JSONArray(packagesJson.orEmpty()) }.getOrNull() ?: JSONArray()
            val byGuid = HashMap<String, JSONObject>()
            val byName = HashMap<String, JSONObject>()
            for (i in 0 until packages.length()) {
                val pkg = packages.optJSONObject(i) ?: continue
                val guid = normGuid(pkg.optString("guid").ifBlank { pkg.optString("Id") })
                if (guid.isNotEmpty()) byGuid[guid] = pkg
                val pname = pkg.optString("name").ifBlank { pkg.optString("Name") }.trim().lowercase()
                if (pname.isNotEmpty()) byName[pname] = pkg
            }

            val base = normUrl(server.baseUrl)
            val nowMs = System.currentTimeMillis()
            val out = mutableListOf<ManagedUpdateItem>()
            for (i in 0 until plugins.length()) {
                val plugin = plugins.optJSONObject(i) ?: continue
                val pluginId = plugin.optString("Id").ifBlank { plugin.optString("id") }.trim()
                val pluginName = plugin.optString("Name").ifBlank { plugin.optString("name") }.trim()
                if (pluginName.isEmpty()) continue
                val normId = normGuid(pluginId).ifEmpty { pluginName.lowercase().replace(" ", "_") }
                if (isExcluded(pluginName, pluginId.ifEmpty { normId }, excludeGlobs)) continue

                val installed = plugin.optString("Version").ifBlank { plugin.optString("version") }.trim()
                val status = plugin.optString("Status").ifBlank { plugin.optString("status") }.trim()
                val pkg = byGuid[normGuid(pluginId)] ?: byName[pluginName.lowercase()]
                val best = pkg?.let(::pickLatestVersion)
                val latest = best?.optString("version")?.ifBlank { best.optString("versionNumber") }?.trim().orEmpty().ifBlank { installed }
                val changelog = best?.optString("changelog")?.trim().orEmpty()
                val repoUrl = best?.optString("repositoryUrl")?.trim().orEmpty().ifBlank { pkg?.optString("repositoryUrl")?.trim().orEmpty() }
                val repoName = best?.optString("repositoryName")?.trim().orEmpty()
                val overview = pkg?.optString("overview")?.trim().orEmpty()
                val sourceUrl = best?.optString("sourceUrl")?.trim().orEmpty()
                val releaseUrl = deriveJellyfinReleaseUrl(overview, repoUrl, sourceUrl)

                val itemId = "jellyfin:${server.serverId}:plugin:$normId"
                val skipped = skippedVersions[itemId].orEmpty()
                val hasUpdate = compareJellyfinVersions(latest, installed) > 0 && latest != skipped
                val restartNeeded = status.equals("Restart", ignoreCase = true)
                val phase = when {
                    restartNeeded -> InstallPhase.RESTART_REQUIRED
                    hasUpdate -> InstallPhase.AVAILABLE
                    else -> InstallPhase.IDLE
                }
                if (!includeUpToDate && !hasUpdate && !restartNeeded) continue

                out.add(
                    ManagedUpdateItem(
                        id = itemId,
                        providerId = PROVIDER_ID,
                        deviceId = "jellyfin_${server.serverId}",
                        deviceName = server.name,
                        devicePlatform = "jellyfin",
                        title = pluginName,
                        subtitle = "${server.name} · Jellyfin Plugin",
                        packageName = pluginName,
                        kind = UpdateTargetKind.JELLYFIN_PLUGIN,
                        categoryId = UpdateCategoryIds.JELLYFIN,
                        categoryLabel = "Jellyfin",
                        sourceLabel = normalizePluginSourceLabel(pluginName, repoName),
                        sourceRef = repoUrl,
                        detectionState = DetectionState.DETECTED,
                        installedVersion = installed,
                        latestVersion = latest,
                        skippedVersion = skipped,
                        hasUpdate = hasUpdate,
                        phase = phase,
                        changelogMarkdown = changelog,
                        releaseUrl = releaseUrl,
                        supportsRemoteTrigger = true,
                        supportsBackup = false,
                        supportsSkip = true,
                        supportsReleaseNotes = changelog.isNotBlank(),
                        supportsSpecificVersion = true,
                        origin = ORIGIN,
                        fleetGroup = "Jellyfin Plugins",
                        updatedAtMs = nowMs,
                        metadata = mapOf(
                            "server_id" to server.serverId,
                            "server_url" to base,
                            "plugin_name" to pluginName,
                            "plugin_guid" to pluginId,
                            "repository_url" to repoUrl,
                            "plugin_status" to status,
                        ),
                    ),
                )
            }
            return out
        }

        private fun pickLatestVersion(pkg: JSONObject): JSONObject? {
            val arr = pkg.optJSONArray("versions") ?: return null
            var best: JSONObject? = null
            var bestVer = ""
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONObject(i) ?: continue
                val ver = entry.optString("version").ifBlank { entry.optString("versionNumber") }.trim()
                if (ver.isEmpty()) continue
                if (best == null || compareJellyfinVersions(ver, bestVer) > 0) {
                    best = entry
                    bestVer = ver
                }
            }
            return best
        }

        private fun findServer(
            servers: List<JellyfinServerEndpoint>,
            serverId: String,
            serverUrl: String,
        ): JellyfinServerEndpoint? {
            val dedup = deduplicateServers(servers)
            if (serverId.isNotBlank()) dedup.firstOrNull { it.serverId == serverId }?.let { return it }
            val norm = normUrl(serverUrl).lowercase()
            if (norm.isNotBlank()) dedup.firstOrNull { it.baseUrl.lowercase() == norm }?.let { return it }
            return null
        }

        private fun isExcluded(name: String, id: String, globs: List<String>): Boolean =
            globs.any { raw ->
                val pat = raw.trim().lowercase()
                if (pat.isEmpty()) return@any false
                val regex = Regex("^" + Regex.escape(pat).replace("\\*", ".*").replace("\\?", ".") + "$")
                regex.matches(name.lowercase()) || regex.matches(id.lowercase())
            }

        private fun normGuid(raw: String): String = raw.trim().lowercase().replace("-", "")
        private fun normUrl(raw: String): String = raw.trim().trimEnd('/')
        private fun urlEncode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())
        private fun urlEncodePathSegment(value: String): String = urlEncode(value).replace("+", "%20")
    }
}
