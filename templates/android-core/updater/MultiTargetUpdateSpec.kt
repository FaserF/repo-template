package de.faserf.androidcore.updater

import org.json.JSONObject

/**
 * Standardized multi-target update status model matching `shared/ecosystem/update-manifest-spec.json`
 * and Home Assistant MQTT `update` entity JSON schema.
 */
data class ManagedUpdateState(
    val target: String,
    val title: String,
    val installedVersion: String,
    val latestVersion: String,
    val inProgress: Boolean = false,
    val updatePercentage: Int? = null,
    val releaseSummary: String = "",
    val releaseUrl: String = "",
    val error: String = "",
) {
    fun toMqttStateJson(): JSONObject = JSONObject().apply {
        put("installed_version", installedVersion)
        put("latest_version", latestVersion.ifBlank { installedVersion })
        put("title", title)
        put("in_progress", inProgress)
        if (updatePercentage != null) put("update_percentage", updatePercentage.coerceIn(0, 100))
        if (releaseSummary.isNotBlank()) put("release_summary", releaseSummary.take(255))
        if (releaseUrl.isNotBlank()) put("release_url", releaseUrl)
        if (error.isNotBlank()) put("error", error.take(255))
    }
}
