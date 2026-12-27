// SPDX-License-Identifier: MIT
package de.faserf.updater

import de.faserf.plugin.PluginUpdateActionResult
import de.faserf.plugin.PluginUpdateSourceCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Configuration snapshot for [HomeAssistantUpdateProvider]. */
data class HaUpdateProviderConfig(
    val haUrl: String,
    val haToken: String,
    val backupBeforeUpdate: Boolean = true,
    val useWebSocket: Boolean = true,
    val fetchFullReleaseNotes: Boolean = true,
    val includeUpToDate: Boolean = false,
    val entityExcludeGlobs: List<String> = emptyList(),
    val excludedDeviceIds: Set<String> = emptySet(),
)

/**
 * Full-parity Home Assistant `update.*` native provider supporting REST discovery,
 * WebSocket live `state_changed` progress, `update/release_notes`, backup flag,
 * skip/clear_skip, refresh, and strict loop prevention against SmartHome Launcher entities.
 */
class HomeAssistantUpdateProvider(
    private val http: OkHttpClient,
    private val configProvider: () -> HaUpdateProviderConfig,
) : NativeUpdateProvider {

    override val providerId: String = PROVIDER_ID
    override val displayName: String = "Home Assistant"
    override val origin: String = ORIGIN
    override val categories: List<UpdateCategoryMeta> = listOf(
        UpdateCategoryMeta(
            id = UpdateCategoryIds.HOME_ASSISTANT,
            label = "Home Assistant",
            iconKey = "home_assistant",
            sortOrder = 80,
        ),
    )

    private val _liveItems = MutableSharedFlow<List<ManagedUpdateItem>>(extraBufferCapacity = 32)
    private val wsClient = HaUpdateWebSocketClient(
        http = http,
        baseUrlProvider = { configProvider().haUrl },
        tokenProvider = { configProvider().haToken },
        onStateChanged = { stateObj ->
            val cfg = configProvider()
            parseSingleEntity(
                obj = stateObj,
                haBaseUrl = cfg.haUrl,
                excludedDeviceIds = cfg.excludedDeviceIds,
                excludeGlobs = cfg.entityExcludeGlobs,
                includeUpToDate = cfg.includeUpToDate,
            )?.let { _liveItems.tryEmit(listOf(it)) }
        },
    )

    override fun capabilities(): PluginUpdateSourceCapabilities = PluginUpdateSourceCapabilities(
        canInstall = true,
        canSkip = true,
        canCancel = false,
        canRefreshItem = true,
        supportsBackup = true,
        supportsReleaseNotes = true,
        supportsSpecificVersion = true,
        supportsLiveStream = true,
    )

    override fun liveUpdates(): Flow<List<ManagedUpdateItem>> = _liveItems.asSharedFlow()

    override suspend fun checkUpdates(context: UpdateCheckContext): List<ManagedUpdateItem> = withContext(Dispatchers.IO) {
        val cfg = configProvider()
        if (cfg.haUrl.isBlank() || cfg.haToken.isBlank()) return@withContext emptyList()
        if (cfg.useWebSocket) {
            runCatching { wsClient.connect() }
        }
        val excluded = cfg.excludedDeviceIds + context.excludedDeviceIds
        val req = Request.Builder()
            .url("${cfg.haUrl.trimEnd('/')}/api/states")
            .header("Authorization", "Bearer ${cfg.haToken}")
            .header("Accept", "application/json")
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                parseStatesJson(
                    raw = resp.body?.string().orEmpty(),
                    haBaseUrl = cfg.haUrl,
                    excludedDeviceIds = excluded,
                    excludeGlobs = cfg.entityExcludeGlobs,
                    includeUpToDate = cfg.includeUpToDate,
                )
            }
        }.getOrDefault(emptyList())
    }

    override suspend fun installUpdate(
        item: ManagedUpdateItem,
        backup: Boolean?,
        version: String?,
    ): PluginUpdateActionResult = withContext(Dispatchers.IO) {
        val cfg = configProvider()
        val data = JSONObject().put("entity_id", item.id)
        if (item.supportsBackup) {
            data.put("backup", backup ?: cfg.backupBeforeUpdate)
        }
        if (item.supportsSpecificVersion && !version.isNullOrBlank()) {
            data.put("version", version)
        }
        callService(cfg, "update", "install", data)
    }

    override suspend fun skipUpdate(item: ManagedUpdateItem): PluginUpdateActionResult =
        withContext(Dispatchers.IO) {
            callService(configProvider(), "update", "skip", JSONObject().put("entity_id", item.id))
        }

    override suspend fun clearSkip(item: ManagedUpdateItem): PluginUpdateActionResult =
        withContext(Dispatchers.IO) {
            callService(configProvider(), "update", "clear_skip", JSONObject().put("entity_id", item.id))
        }

    override suspend fun refreshItem(item: ManagedUpdateItem): ManagedUpdateItem? = withContext(Dispatchers.IO) {
        val cfg = configProvider()
        callService(cfg, "homeassistant", "update_entity", JSONObject().put("entity_id", item.id))
        if (cfg.haUrl.isBlank() || cfg.haToken.isBlank()) return@withContext null
        val req = Request.Builder()
            .url("${cfg.haUrl.trimEnd('/')}/api/states/${item.id}")
            .header("Authorization", "Bearer ${cfg.haToken}")
            .header("Accept", "application/json")
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val obj = JSONObject(resp.body?.string().orEmpty())
                parseSingleEntity(obj, cfg.haUrl, cfg.excludedDeviceIds, cfg.entityExcludeGlobs, includeUpToDate = true)
            }
        }.getOrNull()
    }

    override suspend fun fetchReleaseNotes(item: ManagedUpdateItem): String? = withContext(Dispatchers.IO) {
        val cfg = configProvider()
        if (cfg.fetchFullReleaseNotes && item.supportsReleaseNotes && cfg.useWebSocket) {
            val wsNotes = runCatching { wsClient.fetchReleaseNotes(item.id) }.getOrNull()
            if (!wsNotes.isNullOrBlank()) return@withContext wsNotes
        }
        item.changelogMarkdown.takeIf { it.isNotBlank() }
    }

    fun disconnect() = wsClient.disconnect()

    private fun callService(
        cfg: HaUpdateProviderConfig,
        domain: String,
        service: String,
        payload: JSONObject,
    ): PluginUpdateActionResult {
        if (cfg.haUrl.isBlank() || cfg.haToken.isBlank()) {
            return PluginUpdateActionResult(ok = false, error = "Home Assistant not configured")
        }
        val req = Request.Builder()
            .url("${cfg.haUrl.trimEnd('/')}/api/services/$domain/$service")
            .header("Authorization", "Bearer ${cfg.haToken}")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    PluginUpdateActionResult(ok = true, message = "$domain.$service dispatched")
                } else {
                    PluginUpdateActionResult(ok = false, error = "HA service $domain.$service HTTP ${resp.code}")
                }
            }
        }.getOrElse { err ->
            PluginUpdateActionResult(ok = false, error = err.message ?: "HA request failed")
        }
    }

    companion object {
        const val PROVIDER_ID = "update-source-homeassistant"
        const val HA_DEVICE_ID = "home_assistant_fleet"
        const val ORIGIN = "homeassistant"

        const val FEATURE_INSTALL = 1
        const val FEATURE_SPECIFIC_VERSION = 2
        const val FEATURE_PROGRESS = 4
        const val FEATURE_BACKUP = 8
        const val FEATURE_RELEASE_NOTES = 16

        fun classifyGroup(entityId: String, friendlyName: String): String {
            val hay = "$entityId $friendlyName".lowercase()
            return when {
                hay.contains("home_assistant") || hay.contains("supervisor") || hay.contains("operating_system") || hay.contains("core_") -> "HA Core & OS"
                hay.contains("komodo") || hay.contains("docker") || hay.contains("oracle") || hay.contains("dell") || hay.contains("runner") -> "Servers & Komodo"
                hay.contains("addon") || hay.contains("add-on") || hay.contains("mcphub") || hay.contains("hermes") || hay.contains("omniroute") -> "Add-ons & Fleet"
                hay.contains("firmware") || hay.contains("esp") || hay.contains("tasmota") || hay.contains("zigbee") || hay.contains("openwrt") -> "Smart Home Firmware"
                else -> "Integrations & Apps"
            }
        }

        private fun matchesGlob(entityId: String, globs: List<String>): Boolean = globs.any { raw ->
            val g = raw.trim().lowercase()
            if (g.isEmpty()) return@any false
            val pattern = buildString {
                append('^')
                for (ch in g) {
                    when (ch) {
                        '*' -> append(".*")
                        '?' -> append('.')
                        else -> append(Regex.escape(ch.toString()))
                    }
                }
                append('$')
            }
            Regex(pattern).matches(entityId.lowercase())
        }

        fun resolveIconUrl(raw: String, haBaseUrl: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            return when {
                trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) -> trimmed
                trimmed.startsWith("/") && haBaseUrl.isNotBlank() -> "${haBaseUrl.trimEnd('/')}$trimmed"
                else -> trimmed
            }
        }

        fun parseStatesJson(
            raw: String,
            haBaseUrl: String = "",
            excludedDeviceIds: Set<String> = emptySet(),
            excludeGlobs: List<String> = emptyList(),
            includeUpToDate: Boolean = true,
        ): List<ManagedUpdateItem> {
            val arr = JSONArray(raw)
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    parseSingleEntity(o, haBaseUrl, excludedDeviceIds, excludeGlobs, includeUpToDate)?.let { add(it) }
                }
            }
        }

        fun parseSingleEntity(
            obj: JSONObject,
            haBaseUrl: String = "",
            excludedDeviceIds: Set<String> = emptySet(),
            excludeGlobs: List<String> = emptyList(),
            includeUpToDate: Boolean = true,
        ): ManagedUpdateItem? {
            val entityId = obj.optString("entity_id")
            if (!entityId.startsWith("update.")) return null
            val normExcluded = excludedDeviceIds.map { it.lowercase().replace('-', '_') }.toSet()
            val normId = entityId.lowercase().replace('-', '_')
            if (normExcluded.any { it.isNotBlank() && normId.contains(it) }) return null
            if (matchesGlob(entityId, excludeGlobs)) return null

            val state = obj.optString("state")
            if (state.equals("unavailable", true) || state.equals("unknown", true)) return null
            val attrs = obj.optJSONObject("attributes") ?: JSONObject()
            // Strict loop guard: never re-ingest entities owned by smarthome_launcher
            if (attrs.optString("managed_by").equals("smarthome_launcher", ignoreCase = true)) return null

            val hasUpdate = state.equals("on", ignoreCase = true)
            val inProgress = attrs.optBoolean("in_progress", false)
            if (!includeUpToDate && !hasUpdate && !inProgress) return null

            val features = attrs.optInt("supported_features", FEATURE_INSTALL)
            val name = attrs.optString("friendly_name").ifBlank { entityId.removePrefix("update.") }
            val pct = if (attrs.has("update_percentage") && !attrs.isNull("update_percentage")) {
                attrs.optInt("update_percentage")
            } else {
                null
            }
            val skipped = if (attrs.isNull("skipped_version")) "" else attrs.optString("skipped_version")
            return ManagedUpdateItem(
                id = entityId,
                providerId = PROVIDER_ID,
                deviceId = HA_DEVICE_ID,
                deviceName = "Home Assistant",
                devicePlatform = "ha",
                title = name,
                subtitle = attrs.optString("title"),
                kind = UpdateTargetKind.HA_ENTITY,
                categoryId = UpdateCategoryIds.HOME_ASSISTANT,
                categoryLabel = "Home Assistant",
                sourceLabel = "HA",
                sourceRef = entityId,
                detectionState = DetectionState.DETECTED,
                installedVersion = attrs.optString("installed_version"),
                latestVersion = attrs.optString("latest_version"),
                skippedVersion = skipped,
                hasUpdate = hasUpdate,
                phase = if (inProgress) InstallPhase.INSTALLING else InstallPhase.IDLE,
                progressPct = pct,
                changelogMarkdown = attrs.optString("release_summary"),
                releaseUrl = attrs.optString("release_url"),
                iconUrl = resolveIconUrl(attrs.optString("entity_picture"), haBaseUrl),
                supportsRemoteTrigger = true,
                supportsBackup = (features and FEATURE_BACKUP) != 0,
                supportsSkip = true,
                supportsReleaseNotes = (features and FEATURE_RELEASE_NOTES) != 0,
                supportsSpecificVersion = (features and FEATURE_SPECIFIC_VERSION) != 0,
                autoUpdate = attrs.optBoolean("auto_update", false),
                origin = ORIGIN,
                fleetGroup = classifyGroup(entityId, name),
                updatedAtMs = System.currentTimeMillis(),
            )
        }
    }
}
