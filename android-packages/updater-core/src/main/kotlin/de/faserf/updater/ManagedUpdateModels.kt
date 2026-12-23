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
    HA_ENTITY("ha_entity");

    companion object {
        fun fromWire(raw: String?): UpdateTargetKind =
            entries.firstOrNull { it.wire.equals(raw, ignoreCase = true) } ?: GITHUB_APP
    }
}

enum class UpdateCategory(val wire: String, val label: String) {
    SYSTEM_AND_PLAY("system_play", "System & Play"),
    APPS("apps", "Apps"),
    MORPHE("morphe", "Morphe"),
    CUSTOM("custom", "Custom"),
    FLEET_HA("fleet_ha", "HA Fleet");

    companion object {
        fun fromWire(raw: String?): UpdateCategory =
            entries.firstOrNull { it.wire.equals(raw, ignoreCase = true) } ?: APPS
    }
}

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
    FDROID("fdroid", "F-Droid");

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
    val category: UpdateCategory = UpdateCategory.APPS,
    val sourceLabel: String = "",
    val sourceRef: String = "",
    val detectionState: DetectionState = DetectionState.DETECTED,
    val installedVersion: String = "",
    val installedVersionCode: Long = 0L,
    val latestVersion: String = "",
    val latestVersionCode: Long = 0L,
    val hasUpdate: Boolean = false,
    val phase: InstallPhase = InstallPhase.IDLE,
    val progressPct: Int? = null,
    val changelogMarkdown: String = "",
    val releaseUrl: String = "",
    val downloadUrl: String = "",
    val sha256: String = "",
    val assetSizeBytes: Long = 0L,
    val isSplitBundle: Boolean = false,
    val challengeRequired: Boolean = false,
    val manualFallbackUrl: String = "",
    val supportsRemoteTrigger: Boolean = true,
    val canInstallWhenMissing: Boolean = false,
    val fleetGroup: String = "",
    val error: String = "",
    val updatedAtMs: Long = 0L,
) {
    fun isDetected(): Boolean = detectionState == DetectionState.DETECTED
    fun isInProgress(): Boolean = phase in setOf(
        InstallPhase.CHECKING,
        InstallPhase.DOWNLOADING,
        InstallPhase.VERIFYING,
        InstallPhase.INSTALLING,
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("device_id", deviceId)
        put("device_name", deviceName)
        put("device_platform", devicePlatform)
        put("title", title)
        put("subtitle", subtitle)
        put("package_name", packageName)
        put("kind", kind.wire)
        put("category", category.wire)
        put("source_label", sourceLabel)
        put("source_ref", sourceRef)
        put("detection_state", detectionState.wire)
        put("installed_version", installedVersion)
        put("installed_version_code", installedVersionCode)
        put("latest_version", latestVersion)
        put("latest_version_code", latestVersionCode)
        put("has_update", hasUpdate)
        put("phase", phase.name)
        if (progressPct != null) put("progress_pct", progressPct.coerceIn(0, 100))
        put("changelog_markdown", changelogMarkdown.take(2000))
        put("release_url", releaseUrl)
        put("download_url", downloadUrl)
        put("sha256", sha256)
        put("asset_size_bytes", assetSizeBytes)
        put("is_split_bundle", isSplitBundle)
        put("challenge_required", challengeRequired)
        put("manual_fallback_url", manualFallbackUrl)
        put("supports_remote_trigger", supportsRemoteTrigger)
        put("can_install_when_missing", canInstallWhenMissing)
        put("fleet_group", fleetGroup)
        put("error", error.take(300))
        put("updated_at_ms", updatedAtMs)
    }

    companion object {
        fun fromJson(o: JSONObject): ManagedUpdateItem {
            val phaseName = o.optString("phase", InstallPhase.IDLE.name)
            val phase = InstallPhase.entries.firstOrNull { it.name.equals(phaseName, ignoreCase = true) }
                ?: InstallPhase.IDLE
            return ManagedUpdateItem(
                id = o.optString("id"),
                deviceId = o.optString("device_id"),
                deviceName = o.optString("device_name"),
                devicePlatform = o.optString("device_platform", "android"),
                title = o.optString("title"),
                subtitle = o.optString("subtitle"),
                packageName = o.optString("package_name"),
                kind = UpdateTargetKind.fromWire(o.optString("kind")),
                category = UpdateCategory.fromWire(o.optString("category")),
                sourceLabel = o.optString("source_label"),
                sourceRef = o.optString("source_ref"),
                detectionState = DetectionState.fromWire(o.optString("detection_state")),
                installedVersion = o.optString("installed_version"),
                installedVersionCode = o.optLong("installed_version_code", 0L),
                latestVersion = o.optString("latest_version"),
                latestVersionCode = o.optLong("latest_version_code", 0L),
                hasUpdate = o.optBoolean("has_update", false),
                phase = phase,
                progressPct = if (o.has("progress_pct") && !o.isNull("progress_pct")) o.optInt("progress_pct") else null,
                changelogMarkdown = o.optString("changelog_markdown"),
                releaseUrl = o.optString("release_url"),
                downloadUrl = o.optString("download_url"),
                sha256 = o.optString("sha256"),
                assetSizeBytes = o.optLong("asset_size_bytes", 0L),
                isSplitBundle = o.optBoolean("is_split_bundle", false),
                challengeRequired = o.optBoolean("challenge_required", false),
                manualFallbackUrl = o.optString("manual_fallback_url"),
                supportsRemoteTrigger = o.optBoolean("supports_remote_trigger", true),
                canInstallWhenMissing = o.optBoolean("can_install_when_missing", false),
                fleetGroup = o.optString("fleet_group"),
                error = o.optString("error"),
                updatedAtMs = o.optLong("updated_at_ms", 0L),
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
