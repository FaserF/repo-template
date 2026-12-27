// SPDX-License-Identifier: MIT
package de.faserf.updater

import org.json.JSONArray
import org.json.JSONObject

enum class UpdateTargetKind(val wire: String) {
    LAUNCHER("launcher"),
    LAUNCHER_PLUGINS("launcher_plugins"),
    SYSTEM_OS("system_os"),
    PLAY_SYSTEM("play_system"),
    PLAY_STORE_APP("play_store_app"),
    PLAY_STORE_APPS("play_store_apps"),
    MORPHE_APP("morphe_app"),
    GITHUB_APP("github_app"),
    FORGEJO_APP("forgejo_app"),
    STORE_APP("store_app"),
    AURORA_STORE("aurora_store"),
    WINDOWS_OS("windows_os"),
    LINUX_OS("linux_os"),
    HA_ENTITY("ha_entity"),
    JELLYFIN_PLUGIN("jellyfin_plugin"),
    JELLYFIN_SERVER("jellyfin_server");

    companion object {
        fun fromWire(raw: String?): UpdateTargetKind =
            entries.firstOrNull { it.wire.equals(raw, ignoreCase = true) } ?: GITHUB_APP
    }
}

/** Canonical built-in category IDs; any plugin may register additional custom IDs. */
object UpdateCategoryIds {
    const val SYSTEM_PLAY = "system_play"
    const val APPS = "apps"
    const val MORPHE = "morphe"
    const val CUSTOM = "custom"
    const val HOME_ASSISTANT = "home_assistant"
    const val JELLYFIN = "jellyfin"
    const val PLUGINS = "plugins"

    fun defaultLabel(categoryId: String): String = when (categoryId.lowercase()) {
        SYSTEM_PLAY -> "System & Play"
        APPS -> "Apps"
        MORPHE -> "Morphe"
        CUSTOM -> "Custom"
        HOME_ASSISTANT, "fleet_ha" -> "Home Assistant"
        JELLYFIN -> "Jellyfin"
        PLUGINS -> "Plugins"
        else -> categoryId.replace('_', ' ').replace('-', ' ')
            .replaceFirstChar { it.uppercaseChar() }
    }

    fun normalize(raw: String?): String = when (val clean = raw?.trim()?.lowercase().orEmpty()) {
        "" -> APPS
        "fleet_ha" -> HOME_ASSISTANT
        else -> clean
    }
}

/** Dynamic category metadata contributed by update-source plugins. */
data class UpdateCategoryMeta(
    val id: String,
    val label: String,
    val iconKey: String = "apps",
    val sortOrder: Int = 50,
)

enum class DetectionState(val wire: String) {
    DETECTED("detected"),
    NOT_DETECTED("not_detected"),
    UNCONFIGURED("unconfigured");

    companion object {
        fun fromWire(raw: String?): DetectionState =
            entries.firstOrNull { it.wire.equals(raw, ignoreCase = true) } ?: NOT_DETECTED
    }
}

enum class CustomSourceType(val wire: String, val label: String) {
    GITHUB("github", "GitHub"),
    FORGEJO("forgejo", "Forgejo / Gitea"),
    APKMIRROR("apkmirror", "APKMirror"),
    APKPURE("apkpure", "APKPure"),
    UPTODOWN("uptodown", "Uptodown"),
    FDROID("fdroid", "F-Droid"),
    PLAY("play", "Play / Aurora");

    companion object {
        fun fromWire(raw: String?): CustomSourceType =
            entries.firstOrNull { it.wire.equals(raw, ignoreCase = true) } ?: GITHUB
    }
}

data class ManagedUpdateItem(
    val id: String,
    val deviceId: String,
    val deviceName: String,
    val devicePlatform: String = "android",
    val title: String,
    val subtitle: String = "",
    val packageName: String = "",
    val kind: UpdateTargetKind = UpdateTargetKind.GITHUB_APP,
    val categoryId: String = UpdateCategoryIds.APPS,
    val categoryLabel: String = UpdateCategoryIds.defaultLabel(categoryId),
    val providerId: String = "",
    val sourceLabel: String = "",
    val sourceRef: String = "",
    val detectionState: DetectionState = DetectionState.DETECTED,
    val installedVersion: String = "",
    val installedVersionCode: Long = 0L,
    val latestVersion: String = "",
    val latestVersionCode: Long = 0L,
    val skippedVersion: String = "",
    val hasUpdate: Boolean = false,
    val phase: InstallPhase = InstallPhase.IDLE,
    val progressPct: Int? = null,
    val changelogMarkdown: String = "",
    val releaseUrl: String = "",
    val downloadUrl: String = "",
    val iconUrl: String = "",
    val sha256: String = "",
    val assetSizeBytes: Long = 0L,
    val isSplitBundle: Boolean = false,
    val challengeRequired: Boolean = false,
    val manualFallbackUrl: String = "",
    val supportsRemoteTrigger: Boolean = true,
    val supportsBackup: Boolean = false,
    val supportsSkip: Boolean = false,
    val supportsReleaseNotes: Boolean = false,
    val supportsSpecificVersion: Boolean = false,
    val autoUpdate: Boolean = false,
    val canInstallWhenMissing: Boolean = false,
    val origin: String = "local",
    val fleetGroup: String = "",
    val error: String = "",
    val updatedAtMs: Long = 0L,
    val metadata: Map<String, String> = emptyMap(),
) {
    fun isDetected(): Boolean = detectionState == DetectionState.DETECTED
    fun isInProgress(): Boolean = phase in setOf(
        InstallPhase.CHECKING,
        InstallPhase.DOWNLOADING,
        InstallPhase.VERIFYING,
        InstallPhase.INSTALLING,
    )

    fun isHomeAssistantOrigin(): Boolean =
        origin.equals("homeassistant", ignoreCase = true) ||
            providerId.equals("update-source-homeassistant", ignoreCase = true) ||
            categoryId.equals(UpdateCategoryIds.HOME_ASSISTANT, ignoreCase = true)

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("provider_id", providerId)
        put("device_id", deviceId)
        put("device_name", deviceName)
        put("device_platform", devicePlatform)
        put("title", title)
        put("subtitle", subtitle)
        put("package_name", packageName)
        put("kind", kind.wire)
        put("category", categoryId)
        put("category_label", categoryLabel.ifBlank { UpdateCategoryIds.defaultLabel(categoryId) })
        put("source_label", sourceLabel)
        put("source_ref", sourceRef)
        put("detection_state", detectionState.wire)
        put("installed_version", installedVersion)
        put("installed_version_code", installedVersionCode)
        put("latest_version", latestVersion)
        put("latest_version_code", latestVersionCode)
        put("skipped_version", skippedVersion)
        put("has_update", hasUpdate)
        put("phase", phase.name)
        if (progressPct != null) put("progress_pct", progressPct.coerceIn(0, 100))
        put("changelog_markdown", changelogMarkdown.take(8000))
        put("release_url", releaseUrl)
        put("download_url", downloadUrl)
        put("icon_url", iconUrl)
        put("sha256", sha256)
        put("asset_size_bytes", assetSizeBytes)
        put("is_split_bundle", isSplitBundle)
        put("challenge_required", challengeRequired)
        put("manual_fallback_url", manualFallbackUrl)
        put("supports_remote_trigger", supportsRemoteTrigger)
        put("supports_backup", supportsBackup)
        put("supports_skip", supportsSkip)
        put("supports_release_notes", supportsReleaseNotes)
        put("supports_specific_version", supportsSpecificVersion)
        put("auto_update", autoUpdate)
        put("can_install_when_missing", canInstallWhenMissing)
        put("origin", origin)
        put("fleet_group", fleetGroup)
        put("error", error.take(300))
        put("updated_at_ms", updatedAtMs)
        if (metadata.isNotEmpty()) {
            put("metadata", JSONObject().apply { metadata.forEach { (k, v) -> put(k, v) } })
        }
    }

    companion object {
        fun fromJson(o: JSONObject): ManagedUpdateItem {
            val phaseName = o.optString("phase", InstallPhase.IDLE.name)
            val phase = InstallPhase.entries.firstOrNull { it.name.equals(phaseName, ignoreCase = true) }
                ?: InstallPhase.IDLE
            val catId = UpdateCategoryIds.normalize(o.optString("category").ifBlank { o.optString("category_id") })
            val metaObj = o.optJSONObject("metadata")
            val meta = buildMap {
                if (metaObj != null) {
                    metaObj.keys().forEach { k -> put(k, metaObj.optString(k)) }
                }
            }
            return ManagedUpdateItem(
                id = o.optString("id"),
                providerId = o.optString("provider_id"),
                deviceId = o.optString("device_id"),
                deviceName = o.optString("device_name"),
                devicePlatform = o.optString("device_platform", "android"),
                title = o.optString("title"),
                subtitle = o.optString("subtitle"),
                packageName = o.optString("package_name"),
                kind = UpdateTargetKind.fromWire(o.optString("kind")),
                categoryId = catId,
                categoryLabel = o.optString("category_label").ifBlank { UpdateCategoryIds.defaultLabel(catId) },
                sourceLabel = o.optString("source_label"),
                sourceRef = o.optString("source_ref"),
                detectionState = DetectionState.fromWire(o.optString("detection_state")),
                installedVersion = o.optString("installed_version"),
                installedVersionCode = o.optLong("installed_version_code", 0L),
                latestVersion = o.optString("latest_version"),
                latestVersionCode = o.optLong("latest_version_code", 0L),
                skippedVersion = o.optString("skipped_version"),
                hasUpdate = o.optBoolean("has_update", false),
                phase = phase,
                progressPct = if (o.has("progress_pct") && !o.isNull("progress_pct")) o.optInt("progress_pct") else null,
                changelogMarkdown = o.optString("changelog_markdown"),
                releaseUrl = o.optString("release_url"),
                downloadUrl = o.optString("download_url"),
                iconUrl = o.optString("icon_url"),
                sha256 = o.optString("sha256"),
                assetSizeBytes = o.optLong("asset_size_bytes", 0L),
                isSplitBundle = o.optBoolean("is_split_bundle", false),
                challengeRequired = o.optBoolean("challenge_required", false),
                manualFallbackUrl = o.optString("manual_fallback_url"),
                supportsRemoteTrigger = o.optBoolean("supports_remote_trigger", true),
                supportsBackup = o.optBoolean("supports_backup", false),
                supportsSkip = o.optBoolean("supports_skip", false),
                supportsReleaseNotes = o.optBoolean("supports_release_notes", false),
                supportsSpecificVersion = o.optBoolean("supports_specific_version", false),
                autoUpdate = o.optBoolean("auto_update", false),
                canInstallWhenMissing = o.optBoolean("can_install_when_missing", false),
                origin = o.optString("origin", "local").ifBlank { "local" },
                fleetGroup = o.optString("fleet_group"),
                error = o.optString("error"),
                updatedAtMs = o.optLong("updated_at_ms", 0L),
                metadata = meta,
            )
        }
    }
}

data class CustomUpdateSource(
    val id: String,
    val name: String,
    val sourceType: CustomSourceType,
    val repoOrUrl: String,
    val packageName: String = "",
    val assetPattern: String = "*.apk",
    val channel: UpdateChannel = UpdateChannel.STABLE,
    val addedAtMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("source_type", sourceType.wire)
        put("repo_or_url", repoOrUrl)
        put("package_name", packageName)
        put("asset_pattern", assetPattern)
        put("channel", channel.wire)
        put("added_at_ms", addedAtMs)
    }

    companion object {
        fun fromJson(o: JSONObject): CustomUpdateSource = CustomUpdateSource(
            id = o.optString("id"),
            name = o.optString("name"),
            sourceType = CustomSourceType.fromWire(o.optString("source_type")),
            repoOrUrl = o.optString("repo_or_url"),
            packageName = o.optString("package_name"),
            assetPattern = o.optString("asset_pattern", "*.apk").ifBlank { "*.apk" },
            channel = UpdateChannel.fromWire(o.optString("channel")),
            addedAtMs = o.optLong("added_at_ms", 0L),
        )

        fun encodeList(list: List<CustomUpdateSource>): String {
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun decodeList(raw: String): List<CustomUpdateSource> {
            if (raw.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val item = fromJson(o)
                        if (item.id.isNotBlank() && item.repoOrUrl.isNotBlank()) add(item)
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}

data class MorpheBuildRunStatus(
    val runId: Long,
    val runNumber: Int,
    val status: String,
    val conclusion: String?,
    val createdAt: String,
    val updatedAt: String,
    val htmlUrl: String,
) {
    val isRunning: Boolean get() = status.equals("in_progress", true) || status.equals("queued", true)
}

data class FleetUpdateSnapshot(
    val deviceId: String,
    val deviceName: String,
    val devicePlatform: String,
    val updatedAtMs: Long,
    val items: List<ManagedUpdateItem>,
    val morpheLastRun: MorpheBuildRunStatus? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("device_id", deviceId)
        put("device_name", deviceName)
        put("device_platform", devicePlatform)
        put("updated_at_ms", updatedAtMs)
        put("items", JSONArray().also { arr -> items.forEach { arr.put(it.toJson()) } })
        morpheLastRun?.let { r ->
            put(
                "morphe_last_run",
                JSONObject()
                    .put("id", r.runId)
                    .put("run_number", r.runNumber)
                    .put("status", r.status)
                    .put("conclusion", r.conclusion ?: "")
                    .put("created_at", r.createdAt)
                    .put("updated_at", r.updatedAt)
                    .put("html_url", r.htmlUrl),
            )
        }
    }

    companion object {
        fun fromJson(o: JSONObject): FleetUpdateSnapshot {
            val arr = o.optJSONArray("items") ?: JSONArray()
            val items = buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(ManagedUpdateItem.fromJson(it)) }
                }
            }
            val runObj = o.optJSONObject("morphe_last_run")
            val run = runObj?.let {
                MorpheBuildRunStatus(
                    runId = it.optLong("id"),
                    runNumber = it.optInt("run_number"),
                    status = it.optString("status"),
                    conclusion = it.optString("conclusion").ifBlank { null },
                    createdAt = it.optString("created_at"),
                    updatedAt = it.optString("updated_at"),
                    htmlUrl = it.optString("html_url"),
                )
            }
            return FleetUpdateSnapshot(
                deviceId = o.optString("device_id"),
                deviceName = o.optString("device_name"),
                devicePlatform = o.optString("device_platform", "android"),
                updatedAtMs = o.optLong("updated_at_ms", 0L),
                items = items,
                morpheLastRun = run,
            )
        }
    }
}
